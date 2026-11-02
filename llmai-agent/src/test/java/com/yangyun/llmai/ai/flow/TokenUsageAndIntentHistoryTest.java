package com.yangyun.llmai.ai.flow;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.IntentRouter;
import com.yangyun.llmai.ai.client.ModelNames;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.RouteResult;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.fixture.WeatherReport;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 两个新增能力的端到端测试：
 * <ol>
 *   <li>Agent / 路由调用返回 model + token usage（多轮工具调用时跨轮累加）</li>
 *   <li>IntentRouter 持有"近 N 轮路由历史"，下次识别时拼到 system prompt，
 *       帮助大模型保持路由一致性（减少幻觉）</li>
 * </ol>
 */
class TokenUsageAndIntentHistoryTest {

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        // 让 routerAgent 走专属模型，便于断言 model 透传
        var routerInstance = new com.yangyun.llmai.ai.config.AgentConfigProperties.AgentInstance();
        routerInstance.setModel("router-test-model");
        routerInstance.setTemperature(0.0);
        graph.props.getAgents().put("routerAgent", routerInstance);

        graph.toolFactory.registerDynamic("queryWeather", "查天气",
                "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}},\"required\":[\"city\"]}",
                List.of("chatAgent"), false,
                args -> new WeatherReport("北京", "晴", 25.0));

