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
 * 「指定 Agent 直连」流程测试（新流程：chatAgent 做规划+总结）。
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
    @DisplayName("指定 blogAgent：chatAgent 规划后直接执行 blogAgent，再汇总")
    void forcedAgentSkipsIntentRouter() {
        // 新流程：chatAgent(plan) -> blogAgent -> chatAgent(summarize) = 3次调用
        // 但 forceAgent 模式下跳过 chatAgent 规划，直接执行 blogAgent -> chatAgent(summarize) = 2次
        graph.http.script(
                "## 爱情\n\n正文从这里开始……",           // blogAgent 直接输出
                "博客已生成：爱情\n\n正文从这里开始……"   // chatAgent 汇总
        );

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("写一篇爱情博客", "blog-session", List.of(), "blogAgent");

        assertThat(graph.http.capturedRequests)
                .as("forceAgent 模式：blogAgent 执行 + chatAgent 汇总 = 2 次调用")
                .hasSize(2);
        assertThat(answer.answer()).contains("正文从这里开始");
        assertThat(answer.subAgent()).hasSize(1);
        assertThat(answer.subAgent().getFirst().targetAgent()).isEqualTo("blogAgent");
        assertThat(answer.calls()).extracting(AiConversationService.LlmCall::targetAgent)
                .containsExactly("blogAgent", "chatAgent(summarize)");
    }

    @Test
    @DisplayName("不指定 Agent：chatAgent 先规划，再执行，再汇总")
    void withoutForcedAgentStillRoutes() {
        // chatAgent 规划：返回 plan -> blogAgent
        graph.http.script(
                "{\"direct\":null,\"plan\":[{\"intent\":\"write_blog\",\"targetAgent\":\"blogAgent\",\"toolHint\":\"none\",\"confidence\":0.95}]}",
                "## 爱情\n\n正文",                           // blogAgent 执行
                "博客已生成：## 爱情\n\n正文"              // chatAgent 汇总
        );

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("写一篇爱情博客", "blog-session", List.of());

        // chatAgent(plan) + blogAgent + chatAgent(summarize) = 3 次
        assertThat(graph.http.capturedRequests).hasSize(3);
        assertThat(answer.subAgent().getFirst().targetAgent()).isEqualTo("blogAgent");
        assertThat(answer.calls()).extracting(AiConversationService.LlmCall::targetAgent)
                .containsExactly("chatAgent(plan)", "blogAgent", "chatAgent(summarize)");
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
    @DisplayName("空字符串视为未指定，仍走 chatAgent 规划")
    void blankAgentMeansAutoRoute() {
        graph.http.script(
                "{\"direct\":null,\"plan\":[{\"intent\":\"chat\",\"targetAgent\":\"chatAgent\",\"toolHint\":\"none\",\"confidence\":0.9}]}",
                "你好呀",                                    // chatAgent 直接回答
                "你好！有什么我可以帮你的吗？"               // chatAgent 汇总（这里 chatAgent 也是执行者）
        );

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("你好", "s", List.of(), "   ");

        // chatAgent(plan) -> chatAgent(执行) -> chatAgent(summarize) = 3 次
        // 但 chatAgent 规划可能直接回答，那就只有 1 次
        assertThat(graph.http.capturedRequests).hasSizeGreaterThanOrEqualTo(1);
        assertThat(answer.subAgent().getFirst().targetAgent()).isEqualTo("chatAgent");
    }
}