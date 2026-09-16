package com.yangyun.llmai.ai.flow;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 「指定 Agent 直连」流程测试（2026-09-16 新增）。
 *
 * <p>背景：博客编辑器把一整段写作模板发给 {@code /ai/chat}，这段文本既要过意图识别、
 * 又长得像给模型的直指令 —— 现场意图识别直接替用户把文章写完，导致整轮降级到 chatAgent。
 * 调用方本来就知道要找谁，就没必要再花一次大模型调用去猜。</p>
 */
class ForceAgentFlowTest {

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        graph.registry.register(Agent.builder("chatAgent")
                .description("通用对话助手").systemPrompt("你是助手").build());
        graph.registry.register(Agent.builder("blogAgent")
                .description("博客写作助手").systemPrompt("你是博客写作助手").build());
    }

    @Test
    @DisplayName("指定 blogAgent：只发一次 LLM 请求，完全不走意图识别")
    void forcedAgentSkipsIntentRouter() {
        graph.http.script("## 爱情\n\n正文从这里开始……");

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("写一篇爱情博客", "blog-session", List.of(), "blogAgent");

        assertThat(graph.http.capturedRequests)
                .as("省掉意图识别那一次调用")
                .hasSize(1);
        assertThat(answer.answer()).contains("正文从这里开始");
        assertThat(answer.intents()).hasSize(1);
        assertThat(answer.intents().getFirst().targetAgent()).isEqualTo("blogAgent");
        assertThat(answer.intents().getFirst().intent()).isEqualTo("manual");
        assertThat(answer.calls()).extracting(AiConversationService.LlmCall::targetAgent)
                .containsExactly("blogAgent");
        // 只发了一个请求，且这个请求的人设就是 blogAgent 的 systemPrompt
        String systemMessage = graph.http.capturedRequests.getFirst()
                .get("messages").get(0).get("content").asText();
        assertThat(systemMessage).startsWith("你是博客写作助手");
    }

    @Test
    @DisplayName("不指定 Agent：仍然走意图识别（两次 LLM 请求）")
    void withoutForcedAgentStillRoutes() {
        graph.http.script(
                "[{\"intent\":\"write_blog\",\"confidence\":0.95,\"targetAgent\":\"blogAgent\",\"toolHint\":\"none\",\"message\":\"\"}]",
                "## 爱情\n\n正文");

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("写一篇爱情博客", "blog-session", List.of());

        assertThat(graph.http.capturedRequests).hasSize(2);
        assertThat(answer.intents().getFirst().targetAgent()).isEqualTo("blogAgent");
        assertThat(answer.calls()).extracting(AiConversationService.LlmCall::targetAgent)
                .containsExactly("__intent_router__", "blogAgent");
    }

    @Test
    @DisplayName("指定了不存在的 Agent：直接报错，不静默改用别的 Agent")
    void unknownAgentFailsFast() {
        assertThatThrownBy(() -> graph.conversationService.ask("写一篇博客", "s", List.of(), "blogWrter"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blogWrter");
        assertThat(graph.http.capturedRequests).as("没发出任何 LLM 请求").isEmpty();
    }

    @Test
    @DisplayName("空字符串视为未指定，仍走意图识别")
    void blankAgentMeansAutoRoute() {
        graph.http.script(
                "[{\"intent\":\"chat\",\"confidence\":0.9,\"targetAgent\":\"chatAgent\",\"toolHint\":\"none\",\"message\":\"\"}]",
                "你好呀");

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("你好", "s", List.of(), "   ");

        assertThat(graph.http.capturedRequests).hasSize(2);
        assertThat(answer.intents().getFirst().targetAgent()).isEqualTo("chatAgent");
    }
}
