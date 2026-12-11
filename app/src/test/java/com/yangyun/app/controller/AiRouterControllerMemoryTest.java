package com.yangyun.app.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.app.module.chat.ChatAttachmentAssembler;
import com.yangyun.app.module.chat.ChatHistoryService;
import com.yangyun.app.module.chat.ChatHistoryService.ChatUser;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.agent.IntentRouter;
import com.yangyun.llmai.ai.bootstrap.FinanceAgentBootstrap;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.file.PathGuard;
import com.yangyun.llmai.file.storage.StorageProperties;
import io.swagger.v3.oas.annotations.Parameter;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

@DisplayName("AI 对话入口：文本和文件共用同一个 /api/ai/chat 接口与 sessionId 记忆链路")
class AiRouterControllerMemoryTest {

  @TempDir Path tempDir;

  private AiConversationService conversationService;
  private AgentRegistry agentRegistry;
  private com.yangyun.app.module.chat.ChatHistoryService chatHistoryService;
  private ChatAttachmentAssembler attachmentAssembler;
  private AiRouterController controller;

  @BeforeEach
  void setUp() throws java.io.IOException {
    conversationService = mock(AiConversationService.class);
    PathGuard pathGuard = mock(PathGuard.class);
    when(pathGuard.safeFilePath("ai_chat_files")).thenReturn(tempDir);
    agentRegistry = mock(AgentRegistry.class);
    chatHistoryService = mock(com.yangyun.app.module.chat.ChatHistoryService.class);
    // 附件装配器用真实实现（不是 mock）：这几个用例断言的就是「文件怎么被解析成
    // [文件上传] 正文、多模态附件、入库 historyText」，mock 掉等于把被测行为一起 mock 没了。
    // 存储指向 @TempDir，避免测试往工作区写文件。
    StorageProperties storageProperties = new StorageProperties();
    storageProperties.setRoot(tempDir.toString());
    storageProperties.setType("local");
    attachmentAssembler =
        new ChatAttachmentAssembler(
            new com.yangyun.llmai.file.storage.LocalFileStorage(storageProperties),
            mock(com.yangyun.llmai.file.storage.FileRecordService.class),
            new com.yangyun.llmai.file.TextDetector());
    // 默认会话 ID 透传（真实实现会给登录用户补 user-<id>-default），未登录 = 不落库
    when(chatHistoryService.resolveSessionId(
            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
        .thenAnswer(inv -> inv.getArgument(1));
    controller =
        new AiRouterController(
            conversationService,
            agentRegistry,
            mock(ToolFactory.class),
            emptyMcpClientManagerProvider(),
            mock(IntentRouter.class),
            mock(FinanceAgentBootstrap.class),
            chatHistoryService,
            attachmentAssembler);
  }

  /** MCP 客户端不可用的 ObjectProvider（模拟 MCP 能力未启用，listTools 不剔除任何工具）。 */
  @SuppressWarnings("unchecked")
  private static org.springframework.beans.factory.ObjectProvider<
          com.yangyun.llmai.ai.mcp.McpClientManager>
      emptyMcpClientManagerProvider() {
    org.springframework.beans.factory.ObjectProvider<com.yangyun.llmai.ai.mcp.McpClientManager>
        provider = mock(org.springframework.beans.factory.ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(null);
    return provider;
  }

  @Test
  @DisplayName("纯文本入口和文件入口使用同一个 sessionId")
  @SuppressWarnings("unchecked")
  void textAndFileUseSameSessionId() throws Exception {
    ArgumentCaptor<String> textQueryCaptor = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<List<ContentPart>> textPartsCaptor = ArgumentCaptor.forClass(List.class);
    controller.chat(null, "纯文本：我叫什么？", null, "shared-session", null);
    verify(conversationService)
        .ask(textQueryCaptor.capture(), eq("shared-session"), textPartsCaptor.capture(), isNull());
    assertThat(textQueryCaptor.getValue()).isEqualTo("纯文本：我叫什么？");
    assertThat(textPartsCaptor.getValue()).isEmpty();

    clearInvocations(conversationService);

    MockMultipartFile file =
        new MockMultipartFile("file", "note.txt", "text/plain", "用户名字是张三".getBytes());
    ArgumentCaptor<String> fileQueryCaptor = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<List<ContentPart>> filePartsCaptor = ArgumentCaptor.forClass(List.class);
    controller.chat("看这个文件", null, file, "shared-session", null);
    verify(conversationService)
        .ask(fileQueryCaptor.capture(), eq("shared-session"), filePartsCaptor.capture(), isNull());

    assertThat(fileQueryCaptor.getValue())
        .contains("看这个文件")
        .contains("note.txt")
        .contains("存储位置:")
        .doesNotContain("用户名字是张三");
    assertThat(filePartsCaptor.getValue())
        .anySatisfy(
            part -> {
              assertThat(part.type()).isEqualTo("text");
              assertThat(part.text()).contains("用户名字是张三");
            });
  }

  @Test
  @DisplayName("文件上传只把摘要放进会话文本，附件作为模型多模态输入")
  @SuppressWarnings("unchecked")
  void uploadedFileTextIsSeparatedFromAttachments() throws Exception {
    MockMultipartFile file =
        new MockMultipartFile("file", "long.txt", "text/plain", "文件正文".getBytes());
    controller.chat("请分析这个文件", null, file, "file-session", null);

    ArgumentCaptor<String> queryCaptor = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<List<ContentPart>> partsCaptor = ArgumentCaptor.forClass(List.class);
    verify(conversationService)
        .ask(queryCaptor.capture(), eq("file-session"), partsCaptor.capture(), isNull());

    assertThat(queryCaptor.getValue())
        .contains("请分析这个文件")
        .contains("[文件上传]")
        .doesNotContain("文件正文");
    assertThat(partsCaptor.getValue())
        .hasSize(1)
        .first()
        .satisfies(
            part -> {
              assertThat(part.type()).isEqualTo("text");
              assertThat(part.text()).isEqualTo("文件正文");
            });
  }

  @Test
  @DisplayName("带 agent 参数时透传给会话服务（跳过意图识别由后端决定）")
  @SuppressWarnings("unchecked")
  void agentParamIsPassedThrough() throws Exception {
    when(agentRegistry.get("blogAgent"))
        .thenReturn(
            java.util.Optional.of(
                com.yangyun.llmai.ai.agent.Agent.builder("blogAgent")
                    .description("博客写作助手")
                    .build()));

    controller.chat("写一篇爱情博客", null, null, "blog-session", "blogAgent");

    ArgumentCaptor<List<ContentPart>> partsCaptor = ArgumentCaptor.forClass(List.class);
    verify(conversationService)
        .ask(eq("写一篇爱情博客"), eq("blog-session"), partsCaptor.capture(), eq("blogAgent"));
  }

  @Test
  @DisplayName("agent 不存在：返回业务错误码 400，不调会话服务")
  void unknownAgentReturnsBusinessError() throws Exception {
    when(agentRegistry.get("ghost")).thenReturn(java.util.Optional.empty());

    var resp = controller.chat("帮我写篇博客", null, null, null, "ghost");

    assertThat(resp.getCode()).isEqualTo(400);
    assertThat(resp.getMessage()).contains("ghost");
    org.mockito.Mockito.verifyNoInteractions(conversationService);
  }

  @Test
  @DisplayName("登录用户：一轮问答完成后写入会话历史（绑定 userId）")
  void loggedInUserTurnIsPersisted() throws Exception {
    ChatUser user = new ChatUser(7L, "xiaoyang");
    when(chatHistoryService.currentUser()).thenReturn(user);
    when(conversationService.ask(any(), any(), any(), isNull())).thenReturn(answer("sess-1"));

    controller.chat("北京今天天气怎么样", null, null, "sess-1", null);

    ArgumentCaptor<ChatHistoryService.Turn> turnCaptor =
        ArgumentCaptor.forClass(ChatHistoryService.Turn.class);
    verify(chatHistoryService)
        .saveTurn(org.mockito.ArgumentMatchers.eq(user), turnCaptor.capture());
    assertThat(turnCaptor.getValue().sessionId()).isEqualTo("sess-1");
    assertThat(turnCaptor.getValue().userContent()).isEqualTo("北京今天天气怎么样");
    assertThat(turnCaptor.getValue().assistantContent()).isEqualTo("北京今天晴。");
    // 真名只进库（model_real），响应用的是脱敏后的 model
    assertThat(turnCaptor.getValue().realModel()).isEqualTo("real-secret-model");
  }

  @Test
  @DisplayName("未登录：以 user=null 交给服务层，服务层自己跳过落库（需求2）")
  void anonymousUserTurnIsNotPersisted() throws Exception {
    when(chatHistoryService.currentUser()).thenReturn(null);
    when(conversationService.ask(any(), any(), any(), isNull())).thenReturn(answer(null));

    var resp = controller.chat("北京天气", null, null, null, null);

    assertThat(resp.getCode()).isEqualTo(200);
    assertThat(resp.getData().answer()).isEqualTo("北京今天晴。");
    // 入口只负责把「有没有登录」传下去；真正不写 DB 的行为在 ChatHistoryServiceTest 里断言
    verify(chatHistoryService).saveTurn(isNull(), org.mockito.ArgumentMatchers.any());
  }

  @Test
  @DisplayName("sessionId 属于别人：提问前就拒，不调大模型")
  void foreignSessionIdIsRejectedBeforeLlm() {
    when(chatHistoryService.currentUser()).thenReturn(new ChatUser(7L, "xiaoyang"));
    org.mockito.Mockito.doThrow(new BusinessException(403, "会话不存在或不属于当前用户"))
        .when(chatHistoryService)
        .checkOwnership(org.mockito.ArgumentMatchers.any(), eq("sess-x"));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> controller.chat("接着聊", null, null, "sess-x", null))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不属于当前用户");
    org.mockito.Mockito.verifyNoInteractions(conversationService);
  }

  @Test
  @DisplayName("上传文件时：入库的是「用户原话 + 文件名」，不写服务器存储细节")
  void storedUserTextHasNoServerPath() throws Exception {
    when(chatHistoryService.currentUser()).thenReturn(new ChatUser(7L, "xiaoyang"));
    when(conversationService.ask(any(), any(), any(), isNull())).thenReturn(answer("sess-2"));
    MockMultipartFile file =
        new MockMultipartFile("file", "note.txt", "text/plain", "正文".getBytes());

    controller.chat("分析这个文件", null, file, "sess-2", null);

    ArgumentCaptor<ChatHistoryService.Turn> turnCaptor =
        ArgumentCaptor.forClass(ChatHistoryService.Turn.class);
    verify(chatHistoryService).saveTurn(org.mockito.ArgumentMatchers.any(), turnCaptor.capture());
    assertThat(turnCaptor.getValue().userContent())
        .contains("分析这个文件")
        .contains("note.txt")
        .doesNotContain("存储对象键");
    assertThat(turnCaptor.getValue().attachments()).isEqualTo("note.txt");
  }

  private static AiConversationService.ConversationAnswer answer(String memorySessionId) {
    return new AiConversationService.ConversationAnswer(
        List.of(),
        "北京今天晴。",
        "YYL 模型",
        new com.yangyun.llmai.ai.dto.TokenUsage(30, 8, 38, 0),
        List.of(),
        List.of(),
        null,
        memorySessionId,
        "real-secret-model");
  }

  @Test
  @DisplayName("/api/ai/chat 只保留 POST multipart，并声明 binary file 参数")
  void chatEndpointIsPostOnlyWithBinaryFile() throws Exception {
    Method chatMethod =
        Arrays.stream(AiRouterController.class.getDeclaredMethods())
            .filter(method -> method.getName().equals("chat"))
            .findFirst()
            .orElseThrow();

    PostMapping postMapping = chatMethod.getAnnotation(PostMapping.class);
    assertThat(postMapping).isNotNull();
    assertThat(postMapping.value()).containsExactly("/api/ai/chat");
    assertThat(postMapping.consumes()).containsExactly(MediaType.MULTIPART_FORM_DATA_VALUE);

    assertThat(
            Arrays.stream(AiRouterController.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("chat"))
                .anyMatch(method -> method.isAnnotationPresent(GetMapping.class)))
        .isFalse();

    Parameter fileParam =
        Arrays.stream(chatMethod.getParameters())
            .filter(
                param -> param.getType() == org.springframework.web.multipart.MultipartFile.class)
            .findFirst()
            .orElseThrow()
            .getAnnotation(Parameter.class);

    assertThat(fileParam).isNotNull();
    assertThat(fileParam.schema().type()).isEqualTo("string");
    assertThat(fileParam.schema().format()).isEqualTo("binary");
  }
}
