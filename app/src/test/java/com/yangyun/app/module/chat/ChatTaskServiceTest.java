package com.yangyun.app.module.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.common.web.BusinessException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

/**
 * 异步长任务的核心规则测试：TTL 配置、归属校验、单人并发上限。
 *
 * <p>用内存 Map 假扮 Redis（{@code ValueOperations} 的 mock），避免测试依赖真实 Redis。
 */
@DisplayName("异步长任务：TTL 配置 / 归属校验 / 并发上限")
class ChatTaskServiceTest {

  private ChatTaskProperties properties;
  private ChatTaskStore taskStore;
  private Map<String, Object> fakeRedis;
  private ChatHistoryService chatHistoryService;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    properties = new ChatTaskProperties();
    properties.getAsyncTask().setTtlMinutes(30L);
    properties.getAsyncTask().setMaxPerUser(2);

    fakeRedis = new HashMap<>();
    RedisTemplate<String, Object> redisTemplate = mockRedisTemplate();
    taskStore = new ChatTaskStore(redisTemplate, new ObjectMapper(), properties);

    chatHistoryService = mock(ChatHistoryService.class);
  }

  /** 造一个把 opsForValue 落到内存 Map 的 RedisTemplate mock */
  @SuppressWarnings("unchecked")
  private RedisTemplate<String, Object> mockRedisTemplate() {
    RedisTemplate<String, Object> template = mock(RedisTemplate.class);
    ValueOperations<String, Object> operations = mock(ValueOperations.class);
    when(template.opsForValue()).thenReturn(operations);
    when(operations.get(any())).thenAnswer(inv -> fakeRedis.get(inv.getArgument(0)));
    org.mockito.Mockito.doAnswer(
            inv -> {
              fakeRedis.put(inv.getArgument(0), inv.getArgument(1));
              return null;
            })
        .when(operations)
        .set(any(), any(), any(java.time.Duration.class));
    when(operations.increment(any(), eq(1L))).thenAnswer(inv -> 1L);
    when(operations.increment(any(), eq(-1L))).thenAnswer(inv -> 0L);
    when(template.delete(org.mockito.ArgumentMatchers.<String>any(String.class))).thenReturn(true);
    return template;
  }

  @Test
  @DisplayName("TTL 可配置：改配置后写入用的过期时长跟着变")
  void ttlComesFromConfig() {
    properties.getAsyncTask().setTtlMinutes(5L);

    RedisTemplate<String, Object> template = mock(RedisTemplate.class);
    ValueOperations<String, Object> operations = mock(ValueOperations.class);
    when(template.opsForValue()).thenReturn(operations);
    ChatTaskStore store = new ChatTaskStore(template, new ObjectMapper(), properties);

    store.save(ChatTask.pending("t-1", 1L, "tester"));

    ArgumentCaptor<java.time.Duration> ttlCaptor =
        ArgumentCaptor.forClass(java.time.Duration.class);
    org.mockito.Mockito.verify(operations).set(any(), any(), ttlCaptor.capture());
    assertThat(ttlCaptor.getValue().toMinutes()).isEqualTo(5L);
  }

  @Test
  @DisplayName("TTL 默认 30 分钟（未改配置时）")
  void ttlDefaultIsThirtyMinutes() {
    assertThat(new ChatTaskProperties().getAsyncTask().getTtlMinutes()).isEqualTo(30L);
  }

  @Test
  @DisplayName("查别人的任务返回 403")
  void cannotReadOthersTask() {
    ChatTaskService service =
        new ChatTaskService(
            mock(com.yangyun.llmai.ai.runtime.AiConversationService.class),
            chatHistoryService,
            mock(ChatAttachmentAssembler.class),
            taskStore,
            properties);
    taskStore.save(
        new ChatTask(
            "t-1",
            100L,
            "owner",
            ChatTaskStatus.PENDING,
            null,
            null,
            null,
            System.currentTimeMillis(),
            0L));

    assertThatThrownBy(() -> service.find("t-1", 200L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("无权访问该任务");
  }

  @Test
  @DisplayName("任务不存在返回 404")
  void missingTaskReturns404() {
    ChatTaskService service =
        new ChatTaskService(
            mock(com.yangyun.llmai.ai.runtime.AiConversationService.class),
            chatHistoryService,
            mock(ChatAttachmentAssembler.class),
            taskStore,
            properties);

    assertThatThrownBy(() -> service.find("nope", 1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("任务不存在");
  }

  @Test
  @DisplayName("未登录提交的任务不做归属限制（userId 为 null）")
  void anonymousTaskHasNoOwnershipCheck() {
    ChatTaskService service =
        new ChatTaskService(
            mock(com.yangyun.llmai.ai.runtime.AiConversationService.class),
            chatHistoryService,
            mock(ChatAttachmentAssembler.class),
            taskStore,
            properties);
    taskStore.save(ChatTask.pending("t-anon", null, null));

    // 任何 userId 都能查（未登录场景本就不该用异步接口，但不应因归属校验直接 403）
    assertThat(service.find("t-anon", 999L).taskId()).isEqualTo("t-anon");
  }

  @Test
  @DisplayName("超过单人并发上限时拒绝提交")
  void rejectsWhenTooManyRunning() {
    ChatTaskService service =
        new ChatTaskService(
            mock(com.yangyun.llmai.ai.runtime.AiConversationService.class),
            chatHistoryService,
            mock(ChatAttachmentAssembler.class),
            taskStore,
            properties);
    // 假造已达上限的计数
    fakeRedis.put("llmai:chat:task:user:7", 2);

    assertThatThrownBy(
            () ->
                service.submit(
                    new ChatAttachmentAssembler.Assembled("画只猫", java.util.List.of(), "画只猫", null),
                    "sess-1",
                    null,
                    new ChatHistoryService.ChatUser(7L, "tester")))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("个任务在进行中");
  }

  @Test
  @DisplayName("取消后状态为 CANCELLED 且属于终态")
  void cancelMarksFinalStatus() {
    ChatTaskService service =
        new ChatTaskService(
            mock(com.yangyun.llmai.ai.runtime.AiConversationService.class),
            chatHistoryService,
            mock(ChatAttachmentAssembler.class),
            taskStore,
            properties);
    taskStore.save(
        new ChatTask(
            "t-cancel",
            7L,
            "tester",
            ChatTaskStatus.RUNNING,
            "执行中",
            null,
            null,
            System.currentTimeMillis(),
            0L));

    // cancel 返回的是对外视图（不含归属信息），状态仍应为 CANCELLED
    ChatTaskView cancelled = service.cancel("t-cancel", 7L);

    assertThat(cancelled.status()).isEqualTo(ChatTaskStatus.CANCELLED);
    assertThat(cancelled.finishedAt()).isPositive();
  }

  @Test
  @DisplayName("线程池按配置创建，队列满时不无限堆积")
  void executorQueueIsBounded() throws Exception {
    properties.getAsyncTask().setCorePoolSize(2);
    properties.getAsyncTask().setMaxPoolSize(3);
    properties.getAsyncTask().setQueueCapacity(5);

    ChatTaskService service =
        new ChatTaskService(
            mock(com.yangyun.llmai.ai.runtime.AiConversationService.class),
            chatHistoryService,
            mock(ChatAttachmentAssembler.class),
            taskStore,
            properties);

    // 通过反射确认队列容量真的用了配置值（避免为了测试给生产类加可见性）
    var field = ChatTaskService.class.getDeclaredField("executor");
    field.setAccessible(true);
    var executor = (java.util.concurrent.ThreadPoolExecutor) field.get(service);
    assertThat(executor.getQueue().remainingCapacity()).isEqualTo(5);
    assertThat(executor.getCorePoolSize()).isEqualTo(2);

    service.shutdown();
    assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
  }
}
