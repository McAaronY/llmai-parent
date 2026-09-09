package com.yangyun.llmai.bot.ai;

import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AI 管家服务测试（迁移点 4）：弱依赖降级 / 同步问答 / 异步回复链路。
 */
@ExtendWith(MockitoExtension.class)
class AiButlerServiceTest {

    @Mock
    private ObjectProvider<AiConversationService> provider;
    @Mock
    private TelegramClient telegram;
    @Mock
    private AiConversationService conversation;

    private AiButlerService service;

    @BeforeEach
    void setUp() {
        service = new AiButlerService(provider, telegram);
        lenient().when(provider.getIfAvailable()).thenReturn(conversation);
    }

    @AfterEach
    void tearDown() {
        // 触发 @PreDestroy 逻辑等价的清理，避免线程泄漏影响后续测试
        service.shutdown();
    }

    @Test
    @DisplayName("available 反映容器中是否存在 AiConversationService")
    void availabilityFlag() {
        assertThat(service.available()).isTrue();
        when(provider.getIfAvailable()).thenReturn(null);
        assertThat(service.available()).isFalse();
    }

    @Test
    @DisplayName("askSync：正常返回 Agent 最终回答")
    void askSyncReturnsAnswer() {
        when(conversation.ask("天气如何"))
                .thenReturn(new AiConversationService.ConversationAnswer(List.of(), "今天晴。"));

        String answer = service.askSync("bot:hash:1", "天气如何");

        assertThat(answer).isEqualTo("今天晴。");
    }

    @Test
    @DisplayName("askSync：Agent 抛异常时返回兜底文案而非向外抛出")
    void askSyncSwallowsErrors() {
        when(conversation.ask(anyString())).thenThrow(new RuntimeException("llm down"));

        String answer = service.askSync("bot:hash:2", "hi");
        assertThat(answer).contains("稍后再试");
    }

    @Test
    @DisplayName("askSync：agent 模块缺席时降级提示")
    void askSyncDegradesWithoutAgent() {
        when(provider.getIfAvailable()).thenReturn(null);

        String answer = service.askSync("bot:hash:3", "hi");
        assertThat(answer).contains("尚未接入");
    }

    @Test
    @DisplayName("askAsync：先 typing 提示，再推送最终回答（异步链路）")
    void askAsyncSendsTypingThenAnswer() throws Exception {
        when(conversation.ask(eq("写首诗")))
                .thenReturn(new AiConversationService.ConversationAnswer(List.of(), "春风拂面…"));

        service.askAsync("plain-token", 777L, "hash", 1L, "alice", "写首诗");

        verify(telegram, org.mockito.Mockito.timeout(2000)).sendChatAction("plain-token", 777L, "typing");
        verify(telegram, org.mockito.Mockito.timeout(2000)).sendMessage(eq("plain-token"), eq(777L), eq("春风拂面…"));
    }

    @Test
    @DisplayName("askAsync：AI 缺席时也会推送降级提示而不是沉默")
    void askAsyncPushesFallback() {
        when(provider.getIfAvailable()).thenReturn(null);

        service.askAsync("plain-token", 888L, "hash", 2L, "bob", "hi");

        verify(telegram, org.mockito.Mockito.timeout(2000))
                .sendMessage(eq("plain-token"), eq(888L), contains("尚未接入"));
    }
}
