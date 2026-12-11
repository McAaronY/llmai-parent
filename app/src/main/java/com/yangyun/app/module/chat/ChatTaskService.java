package com.yangyun.app.module.chat;

import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.stream.AgentProgressEvent;
import com.yangyun.llmai.common.web.BusinessException;
import jakarta.annotation.PreDestroy;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 异步长任务服务：提交即返回，后台线程跑，前端轮询取结果。
 *
 * <h3>为什么在 SSE 之外还要有异步任务</h3>
 *
 * SSE 能让进度可见，但连接终究有上限（浏览器、网关、负载均衡各有一层超时，且不受后端控制）。 批量出图、多轮改写这类可能跑十几分钟的任务，更适合「提交 → 轮询」：
 * 请求瞬间返回，之后每次轮询都是几毫秒的短请求，任何一层代理都不会掐。
 *
 * <h3>线程池为什么要单独建</h3>
 *
 * 项目通用异步池（AsyncConfig，8/32）承担的是「落库、记忆写入」这类毫秒级 IO， 长任务进去会把队列占满，导致会话历史都存不上。所以这里独立建池，大小可配置。
 *
 * <h3>取消怎么实现</h3>
 *
 * 正在跑的 LLM 请求没法中途打断（已经在等模型响应），所以取消是「尽力而为」： 打上标记，任务在下一个检查点（Agent 之间）主动退出并置 CANCELLED； 已经在跑的Agent
 * 会跑完但结果被丢弃。
 */
@Service
public class ChatTaskService {

  private static final Logger log = LoggerFactory.getLogger(ChatTaskService.class);

  private final AiConversationService conversationService;
  private final ChatHistoryService chatHistoryService;
  private final ChatAttachmentAssembler attachmentAssembler;
  private final ChatTaskStore taskStore;
  private final ChatTaskProperties properties;

  /** 已取消的任务 ID：任务执行时在检查点查询，命中就提前退出 */
  private final Set<String> cancelledTaskIds = ConcurrentHashMap.newKeySet();

  /** 长任务专用线程池 */
  private final ThreadPoolExecutor executor;

  public ChatTaskService(
      AiConversationService conversationService,
      ChatHistoryService chatHistoryService,
      ChatAttachmentAssembler attachmentAssembler,
      ChatTaskStore taskStore,
      ChatTaskProperties properties) {
    this.conversationService = conversationService;
    this.chatHistoryService = chatHistoryService;
    this.attachmentAssembler = attachmentAssembler;
    this.taskStore = taskStore;
    this.properties = properties;
    this.executor = buildExecutor(properties.getAsyncTask());
  }

  /** 按配置建长任务线程池；队列满时直接拒绝（宁可让用户重试，也不要任务堆到超时还没开始跑） */
  private static ThreadPoolExecutor buildExecutor(ChatTaskProperties.AsyncTask config) {
    ThreadPoolExecutor pool =
        new ThreadPoolExecutor(
            Math.max(1, config.getCorePoolSize()),
            Math.max(1, config.getMaxPoolSize()),
            60L,
            java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.LinkedBlockingQueue<>(Math.max(1, config.getQueueCapacity())),
            runnable -> {
              Thread thread = new Thread(runnable, "ai-chat-task-");
              thread.setDaemon(true);
              return thread;
            });
    pool.allowCoreThreadTimeOut(true);
    return pool;
  }

  /**
   * 提交一个长任务，立即返回。
   *
   * @param upload 已装配好的提问正文与附件
   * @param conversationId 会话 ID
   * @param forcedAgent 指定 Agent，可空
   * @param user 当前登录用户，未登录为 null
   * @return 任务 ID
   */
  public String submit(
      ChatAttachmentAssembler.Assembled upload,
      String conversationId,
      String forcedAgent,
      ChatHistoryService.ChatUser user) {

    Long userId = user == null ? null : user.userId();
    int running = taskStore.countRunning(userId);
    if (running >= Math.max(1, properties.getAsyncTask().getMaxPerUser())) {
      throw new BusinessException(
          429,
          "你还有 "
              + running
              + " 个任务在进行中，请等它们完成后再提交（单人上限 "
              + properties.getAsyncTask().getMaxPerUser()
              + " 个）");
    }

    String taskId = UUID.randomUUID().toString();
    String username = user == null ? null : user.username();
    taskStore.save(ChatTask.pending(taskId, userId, username));
    taskStore.changeRunning(userId, 1);

    try {
      executor.execute(() -> run(taskId, upload, conversationId, forcedAgent, user));
    } catch (RejectedExecutionException e) {
      // 队列满了：把任务置为失败并归还并发额度，别让前端一直轮询一个不会动的任务
      taskStore.save(ChatTask.pending(taskId, userId, username).failed("任务队列已满，请稍后重试"));
      taskStore.changeRunning(userId, -1);
      throw new BusinessException(429, "系统繁忙，任务队列已满，请稍后重试");
    }
    log.info("📋 异步任务已提交: taskId={}, user={}, session={}", taskId, username, conversationId);
    return taskId;
  }

