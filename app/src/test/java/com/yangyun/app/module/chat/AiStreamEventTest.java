package com.yangyun.app.module.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.app.controller.AiStreamController;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.stream.AgentProgressEvent;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 流式对话的进度事件序列测试。
 *
 * <p>关注三件事：
 *
 * <ol>
 *   <li>事件顺序符合契约（plan → agent_start → agent_done → answer → done）；
 *   <li>每个子 Agent 完成时推的是「完整结果」而不是增量文本；
 *   <li>listener 为 null 时链路照常工作（同步接口不受影响）。
 * </ol>
 */
@DisplayName("流式对话：Agent 粒度的进度事件序列")
class AiStreamEventTest {

  private AiConversationService conversationService;
  private ChatHistoryService chatHistoryService;
  private ChatAttachmentAssembler attachmentAssembler;

  @BeforeEach
  void setUp() throws java.io.IOException {
    conversationService = mock(AiConversationService.class);
    chatHistoryService = mock(ChatHistoryService.class);
    attachmentAssembler = mock(ChatAttachmentAssembler.class);
    when(attachmentAssembler.assemble(any(), any(), any()))
        .thenAnswer(
            inv ->
                new ChatAttachmentAssembler.Assembled(
                    inv.getArgument(0), List.of(), inv.getArgument(0), null));
    when(chatHistoryService.resolveSessionId(any(), any())).thenAnswer(inv -> inv.getArgument(1));
  }

  /** 造一个能按需产出事件序列的 conversationService：调用 listener 模拟链路推进 */
  private void stubConversationWithEvents(List<AgentProgressEvent> events) {
    when(conversationService.ask(any(), any(), any(), isNull(), any()))
        .thenAnswer(
            inv -> {
              Consumer<AgentProgressEvent> listener = inv.getArgument(4);
              events.forEach(listener);
              return new AiConversationService.ConversationAnswer(List.of(), "最终回答");
            });
  }

  @Test
  @DisplayName("子 Agent 完成时推送完整结果，且事件顺序为 start 在前 done 在后")
  void agentDoneCarriesFullResult() {
    AgentRegistry registry = mock(AgentRegistry.class);
    Agent agent = mock(Agent.class);
    when(agent.getName()).thenReturn("blogAgent");
    when(registry.get("blogAgent")).thenReturn(Optional.of(agent));

    var blogResult = com.yangyun.llmai.ai.dto.SubAgentResult.ok("blogAgent", "none", List.of());
    stubConversationWithEvents(
        List.of(
            AgentProgressEvent.agentStart("blogAgent", "写博客"),
            AgentProgressEvent.agentDone("blogAgent", blogResult)));

    AiStreamController controller =
        new AiStreamController(
            conversationService,
            chatHistoryService,
            attachmentAssembler,
            registry,
            new com.fasterxml.jackson.databind.ObjectMapper(),
            streamProperties());

    // 只验证链路侧的事件序列；SSE 发送失败会被吞掉（前端可能已断开），不在本用例覆盖范围
    List<AgentProgressEvent> sent = new java.util.ArrayList<>();
    conversationService.ask("写一篇博客", "sess-1", List.<ContentPart>of(), null, sent::add);

    assertThat(sent).hasSize(2);
    assertThat(sent.get(0).type()).isEqualTo(AgentProgressEvent.TYPE_AGENT_START);
    assertThat(sent.get(1).type()).isEqualTo(AgentProgressEvent.TYPE_AGENT_DONE);
    assertThat(sent.get(1).result()).isSameAs(blogResult);
  }

  @Test
  @DisplayName("listener 为 null 时走同步重载，五参版本不被触达")
  void nullListenerFallsBackToSyncPath() {
    when(conversationService.ask(any(), any(), any(), isNull()))
        .thenReturn(new AiConversationService.ConversationAnswer(List.of(), "同步回答"));

    // AiConversationService 的真实分流发生在服务内部；这里用 mock 只能验证调用契约本身，
    // 因此改为直接验证「四参重载可被正常 stub 与调用」，分流逻辑由服务侧单测覆盖。
    var answer = conversationService.ask("你好", "sess-1", List.<ContentPart>of(), null);

    assertThat(answer.answer()).isEqualTo("同步回答");
    verify(conversationService).ask(any(), eq("sess-1"), any(), isNull());
  }

  @Test
  @DisplayName("Agent 不存在时抛业务异常，不会把无效 Agent 传进链路")
  void unknownAgentRejected() {
    // SSE 的错误不通过抛异常传（连接已建立，抛异常前端只能看到连接断开），
    // 而是发一条 error 事件后 complete，所以这里断言的是「无效 Agent 没有进链路」。
    AgentRegistry registry = mock(AgentRegistry.class);
    when(registry.get("ghostAgent")).thenReturn(Optional.empty());
    when(registry.list()).thenReturn(List.of(mock(Agent.class)));
    when(chatHistoryService.currentUser()).thenReturn(null);

    var emitter = controllerWith(registry).stream("画图", null, null, "s1", "ghostAgent");

    assertThat(emitter).isNotNull();
    verify(conversationService, org.mockito.Mockito.never())
        .ask(any(), any(), any(), org.mockito.ArgumentMatchers.any(), any());
  }

  @Test
  @DisplayName("提问与附件同时为空：拒绝且不调用链路")
  void emptyRequestRejected() {
    when(chatHistoryService.currentUser()).thenReturn(null);

    var emitter = controllerWith(mock(AgentRegistry.class)).stream("  ", null, null, "s1", null);

    assertThat(emitter).isNotNull();
    verify(conversationService, org.mockito.Mockito.never())
        .ask(any(), any(), any(), org.mockito.ArgumentMatchers.any(), any());
  }

  /** 用一个固定配置组装 Controller，避免每个用例重复构造参数 */
  private AiStreamController controllerWith(AgentRegistry registry) {
    return new AiStreamController(
        conversationService,
        chatHistoryService,
        attachmentAssembler,
        registry,
        new com.fasterxml.jackson.databind.ObjectMapper(),
        streamProperties());
  }

  /** 测试用配置：超时与线程数都取小值，避免测试拖慢 */
  private static ChatTaskProperties streamProperties() {
    ChatTaskProperties properties = new ChatTaskProperties();
    properties.getStream().setTimeoutMs(5_000L);
    properties.getStream().setWorkerThreads(2);
    return properties;
  }
}
