package com.yangyun.app.controller;

import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.agent.IntentRouter;
import com.yangyun.llmai.ai.agent.bootstrap.FinanceAgentBootstrap;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.file.PathGuard;
import com.yangyun.llmai.file.TextDetector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("AI 对话入口：文本和文件共用同一个 /ai/chat 接口与 sessionId 记忆链路")
class AiRouterControllerMemoryTest {

    @TempDir
    Path tempDir;

    private AiConversationService conversationService;
    private AiRouterController controller;

    @BeforeEach
    void setUp() {
        conversationService = mock(AiConversationService.class);
        PathGuard pathGuard = mock(PathGuard.class);
        when(pathGuard.safeFilePath("ai_chat_files")).thenReturn(tempDir);
        controller = new AiRouterController(
                conversationService,
                mock(AgentRegistry.class),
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
        controller.chat(null, "纯文本：我叫什么？", null, "shared-session");
        verify(conversationService).ask(textQueryCaptor.capture(), eq("shared-session"), textPartsCaptor.capture());
        assertThat(textQueryCaptor.getValue()).isEqualTo("纯文本：我叫什么？");
        assertThat(textPartsCaptor.getValue()).isEmpty();

        clearInvocations(conversationService);

        MockMultipartFile file = new MockMultipartFile("file", "note.txt", "text/plain", "用户名字是张三".getBytes());
        ArgumentCaptor<String> fileQueryCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<ContentPart>> filePartsCaptor = ArgumentCaptor.forClass(List.class);
        controller.chat("看这个文件", null, file, "shared-session");
        verify(conversationService).ask(fileQueryCaptor.capture(), eq("shared-session"), filePartsCaptor.capture());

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
        controller.chat("请分析这个文件", null, file, "file-session");

        ArgumentCaptor<String> queryCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<ContentPart>> partsCaptor = ArgumentCaptor.forClass(List.class);
        verify(conversationService).ask(queryCaptor.capture(), eq("file-session"), partsCaptor.capture());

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
}
