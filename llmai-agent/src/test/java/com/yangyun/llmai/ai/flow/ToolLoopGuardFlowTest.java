package com.yangyun.llmai.ai.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.tool.GeoCandidates;

/**
 * 工具调用循环的「重复调用拦截」流程测试。
 *
 * <p>对应事故：2026-09-15 用户问「查一下珠海今天天气」，大模型拿到工具的歧义返回后，
 * 用完全相同的 {@code queryWeather(city=zhuhai)} 连发 6 次（其中一轮还并发发 2 条），
 * 8 轮上限差点被耗尽，最后才回头问用户。这里验证：</p>
 * <ul>
 *   <li>第 2 次同参数调用不再执行工具，只回喂拦截提示；</li>
 *   <li>换了参数（seq/admin1）照常执行，不会误伤正常的二次查询；</li>
 *   <li>同一轮里并发的两条相同调用只执行一次；</li>
 *   <li>{@code llm.tool.block-duplicate-calls=false} 可以退回旧行为；</li>
 *   <li>{@code llm.tool.max-rounds} 仍然兜得住纯不同参数的死循环。</li>
 * </ul>
 */
class ToolLoopGuardFlowTest {

    private TestGraph graph;
    private final AtomicInteger toolInvocations = new AtomicInteger();

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();

        // 模拟地理编码歧义：工具返回「需要用户选择」的候选清单
        graph.toolFactory.registerDynamic("queryWeather", "按城市拼音查天气",
                """
                        {"type":"object","properties":{"city":{"type":"string"},
                        "seq":{"type":"integer"},"admin1":{"type":"string"}},"required":["city"]}
                        """,
                List.of("chatAgent"), false,
                argsJson -> {
                    toolInvocations.incrementAndGet();
                    return GeoCandidates.NEED_CHOICE_FLAG + " city=zhuhai 匹配到 2 个地方：\n1. 珠海市（广东）\n2. 珠海（山东）";
                });

        graph.registry.register(Agent.builder("chatAgent")
                .description("通用对话助手")
                .systemPrompt("你是通用对话助手")
                .tool("queryWeather")
                .build());
    }

    private static String intentCall(String argsJson, String callId) {
        return """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,
                  "tool_calls":[{"id":"%s","type":"function","function":{"name":"queryWeather",
                   "arguments":%s}}]}}],"usage":{}}
                """.formatted(callId, quote(argsJson));
    }

    /** 把工具参数塞进 JSON 字符串里（转义引号），避免测试脚本手写 \\\" 看花眼 */
    private static String quote(String rawJson) {
        return "\"" + rawJson.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static final String INTENT =
            "[{\"intent\":\"weather_query\",\"confidence\":0.95,\"targetAgent\":\"chatAgent\",\"toolHint\":\"none\"}]";

    private static final String FINAL_ANSWER =
            """
            {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
              "content":"查到两个珠海：1.广东省珠海市 2.山东省青岛市珠海，请回复编号。"}}],"usage":{}}
            """;

    @Test
    @DisplayName("同参数重复调用只执行一次工具，第二次回喂拦截提示")
    void duplicateCallIsBlocked() {
        graph.http.script(INTENT,
                intentCall("{\"city\":\"zhuhai\"}", "c1"),
                intentCall("{\"city\":\"zhuhai\"}", "c2"),
                FINAL_ANSWER);

        var answer = graph.conversationService.ask("查一下珠海今天天气");

        assertThat(toolInvocations.get()).isEqualTo(1);
        assertThat(answer.answer()).startsWith("查到两个珠海");
        // 1 次意图 + 2 轮工具 + 1 轮终答 = 4 次大模型请求（事故现场是 6 轮才收敛）
        assertThat(graph.http.capturedRequests).hasSize(4);

        String thirdRoundMessages = graph.http.capturedRequests.get(3).get("messages").toString();
        assertThat(thirdRoundMessages)
                .contains("你已经用完全相同的参数调用过 queryWeather")
                .contains("需要用户选择");
    }

    @Test
    @DisplayName("参数字段顺序不同（内容相同）也算重复调用")
    void duplicateIgnoresArgumentKeyOrder() {
        graph.http.script(INTENT,
                intentCall("{\"seq\":1,\"city\":\"zhuhai\"}", "c1"),
                intentCall("{\"city\":\"zhuhai\",\"seq\":1}", "c2"),
                FINAL_ANSWER);

        graph.conversationService.ask("查一下珠海今天天气");

        assertThat(toolInvocations.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("同一轮并发两条相同调用只执行一次")
    void duplicateWithinSameRoundIsCollapsed() {
        String twoIdenticalCalls = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
                  "tool_calls":[
                    {"id":"a","type":"function","function":{"name":"queryWeather","arguments":"{\\"city\\":\\"zhuhai\\"}"}},
                    {"id":"b","type":"function","function":{"name":"queryWeather","arguments":"{\\"city\\":\\"zhuhai\\"}"}}
                  ]}}],"usage":{}}
                """;
        graph.http.script(INTENT, twoIdenticalCalls, FINAL_ANSWER);

        graph.conversationService.ask("查一下珠海今天天气");

        assertThat(toolInvocations.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("用户选完后换参数（seq）再查，不会被误拦")
    void differentArgumentsStillExecute() {
        graph.http.script(INTENT,
                intentCall("{\"city\":\"zhuhai\"}", "c1"),
                intentCall("{\"city\":\"zhuhai\",\"seq\":1}", "c2"),
                FINAL_ANSWER);

        graph.conversationService.ask("查一下珠海今天天气");

        assertThat(toolInvocations.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("关掉开关后退回旧行为：重复调用照样执行工具")
    void guardCanBeDisabled() {
        graph.props.getTool().setBlockDuplicateCalls(false);
        graph.http.script(INTENT,
                intentCall("{\"city\":\"zhuhai\"}", "c1"),
                intentCall("{\"city\":\"zhuhai\"}", "c2"),
                FINAL_ANSWER);

        graph.conversationService.ask("查一下珠海今天天气");

        assertThat(toolInvocations.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("每轮参数都不同的死循环仍被 max-rounds 兜住")
    void maxRoundsStillCapsTheLoop() {
        graph.props.getTool().setMaxRounds(2);
        graph.http.script(INTENT,
                intentCall("{\"city\":\"zhuhai\"}", "c1"),
                intentCall("{\"city\":\"zhuhai\",\"seq\":2}", "c2"),
                intentCall("{\"city\":\"zhuhai\",\"seq\":3}", "c3"));

        var answer = graph.conversationService.ask("查一下珠海今天天气");

        assertThat(answer.answer()).startsWith("处理失败");
        assertThat(graph.http.capturedRequests).hasSize(3);   // 1 意图 + 2 轮工具
        assertThat(toolInvocations.get()).isEqualTo(2);
    }
}
