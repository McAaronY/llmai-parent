package com.yangyun.app.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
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
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rag.service.RagRetriever;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
  void 空messages返回400() {
    assertThatThrownBy(
            () -> controller.complete(new CompleteRequest(List.of(), List.of(), null, null)))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void 非法role返回400() {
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
}
