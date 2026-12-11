package com.yangyun.app.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.module.chat.AnswerSlimmer;
import com.yangyun.app.module.chat.ChatAttachmentAssembler;
import com.yangyun.app.module.chat.ChatHistoryService;
import com.yangyun.app.module.chat.ChatTaskProperties;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.stream.AgentProgressEvent;
import com.yangyun.llmai.common.web.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 流式对话接口：长耗时 AI 任务的 SSE 出口。
 *
 * <h3>为什么需要它</h3>
 *
 * 同步接口 {@code POST /api/ai/chat} 要等整条链路跑完才返回，而配图博客、批量出图这类任务 动辄 40s+，前端只能干等，超时窗口（浏览器 /
 * 网关）一到就断，用户看到的就是「请求超时」。 调大 read-timeout 治不了本：任务本身就要那么久，而且链路上任何一层代理的超时都不受后端配置控制。
 *
 * <p>本接口改成 SSE：连接建立即开始推事件，每个子 Agent 干完就推一次完整结果， 前端逐块渲染，既没有长时间空白，也不会被超时打断（SSE 连接期间没有「响应未开始」的超时）。
 *
 * <h3>事件粒度</h3>
 *
 * 按 Agent 分（不是按 token）：{@code plan} → {@code agent_start} → {@code agent_done}（完整结果） → {@code
 * answer} → {@code done}。详见 {@link AgentProgressEvent}。
 *
 * <h3>响应不套三段式</h3>
 *
 * SSE 是 {@code text/event-stream} 流，按项目规范 4.6 属于「不适用统一响应包装」的场景， 每个事件就是一条 {@code event: xxx\ndata:
 * {...}}，由前端按事件名解析。
 */
@RestController
@RequestMapping("/api/ai/chat")
@Tag(name = "AI 流式对话", description = "长耗时 AI 任务的 SSE 出口：按 Agent 逐个推送执行结果")
@SecurityRequirement(name = "bearerAuth")
public class AiStreamController {

  private static final Logger log = LoggerFactory.getLogger(AiStreamController.class);

  private final AiConversationService conversationService;
  private final ChatHistoryService chatHistoryService;
  private final ChatAttachmentAssembler attachmentAssembler;
  private final AgentRegistry agentRegistry;
  private final ObjectMapper objectMapper;

  /** 推送事件的线程池：链路在 parallelExecutor 里跑，SSE 发送要另起线程，避免阻塞业务线程 */
  private final ExecutorService sseExecutor;

  /** SSE 超时（毫秒）：可配置，长任务（批量出图）可能要十几分钟 */
  private final long sseTimeoutMs;

  public AiStreamController(
      AiConversationService conversationService,
      ChatHistoryService chatHistoryService,
      ChatAttachmentAssembler attachmentAssembler,
      AgentRegistry agentRegistry,
      ObjectMapper objectMapper,
      ChatTaskProperties properties) {
    this.conversationService = conversationService;
    this.chatHistoryService = chatHistoryService;
    this.attachmentAssembler = attachmentAssembler;
    this.agentRegistry = agentRegistry;
    this.objectMapper = objectMapper;
    this.sseTimeoutMs = properties.getStream().getTimeoutMs();
    this.sseExecutor =
        java.util.concurrent.Executors.newFixedThreadPool(
            Math.max(1, properties.getStream().getWorkerThreads()),
            runnable -> {
              Thread thread = new Thread(runnable, "ai-sse-");
              thread.setDaemon(true);
              return thread;
            });
  }

