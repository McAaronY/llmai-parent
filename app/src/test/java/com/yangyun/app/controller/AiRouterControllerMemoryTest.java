package com.yangyun.app.controller;

import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.agent.IntentRouter;
import com.yangyun.llmai.ai.agent.bootstrap.FinanceAgentBootstrap;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.file.PathGuard;
import com.yangyun.llmai.file.TextDetector;
import io.swagger.v3.oas.annotations.Parameter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.isNull;

@DisplayName("AI 对话入口：文本和文件共用同一个 /ai/chat 接口与 sessionId 记忆链路")
class AiRouterControllerMemoryTest {

    @TempDir
    Path tempDir;

    private AiConversationService conversationService;
    private AgentRegistry agentRegistry;
    private AiRouterController controller;

    @BeforeEach
    void setUp() {
        conversationService = mock(AiConversationService.class);
        PathGuard pathGuard = mock(PathGuard.class);
        when(pathGuard.safeFilePath("ai_chat_files")).thenReturn(tempDir);
        agentRegistry = mock(AgentRegistry.class);
        controller = new AiRouterController(
                conversationService,
                agentRegistry,
                mock(ToolFactory.class),
                mock(IntentRouter.class),
                mock(FinanceAgentBootstrap.class),
                pathGuard,
                new TextDetector());
    }

    @Test
    @DisplayName("纯文本入口和文件入口使用同一个 sessionId")
    @SuppressWarnings("unchecked")
    void textAndFileUseSameSessionId() throws Exception {
        ArgumentCaptor<String> textQueryCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<ContentPart>> textPartsCaptor = ArgumentCaptor.forClass(List.class);
        controller.chat(null, "纯文本：我叫什么？", null, "shared-session", null);
        verify(conversationService).ask(textQueryCaptor.capture(), eq("shared-session"),
                textPartsCaptor.capture(), isNull());
        assertThat(textQueryCaptor.getValue()).isEqualTo("纯文本：我叫什么？");
        assertThat(textPartsCaptor.getValue()).isEmpty();

        clearInvocations(conversationService);

        MockMultipartFile file = new MockMultipartFile("file", "note.txt", "text/plain", "用户名字是张三".getBytes());
        ArgumentCaptor<String> fileQueryCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<ContentPart>> filePartsCaptor = ArgumentCaptor.forClass(List.class);
        controller.chat("看这个文件", null, file, "shared-session", null);
        verify(conversationService).ask(fileQueryCaptor.capture(), eq("shared-session"),
                filePartsCaptor.capture(), isNull());

        assertThat(fileQueryCaptor.getValue())
                .contains("看这个文件")
                .contains("note.txt")
                .contains("本地路径:")
                .doesNotContain("用户名字是张三");
        assertThat(filePartsCaptor.getValue())
                .anySatisfy(part -> {
                    assertThat(part.type()).isEqualTo("text");
                    assertThat(part.text()).contains("用户名字是张三");
                });
    }

    @Test
    @DisplayName("文件上传只把摘要放进会话文本，附件作为模型多模态输入")
    @SuppressWarnings("unchecked")
    void uploadedFileTextIsSeparatedFromAttachments() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "long.txt", "text/plain", "文件正文".getBytes());
        controller.chat("请分析这个文件", null, file, "file-session", null);

        ArgumentCaptor<String> queryCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<ContentPart>> partsCaptor = ArgumentCaptor.forClass(List.class);
        verify(conversationService).ask(queryCaptor.capture(), eq("file-session"),
                partsCaptor.capture(), isNull());

        assertThat(queryCaptor.getValue())
                .contains("请分析这个文件")
                .contains("[文件上传]")
                .doesNotContain("文件正文");
        assertThat(partsCaptor.getValue())
                .hasSize(1)
                .first()
                .satisfies(part -> {
                    assertThat(part.type()).isEqualTo("text");
                    assertThat(part.text()).isEqualTo("文件正文");
                });
    }

    @Test
    @DisplayName("带 agent 参数时透传给会话服务（跳过意图识别由后端决定）")
    @SuppressWarnings("unchecked")
    void agentParamIsPassedThrough() throws Exception {
        when(agentRegistry.get("blogAgent"))
                .thenReturn(java.util.Optional.of(
                        com.yangyun.llmai.ai.agent.Agent.builder("blogAgent").description("博客写作助手").build()));

        controller.chat("写一篇爱情博客", null, null, "blog-session", "blogAgent");

        ArgumentCaptor<List<ContentPart>> partsCaptor = ArgumentCaptor.forClass(List.class);
        verify(conversationService).ask(eq("写一篇爱情博客"), eq("blog-session"),
                partsCaptor.capture(), eq("blogAgent"));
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
    @DisplayName("/ai/chat 只保留 POST multipart，并声明 binary file 参数")
    void chatEndpointIsPostOnlyWithBinaryFile() throws Exception {
        Method chatMethod = Arrays.stream(AiRouterController.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("chat"))
                .findFirst()
                .orElseThrow();

        PostMapping postMapping = chatMethod.getAnnotation(PostMapping.class);
        assertThat(postMapping).isNotNull();
        assertThat(postMapping.value()).containsExactly("/ai/chat");
        assertThat(postMapping.consumes()).containsExactly(MediaType.MULTIPART_FORM_DATA_VALUE);

        assertThat(Arrays.stream(AiRouterController.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("chat"))
                .anyMatch(method -> method.isAnnotationPresent(GetMapping.class))).isFalse();

        Parameter fileParam = Arrays.stream(chatMethod.getParameters())
                .filter(param -> param.getType() == org.springframework.web.multipart.MultipartFile.class)
                .findFirst()
                .orElseThrow()
                .getAnnotation(Parameter.class);

        assertThat(fileParam).isNotNull();
        assertThat(fileParam.schema().type()).isEqualTo("string");
        assertThat(fileParam.schema().format()).isEqualTo("binary");
    }
}
