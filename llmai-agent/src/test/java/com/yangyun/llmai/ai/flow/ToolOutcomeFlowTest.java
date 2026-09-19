package com.yangyun.llmai.ai.flow;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 「工具失败语义 → 循环行为」的流程测试（对齐 pi agent 的 ToolOutcome: content / isError / terminate）。
 *
 * <p>要守住的三条行为：</p>
 * <ol>
 *   <li>一轮工具**全部**是不可重试的失败时，不再问第 N+1 轮去让模型"再想个办法"，
 *       而是掐掉工具循环、强制收尾成一段给用户看的回答（2026-09-16 那次绕了 9 轮、烧 38363 token）；</li>
 *   <li>一批里只要有一个工具拿到了数据，就继续正常推理（不能因为另一个失败就掐）；</li>
 *   <li>大模型请求失败时按 llm.fallback-models 切备用模型重试一次，而不是把异常甩给用户。</li>
 * </ol>
 */
class ToolOutcomeFlowTest {

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        graph.registry.register(Agent.builder("chatAgent")
                .description("通用对话助手").systemPrompt("你是助手").build());
        graph.registry.register(Agent.builder("newsAgent")
                .description("查询新闻").systemPrompt("你是新闻助手").build());
    }

    /**
     * tool_calls 形式的模型响应，可一次给多组 (id, 工具名)。
     *
     * <p>本文件的工具都是无参工具，arguments 固定 "{}"，免得在测试里再套一层转义。</p>
     */
    private static String calls(String... idsAndNames) {
        StringBuilder tools = new StringBuilder();
        for (int i = 0; i < idsAndNames.length; i += 2) {
            if (i > 0) {
                tools.append(",");
            }
            tools.append("{\"id\":\"").append(idsAndNames[i]).append("\",\"type\":\"function\",\"function\":")
                    .append("{\"name\":\"").append(idsAndNames[i + 1]).append("\",\"arguments\":\"{}\"}}");
        }
        return "{\"choices\":[{\"index\":0,\"finish_reason\":\"tool_calls\",\"message\":{\"role\":\"assistant\","
                + "\"content\":null,\"tool_calls\":[" + tools + "]}}],\"usage\":{\"total_tokens\":10}}";
    }

    private static String text(String content) {
        return "{\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + content.replace("\"", "\\\"") + "\"}}],\"usage\":{\"total_tokens\":7}}";
    }

    @Test
    @DisplayName("本轮工具全部不可重试 → 掐掉循环，收尾请求不带 tools，用户拿到可读回答")
    void allTerminalToolsForceWrapUp() {
        graph.toolFactory.registerDynamic("deadTool", "总是明确失败",
                "{\"type\":\"object\",\"properties\":{},\"required\":[]}",
                List.of(), false, args -> ToolOutcome.terminal("【参数不合法】缺 url，请让用户补充"));

        graph.http.script(
                "[{\"intent\":\"chat\",\"confidence\":0.99,\"targetAgent\":\"chatAgent\"}]",
                calls("c1", "deadTool"),
                text("需要您补充一个网址我才能继续。"));

        var answer = graph.conversationService.ask("帮我看看这个链接", "s-terminal", List.of());

        assertThat(answer.answer()).isEqualTo("需要您补充一个网址我才能继续。");
        assertThat(graph.http.capturedRequests).as("意图 + 1 轮工具 + 1 次收尾").hasSize(3);
        var wrapUp = graph.http.capturedRequests.get(2);
        assertThat(wrapUp.has("tools")).as("收尾请求不能再带工具").isFalse();
        assertThat(wrapUp.get("messages").toString())
                .contains("再试也不会有新信息")
                .contains("【参数不合法】缺 url");
    }

    @Test
    @DisplayName("一批里有一个工具成功时，不能因为另一个失败就掐循环")
    void mixedBatchKeepsLooping() {
        graph.toolFactory.registerDynamic("okTool", "正常",
                "{\"type\":\"object\",\"properties\":{},\"required\":[]}",
                List.of(), false, args -> "查询结果：北京 晴 25 度");
        graph.toolFactory.registerDynamic("badTool", "失败",
                "{\"type\":\"object\",\"properties\":{},\"required\":[]}",
                List.of(), false, args -> ToolOutcome.terminal("【已拦截】禁止访问内网"));

        graph.http.script(
                "[{\"intent\":\"chat\",\"confidence\":0.99,\"targetAgent\":\"chatAgent\"}]",
                calls("c1", "okTool", "c2", "badTool"),
                text("北京今天晴，25 度。"));

        var answer = graph.conversationService.ask("北京天气", "s-mixed", List.of());

        assertThat(answer.answer()).contains("北京今天晴");
        assertThat(graph.http.capturedRequests).as("正常走完：意图 + 工具轮 + 终答轮").hasSize(3);
        assertThat(graph.http.capturedRequests.get(2).has("tools"))
                .as("没被掐掉，工具还在").isTrue();
    }

    @Test
    @DisplayName("模型请求超时 → 按 llm.fallback-models 切备用模型重试，用户不受影响")
    void fallsBackToBackupModelOnTimeout() {
        graph.props.setFallbackModels(List.of("primary-model", "backup-model"));
        var instance = new com.yangyun.llmai.ai.config.AgentConfigProperties.AgentInstance();
        instance.setModel("primary-model");
        graph.props.getAgents().put("chatAgent", instance);

        graph.http.script(
                "[{\"intent\":\"chat\",\"confidence\":0.99,\"targetAgent\":\"chatAgent\"}]",
                "__THROW_TIMEOUT__",
                text("备用模型答的内容"));

        var answer = graph.conversationService.ask("你好", "s-fallback", List.of());

        assertThat(answer.answer()).isEqualTo("备用模型答的内容");
        assertThat(graph.http.capturedRequests.get(2).get("model").asText())
                .as("第二次请求换成了备用模型").isEqualTo("backup-model");
    }

    @Test
    @DisplayName("多条 route 默认只执行置信度最高的一条（其余仅作参考）")
    void onlyTopRouteIsExecuted() {
        graph.props.getRouter().setExecuteMultiRoutes(false);
        graph.http.script(
                "[{\"intent\":\"news\",\"confidence\":0.95,\"targetAgent\":\"newsAgent\"},"
                        + "{\"intent\":\"chat\",\"confidence\":0.6,\"targetAgent\":\"chatAgent\"}]",
                text("只有一条新闻回答"));

        var answer = graph.conversationService.ask("今天有什么新闻", "s-multi", List.of());

        assertThat(answer.answer()).isEqualTo("只有一条新闻回答");
        assertThat(graph.http.capturedRequests).as("不该再执行第二条").hasSize(2);
        assertThat(answer.calls()).extracting("targetAgent").containsExactly("__intent_router__", "newsAgent");
    }

    @Test
    @DisplayName("配了 execute-multi-routes=true 时仍按老行为逐条执行")
    void multiRoutesCanBeEnabled() {
        graph.props.getRouter().setExecuteMultiRoutes(true);
        graph.http.script(
                "[{\"intent\":\"news\",\"confidence\":0.95,\"targetAgent\":\"newsAgent\"},"
                        + "{\"intent\":\"chat\",\"confidence\":0.6,\"targetAgent\":\"chatAgent\"}]",
                text("新闻回答"),
                text("闲聊回答"));

        var answer = graph.conversationService.ask("今天有什么新闻", "s-multi-on", List.of());

        assertThat(answer.answer()).contains("新闻回答").contains("闲聊回答");
    }

    @Test
    @DisplayName("老工具返回的文案前缀也能被识别成本轮结束 / 不可重试（llm.tool.*-result-prefixes）")
    void legacyStringResultsGetFlagsFromPrefix() {
        // 手工装配的工厂要显式传 Tool 配置，才会按 llm.tool.*-result-prefixes 认前缀
        com.yangyun.llmai.ai.config.AgentConfigProperties cfg = new com.yangyun.llmai.ai.config.AgentConfigProperties();
        com.yangyun.llmai.ai.tool.ToolFactory factory = new com.yangyun.llmai.ai.tool.ToolFactory(
                new com.fasterxml.jackson.databind.ObjectMapper(),
                com.yangyun.llmai.ai.config.ToolCacheProperties.disabled(), cfg.getTool());

        factory.registerDynamic("askUser", "要用户选",
                "{\"type\":\"object\",\"properties\":{},\"required\":[]}",
                List.of(), false, args -> "【需要用户选择】seq=1 珠海 / seq=2 朱海");
        factory.registerDynamic("blocked", "被拦",
                "{\"type\":\"object\",\"properties\":{},\"required\":[]}",
                List.of(), false, args -> "【已拦截】禁止访问内网地址");

        ToolOutcome stop = factory.invokeOutcome("askUser", "{}");
        assertThat(stop.error()).as("让用户选不是失败").isFalse();
        assertThat(stop.terminate()).as("但本轮必须结束").isTrue();

        ToolOutcome blocked = factory.invokeOutcome("blocked", "{}");
        assertThat(blocked.error()).isTrue();
        assertThat(blocked.terminate()).isTrue();
    }
}