  /**
   * 流式对话。
   *
   * @param description 用户问题（推荐字段）
   * @param query 用户问题（兼容旧字段）
   * @param file 上传附件，可空
   * @param sessionId 会话 ID，可空
   * @param agent 指定 Agent，可空（空 = 意图路由自动选）
   * @return SSE 事件流
   */
  @PostMapping(value = "/stream", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @Operation(
      summary = "流式对话（SSE）",
      description =
          "与 POST /api/ai/chat 等价，但按 text/event-stream 逐事件返回："
              + "plan（规划完成）→ agent_start / agent_done（每个子 Agent 开始与完成，agent_done 带完整结果）"
              + "→ answer（汇总后的完整回答，结构同同步接口）→ done（结束）。"
              + "失败时发 error 事件后结束。长耗时任务请用本接口，避免被 HTTP 超时打断。")
  public SseEmitter stream(
      @Parameter(description = "用户描述或问题（推荐字段）", required = false)
          @RequestParam(value = "description", required = false)
          String description,
      @Parameter(description = "用户问题（兼容旧字段）", required = false)
          @RequestParam(value = "query", required = false)
          String query,
      @Parameter(description = "上传的文件（可选）", schema = @Schema(type = "string", format = "binary"))
          @RequestPart(value = "file", required = false)
          MultipartFile file,
      @Parameter(description = "会话 ID（可选）", required = false)
          @RequestParam(value = "sessionId", required = false)
          String sessionId,
      @Parameter(description = "指定执行这次提问的 Agent 名（可选）", required = false)
          @RequestParam(value = "agent", required = false)
          String agent) {

    SseEmitter emitter = new SseEmitter(sseTimeoutMs);
    String text = firstNonBlank(description, query);

    // 参数校验放在提交线程池之前：校验失败要能立刻把错误同步返回，而不是等异步线程发事件
    try {
      validate(text, file, agent);
      ChatHistoryService.ChatUser user = chatHistoryService.currentUser();
      String conversationId = chatHistoryService.resolveSessionId(user, sessionId);
      chatHistoryService.checkOwnership(user, conversationId);
      ChatAttachmentAssembler.Assembled upload = attachmentAssembler.assemble(text, file, user);
      upload.requireText();
      String forcedAgent = normalizeAgent(agent);

      sseExecutor.execute(() -> runStreaming(emitter, upload, conversationId, forcedAgent, user));
    } catch (IOException e) {
      log.error("流式对话读取附件失败", e);
      completeWithError(emitter, "附件读取失败: " + e.getMessage());
    } catch (BusinessException e) {
      completeWithError(emitter, e.getMessage());
    } catch (Exception e) {
      log.error("流式对话建立失败", e);
      completeWithError(emitter, "请求处理失败: " + e.getMessage());
    }
    return emitter;
  }

  /**
   * 在 SSE 线程里跑完整链路并逐个发事件。
   *
   * @param emitter SSE 出口
   * @param upload 已装配好的提问正文与附件
   * @param conversationId 会话 ID
   * @param forcedAgent 指定 Agent，可空
   * @param user 当前登录用户，未登录为 null
   */
  private void runStreaming(
      SseEmitter emitter,
      ChatAttachmentAssembler.Assembled upload,
      String conversationId,
      String forcedAgent,
      ChatHistoryService.ChatUser user) {
    try {
      var answer =
          conversationService.ask(
              upload.userQuery(),
              conversationId,
              upload.attachments(),
              forcedAgent,
              event -> sendQuietly(emitter, event));

      // 汇总结果照常落库：流式只改传输方式，落库口径与同步接口一致
      if (answer != null) {
        chatHistoryService.saveTurn(
            user,
            ChatHistoryService.Turn.of(
                answer.memorySessionId(), upload.historyText(), upload.attachmentNames(), answer));
        sendQuietly(emitter, AgentProgressEvent.answer(AnswerSlimmer.slim(answer)));
      }
      sendQuietly(emitter, AgentProgressEvent.done(conversationId));
      emitter.complete();
    } catch (Exception e) {
      log.error("流式对话执行失败: session={}", conversationId, e);
      sendQuietly(emitter, AgentProgressEvent.error(humanize(e)));
      emitter.complete();
    }
  }

  /**
   * 发送一个事件；发送失败只记日志，不抛异常。
   *
   * <p>前端可能已经断开（用户关页面），此时 send 会抛 IOException。 链路本身已经跑完，没必要因为发不出去而把整个请求判为失败。
   *
   * @param emitter SSE 出口
   * @param event 事件
   */
  private void sendQuietly(SseEmitter emitter, AgentProgressEvent event) {
    try {
      emitter.send(
          SseEmitter.event()
              .name(event.type())
              .data(objectMapper.writeValueAsString(event), MediaType.APPLICATION_JSON));
    } catch (Exception e) {
      log.debug("SSE 事件发送失败（前端可能已断开）: type={}, err={}", event.type(), e.getMessage());
    }
  }

  /** 发一条 error 事件并结束连接 */
  private void completeWithError(SseEmitter emitter, String message) {
    try {
      emitter.send(
          SseEmitter.event()
              .name(AgentProgressEvent.TYPE_ERROR)
              .data(
                  objectMapper.writeValueAsString(AgentProgressEvent.error(message)),
                  MediaType.APPLICATION_JSON));
    } catch (Exception e) {
      log.debug("错误事件发送失败: {}", e.getMessage());
    }
    emitter.complete();
  }

  /** 入参校验：与同步接口同口径 */
  private void validate(String text, MultipartFile file, String agent) {
    boolean hasText = text != null && !text.isBlank();
    boolean hasFile = file != null && !file.isEmpty();
    if (!hasText && !hasFile) {
      throw BusinessException.badRequest("description/query/file 不能同时为空");
    }
    if (agent != null && !agent.isBlank() && agentRegistry.get(agent.trim()).isEmpty()) {
      List<String> available =
          agentRegistry.list().stream()
              .map(com.yangyun.llmai.ai.agent.Agent::getName)
              .sorted()
              .toList();
      throw BusinessException.badRequest("Agent 不存在: " + agent + "，可用: " + available);
    }
  }

  /** 指定 Agent 归一化：空白串按未指定处理 */
  private static String normalizeAgent(String agent) {
    return agent == null || agent.isBlank() ? null : agent.trim();
  }

  private static String firstNonBlank(String first, String second) {
    return first != null && !first.isBlank() ? first : second;
  }

  /** 异常转人话：不把堆栈或内部信息抛给前端 */
  private static String humanize(Exception e) {
    return e.getMessage() == null || e.getMessage().isBlank() ? "处理失败，请稍后重试" : e.getMessage();
  }
}
