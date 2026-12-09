package com.yangyun.app.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.controller.BrowserAgentDtos.CompleteRequest;
import com.yangyun.app.controller.BrowserAgentDtos.CompleteResponse;
import com.yangyun.app.controller.BrowserAgentDtos.ExecuteToolRequest;
import com.yangyun.app.controller.BrowserAgentDtos.ToolMetaItem;
import com.yangyun.app.module.chat.ChatHistoryService;
import com.yangyun.llmai.ai.client.LlmRequestExecutor;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rag.service.RagRetriever;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 浏览器 Agent 中转接口单测。 */
class BrowserAgentControllerTest {

  private LlmRequestExecutor executor;
  private ToolFactory toolFactory;
  private BrowserAgentController controller;

  @BeforeEach
  void setUp() throws Exception {
    executor = mock(LlmRequestExecutor.class);
    toolFactory = mock(ToolFactory.class);
    AgentConfigProperties props = new AgentConfigProperties();
    props.setBaseUrl("http://localhost/v1");
    props.setApiKey("k");
    props.setDefaultModel("m");
    controller =
        new BrowserAgentController(
            executor,
            props,
            toolFactory,
            new ObjectMapper(),
            mock(RagRetriever.class),
            mock(ChatHistoryService.class));
  }

  @Test
  void 单次模型调用只请求一次不循环() throws Exception {
    when(executor.chat(any(), any(), any()))
        .thenReturn(
            new ChatResponse(
                List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", "hello"), "stop")),
                null));

    CompleteResponse response =
        controller
            .complete(
                new CompleteRequest(List.of(new ChatMessage("user", "hi")), List.of(), null, null))
            .getData();

    assertThat(response.text()).isEqualTo("hello");
    assertThat(response.model()).isEqualTo("YYL 模型");
    verify(executor, times(1)).chat(any(), any(), any());
  }