        graph.registry.register(Agent.builder("chatAgent")
                .description("通用对话助手").systemPrompt("你是助手")
                .tool("queryWeather").memoryEnabled(true).build());
        graph.registry.register(Agent.builder("newsAgent")
                .description("查询新闻").systemPrompt("你是新闻助手").build());
    }

    // ==================== 1. Token / Model 透出 ====================

    @Test
    @DisplayName("意图识别：RouteResult 带 model + usage，且与 ResolvedConfig 一致")
    void intentRouteCarriesModelAndUsage() {
        graph.http.script("""
                {"choices":[{"index":0,"finish_reason":"stop",
                  "message":{"role":"assistant","content":"[{\\"intent\\":\\"chat\\",\\"confidence\\":0.9,\\"targetAgent\\":\\"chatAgent\\",\\"toolHint\\":\\"none\\",\\"message\\":\\"\\"}]"}}],
                 "usage":{"prompt_tokens":123,"completion_tokens":45,"total_tokens":168,"cached_tokens":80}}
                """);

        List<RouteResult> routes = graph.intentRouter.recognize("你好", "test-session");

        assertThat(routes).hasSize(1);
        RouteResult r = routes.getFirst();
        assertThat(r.model()).isEqualTo("router-test-model");
        assertThat(r.usage().promptTokens()).isEqualTo(123);
        assertThat(r.usage().completionTokens()).isEqualTo(45);
        assertThat(r.usage().totalTokens()).isEqualTo(168);
        assertThat(r.usage().cachedTokens()).isEqualTo(80);
    }

    @Test
    @DisplayName("多轮工具调用：token usage 跨轮累加，model 取最后一轮")
    void multiRoundToolCallAccumulatesUsage() throws Exception {
        // 本测试直接调 LlmChatClient.runWithToolsResult，不走 IntentRouter，
        // 所以 stub 只需要给 chatAgent 的两轮响应（顺序即为调用顺序）。
        // 1) 第1轮：要求调工具
        String round1 = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"c1","type":"function",
                  "function":{"name":"queryWeather","arguments":"{\\"city\\":\\"北京\\"}"}}]}}],
                 "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15,"cached_tokens":0}}
                """;
        // 2) 第2轮：最终回答
        String round2 = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"北京今天晴。"}}],
                 "usage":{"prompt_tokens":20,"completion_tokens":7,"total_tokens":27,"cached_tokens":12}}
                """;
        graph.http.script(round1, round2);

        LlmResult result = graph.chatClient.runWithToolsResult(
                graph.registry.require("chatAgent"), "北京天气");

        assertThat(result.text()).isEqualTo("北京今天晴。");
        // model = chatAgent 走全局默认模型
        assertThat(result.model()).isEqualTo(graph.props.getDefaultModel());
        // usage 跨轮累加
        assertThat(result.usage().promptTokens()).isEqualTo(30);
        assertThat(result.usage().completionTokens()).isEqualTo(12);
        assertThat(result.usage().totalTokens()).isEqualTo(42);
        assertThat(result.usage().cachedTokens()).isEqualTo(12);
    }

    @Test
    @DisplayName("AiConversationService: ConversationAnswer 含本轮 model + 累计 usage + 调用明细")
    void conversationAnswerAggregatesAcrossAgents() {
        // 1) 意图识别（含 usage 50/20/70/10）
        String intent = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"[{\\"intent\\":\\"weather\\",\\"confidence\\":0.9,\\"targetAgent\\":\\"chatAgent\\",\\"toolHint\\":\\"queryWeather\\",\\"message\\":\\"\\"}]"}}],
                 "usage":{"prompt_tokens":50,"completion_tokens":20,"total_tokens":70,"cached_tokens":10}}
                """;
        // 2) chatAgent 一次性直接回答（30/8/38/0）
        String chat = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"北京今天晴。"}}],
                 "usage":{"prompt_tokens":30,"completion_tokens":8,"total_tokens":38,"cached_tokens":0}}
                """;
        graph.http.script(intent, chat);

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("北京天气");

        assertThat(answer.answer()).isEqualTo("北京今天晴。");
        // 主模型：出参已脉敏，用户只能看到「YYL 模型」（需求：不能把真实模型名告诉用户）
        assertThat(answer.model()).isEqualTo(ModelNames.PUBLIC_MODEL);
        assertThat(answer.model()).isNotEqualTo(graph.props.getDefaultModel());
        // 累计 = 意图(50/20/70/10) + chat(30/8/38/0)
        assertThat(answer.usage().promptTokens()).isEqualTo(80);
        assertThat(answer.usage().completionTokens()).isEqualTo(28);
        assertThat(answer.usage().totalTokens()).isEqualTo(108);
        assertThat(answer.usage().cachedTokens()).isEqualTo(10);
        // 调用明细：1 意图 + 1 chat
        assertThat(answer.calls()).hasSize(2);
        assertThat(answer.calls().get(0).targetAgent()).isEqualTo("__intent_router__");
        // 调用明细里的模型名同样是脉敏后的（真实名只在服务端日志与 DB 内部列）
        assertThat(answer.calls().get(0).result().model()).isEqualTo(ModelNames.PUBLIC_MODEL);
        assertThat(answer.calls().get(1).targetAgent()).isEqualTo("chatAgent");
    }

    @Test
    @DisplayName("Cached tokens 缺失时仍能解析（部分供应商不返回该字段）")
    void missingCachedTokensHandledGracefully() {
        String intent = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"[{\\"intent\\":\\"chat\\",\\"confidence\\":0.8,\\"targetAgent\\":\\"chatAgent\\",\\"toolHint\\":\\"none\\",\\"message\\":\\"\\"}]"}}],
                 "usage":{"prompt_tokens":12,"completion_tokens":3,"total_tokens":15}}
                """;
        String chat = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"好的。"}}],"usage":{}}
                """;
        graph.http.script(intent, chat);

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("hi");

        assertThat(answer.usage().promptTokens()).isEqualTo(12);
        assertThat(answer.usage().cachedTokens()).isNull();
    }

    // ==================== 2. IntentRouter 路由历史 ====================

    @Test
    @DisplayName("多轮意图识别：第二轮 system prompt 含第一轮 (user → targetAgent) 历史")
    void routeHistoryIsFedBackToModel() {
        // 第1轮：路由到 newsAgent
        graph.http.script("""
                [{"intent":"news","confidence":0.9,"targetAgent":"newsAgent","toolHint":"none","message":""}]
                """);
        graph.intentRouter.recognize("今天有什么新闻", "test-session");

        // 第2轮：用户接着问相关话题（即使输入模棱两可，模型应倾向 newsAgent）
        graph.http.script("""
                [{"intent":"news","confidence":0.85,"targetAgent":"newsAgent","toolHint":"none","message":""}]
                """);
        graph.intentRouter.recognize("科技方面的呢", "test-session");

        var request = graph.http.capturedRequests.get(1);
        String systemPrompt = request.get("messages").get(0).get("content").asText();
        // 历史必须出现在 system prompt 里
        assertThat(systemPrompt)
                .contains("近几轮路由参考")
                .contains("今天有什么新闻")
                .contains("newsAgent");
    }

    @Test
    @DisplayName("clearRouteHistory：清空后下一轮 system prompt 不再含历史")
    void clearRouteHistoryRemovesContext() {
        graph.http.script(
                """
                [{"intent":"news","confidence":0.9,"targetAgent":"newsAgent","toolHint":"none","message":""}]
                """,
                """
                [{"intent":"chat","confidence":0.5,"targetAgent":"chatAgent","toolHint":"none","message":""}]
                """);
        graph.intentRouter.recognize("新闻", "test-session");
        graph.intentRouter.clearRouteHistory();
        graph.intentRouter.recognize("随便聊", "test-session");

        var secondReq = graph.http.capturedRequests.get(1);
        String sp = secondReq.get("messages").get(0).get("content").asText();
        assertThat(sp).doesNotContain("近几轮路由参考");
    }

    @Test
    @DisplayName("IntentRouter 自身使用专用 memory key，与业务 agent 记忆隔离")
    void intentRouterUsesDedicatedMemoryKey() {
        graph.http.script("""
                [{"intent":"news","confidence":0.9,"targetAgent":"newsAgent","toolHint":"none","message":""}]
                """);
        graph.intentRouter.recognize("今天有什么新闻", "test-session");

        // 业务 chatAgent 的记忆不应包含路由上下文
        var chatHistory = graph.memory.getHistory("chatAgent");
        assertThat(chatHistory).isEmpty();
        // 路由专用 key 才有内容
        var routeHistory = graph.memory.getHistory(IntentRouter.FUNCALL_MEMORY_KEY);
        assertThat(routeHistory).hasSize(2);
        assertThat(routeHistory.get(0).role()).isEqualTo("user");
        assertThat(routeHistory.get(0).content()).isEqualTo("今天有什么新闻");
        assertThat(routeHistory.get(1).role()).isEqualTo("assistant");
        assertThat(routeHistory.get(1).content()).isEqualTo("newsAgent");
    }
}