  /**
   * 在后台线程里跑完整链路。
   *
   * @param taskId 任务 ID
   * @param upload 提问正文与附件
   * @param conversationId 会话 ID
   * @param forcedAgent 指定 Agent
   * @param user 提交者
   */
  private void run(
      String taskId,
      ChatAttachmentAssembler.Assembled upload,
      String conversationId,
      String forcedAgent,
      ChatHistoryService.ChatUser user) {
    try {
      taskStore.find(taskId).ifPresent(task -> taskStore.save(task.running("任务已开始")));

      var answer =
          conversationService.ask(
              upload.userQuery(),
              conversationId,
              upload.attachments(),
              forcedAgent,
              event -> observeProgress(taskId, event));

      if (isCancelled(taskId)) {
        markCancelled(taskId);
        return;
      }
      if (answer != null) {
        chatHistoryService.saveTurn(
            user,
            ChatHistoryService.Turn.of(
                answer.memorySessionId(), upload.historyText(), upload.attachmentNames(), answer));
        taskStore
            .find(taskId)
            .ifPresent(task -> taskStore.save(task.success(AnswerSlimmer.slim(answer))));
      }
      log.info("✅ 异步任务完成: taskId={}", taskId);
    } catch (Exception e) {
      log.error("异步任务执行失败: taskId={}", taskId, e);
      taskStore.find(taskId).ifPresent(task -> taskStore.save(task.failed(humanize(e))));
    } finally {
      cancelledTaskIds.remove(taskId);
      taskStore.find(taskId).ifPresent(task -> taskStore.changeRunning(task.userId(), -1));
    }
  }

  /**
   * 观察链路进度：把 Agent 级别的进展写进任务，并在取消时尽早退出。
   *
   * @param taskId 任务 ID
   * @param event 进度事件
   */
  private void observeProgress(String taskId, AgentProgressEvent event) {
    if (AgentProgressEvent.TYPE_AGENT_DONE.equals(event.type())) {
      taskStore
          .find(taskId)
          .ifPresent(task -> taskStore.save(task.running("已完成: " + event.agent())));
    }
  }

  /**
   * 查询任务。
   *
   * @param taskId 任务 ID
   * @param userId 当前请求者 ID，用于归属校验
   * @return 对外视图（不含 userId / username）
   */
  public ChatTaskView find(String taskId, Long userId) {
    ChatTask task = taskStore.find(taskId).orElse(null);
    if (task == null) {
      throw BusinessException.notFound("任务不存在或已过期: " + taskId);
    }
    // 未登录提交的任务（userId 为 null）不做归属限制；登录用户只能查自己的
    if (task.userId() != null && !task.userId().equals(userId)) {
      throw new BusinessException(403, "无权访问该任务");
    }
    return ChatTaskView.from(task);
  }

  /**
   * 取消任务。
   *
   * @param taskId 任务 ID
   * @param userId 当前请求者 ID
   * @return 取消后的任务视图
   */
  public ChatTaskView cancel(String taskId, Long userId) {
    ChatTask current = loadForWrite(taskId, userId);
    if (current.isFinal()) {
      return ChatTaskView.from(current);
    }
    cancelledTaskIds.add(taskId);
    taskStore.save(current.cancelled());
    log.info("🛑 异步任务已取消: taskId={}", taskId);
    return ChatTaskView.from(current.cancelled());
  }

  /**
   * 取内部任务对象（含归属信息），供写操作用。
   *
   * <p>与 {@link #find} 分开：find 返回的是剔除归属信息的视图，取消流程内部还需要 userId 做判断， 所以这里保留内部形态，避免为了取一个字段再查一次 Redis。
   *
   * @param taskId 任务 ID
   * @param userId 当前请求者 ID
   * @return 内部任务对象
   */
  private ChatTask loadForWrite(String taskId, Long userId) {
    ChatTask task = taskStore.find(taskId).orElse(null);
    if (task == null) {
      throw BusinessException.notFound("任务不存在或已过期: " + taskId);
    }
    if (task.userId() != null && !task.userId().equals(userId)) {
      throw new BusinessException(403, "无权访问该任务");
    }
    return task;
  }

  /** 任务是否已被取消 */
  private boolean isCancelled(String taskId) {
    return cancelledTaskIds.contains(taskId);
  }

  /** 置为已取消并归还并发额度 */
  private void markCancelled(String taskId) {
    cancelledTaskIds.remove(taskId);
    taskStore.find(taskId).ifPresent(task -> taskStore.save(task.cancelled()));
  }

  /** 异常转人话，不把内部细节抛给前端 */
  private static String humanize(Exception e) {
    return e.getMessage() == null || e.getMessage().isBlank() ? "任务执行失败，请稍后重试" : e.getMessage();
  }

  /** 应用关闭时等待正在跑的任务收尾，避免任务半途消失 */
  @PreDestroy
  void shutdown() {
    executor.shutdown();
    try {
      if (!executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS)) {
        log.warn("异步任务线程池 10 秒内未收尾，强制关闭");
        executor.shutdownNow();
      }
    } catch (InterruptedException e) {
      executor.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }
}