  @Test
  void 空messages返回400() throws Exception {
    assertThatThrownBy(
            () -> controller.complete(new CompleteRequest(List.of(), List.of(), null, null)))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void 非法role返回400() throws Exception {
    assertThatThrownBy(
            () ->
                controller.complete(
                    new CompleteRequest(
                        List.of(new ChatMessage("notarole", "hi")), List.of(), null, null)))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void 工具清单只含开放工具与知识库工具() {
    ToolDefinition open =
        ToolDefinition.builder("be_open", "开放工具")
            .handler(args -> "ok")
            .browserCallable(true)
            .build();
    ToolDefinition closed =
        ToolDefinition.builder("be_closed", "未开放工具").handler(args -> "ok").build();
    when(toolFactory.all()).thenReturn(List.of(open, closed));

    List<ToolMetaItem> items = controller.tools().getData();

    assertThat(items).extracting(ToolMetaItem::name).containsExactly("be_open", "be_kb_search");
  }

  @Test
  void 未开放工具禁止执行() {
    when(toolFactory.get("be_closed")).thenReturn(null);
    assertThatThrownBy(() -> controller.execute(new ExecuteToolRequest("be_closed", Map.of())))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void 工具名与参数为空均返回400() {
    assertThatThrownBy(() -> controller.execute(new ExecuteToolRequest(" ", Map.of())))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("工具名不能为空");

    when(toolFactory.get("be_open"))
        .thenReturn(ToolDefinition.builder("be_open", "开放工具").handler(args -> "ok").build());
    // arguments 为 null 时走空参数，由工具自身校验；这里只验证不会被 NPE 穿透
    assertThatThrownBy(() -> controller.execute(new ExecuteToolRequest("be_open", null)))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void 工具执行失败返回可读错误码502() {
    ToolDefinition open =
        ToolDefinition.builder("be_open", "开放工具")
            .handler(args -> "ok")
            .browserCallable(true)
            .build();
    when(toolFactory.get("be_open")).thenReturn(open);
    when(toolFactory.invokeOutcome(eq("be_open"), any())).thenReturn(ToolOutcome.error("下游服务异常"));

    assertThatThrownBy(() -> controller.execute(new ExecuteToolRequest("be_open", Map.of("a", 1))))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("工具执行失败");
  }

  @Test
  void 开放工具缺少必填参数返回400() {
    ToolDefinition open =
        ToolDefinition.builder("be_open", "开放工具")
            .schema(Map.of("type", "object", "required", List.of("city")))
            .handler(args -> "ok")
            .browserCallable(true)
            .build();
    when(toolFactory.get("be_open")).thenReturn(open);

    // 缺少 schema 声明的必填参数 city，快速失败，不把非法参数送给工具
    assertThatThrownBy(
            () -> controller.execute(new ExecuteToolRequest("be_open", Map.of("other", "x"))))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("city");
    verify(toolFactory, never()).invokeOutcome(any(), any());
  }

  @Test
  void 消息超过200条返回400() throws Exception {
    List<ChatMessage> messages = new ArrayList<>();
    for (int i = 0; i < 201; i++) {
      messages.add(new ChatMessage("user", "hi"));
    }

    assertThatThrownBy(
            () -> controller.complete(new CompleteRequest(messages, List.of(), null, null)))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("messages 条数超过上限");
  }

  @Test
  void 模型调用异常返回502且不泄露供应商信息() throws Exception {
    when(executor.chat(any(), any(), any()))
        .thenThrow(new RuntimeException("upstream key=sk-secret"));

    assertThatThrownBy(
            () ->
                controller.complete(
                    new CompleteRequest(
                        List.of(new ChatMessage("user", "hi")), List.of(), null, null)))
        .isInstanceOf(BusinessException.class)
        .satisfies(
            e -> {
              BusinessException be = (BusinessException) e;
              assertThat(be.getCode()).isEqualTo(502);
              assertThat(be.getMessage()).doesNotContain("sk-secret");
            });
  }

  @Test
  void 前端执行器工具不出现在清单中() {
    ToolDefinition frontend =
        ToolDefinition.builder("fe_click", "浏览器点击")
            .handler(args -> "ok")
            .executor(ToolExecutor.FRONTEND)
            .browserCallable(true)
            .build();
    ToolDefinition backend =
        ToolDefinition.builder("be_open", "开放工具")
            .handler(args -> "ok")
            .browserCallable(true)
            .build();
    when(toolFactory.all()).thenReturn(List.of(frontend, backend));

    List<ToolMetaItem> items = controller.tools().getData();

    assertThat(items).extracting(ToolMetaItem::name).doesNotContain("fe_click");
    assertThat(items)
        .extracting(ToolMetaItem::source)
        .containsExactly("FUNCTION", "KNOWLEDGE_BASE");
  }

  @Test
  @SuppressWarnings("unchecked")
  void 扁平工具定义被规范化为OpenAI标准格式() throws Exception {
    when(executor.chat(any(), any(), any()))
        .thenReturn(
            new ChatResponse(
                List.of(new ChatResponse.Choice(0, new ChatMessage("assistant", "ok"), "stop")),
                null));

    Map<String, Object> schema =
        Map.of("type", "object", "properties", Map.of("x", Map.of("type", "string")));
    Map<String, Object> flatTool =
        Map.of("name", "mes_fill", "description", "填表", "inputSchema", schema, "source", "LOCAL");
    controller.complete(
        new CompleteRequest(List.of(new ChatMessage("user", "hi")), List.of(flatTool), null, null));

    ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
    verify(executor).chat(any(), any(), captor.capture());
    Map<String, Object> sent = captor.getValue().get(0);
    assertThat(sent).containsEntry("type", "function");
    assertThat((Map<String, Object>) sent.get("function"))
        .containsEntry("name", "mes_fill")
        .containsEntry("description", "填表")
        .containsEntry("parameters", schema);
  }
}
