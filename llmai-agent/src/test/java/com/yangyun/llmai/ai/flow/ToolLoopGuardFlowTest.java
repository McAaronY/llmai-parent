package com.yangyun.llmai.ai.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.tool.builtin.GeoCandidates;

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
    @DisplayName("每轮参数都不同的死循环：超轮次后走统一降级出口，不再报「处理失败」")
    void exhaustedRoundsDegradeToReadableAnswer() {
        graph.props.getTool().setMaxRounds(2);
        graph.http.script(INTENT,
                intentCall("{\"city\":\"zhuhai\"}", "c1"),
                intentCall("{\"city\":\"zhuhai\",\"seq\":2}", "c2"),
                intentCall("{\"city\":\"zhuhai\",\"seq\":3}", "c3"));

        var answer = graph.conversationService.ask("查一下珠海今天天气");

        // 唯一不可收敛出口：固定文案 + 已有工具结果，用户能看懂下一步该干什么
        assertThat(answer.answer())
                .startsWith("这次没能查出确定结果（工具调用达到最大轮次(2)仍未得到最终回答）")
                .contains("最后一次工具查到的信息")
                .contains("珠海市（广东）");
        assertThat(graph.http.capturedRequests).hasSize(3);   // 1 意图 + 2 轮工具
        assertThat(toolInvocations.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("换了参数也有限额：同一个工具一次提问内最多调 max-calls-per-tool 次")
    void perToolBudgetStopsArgumentFiddling() {
        graph.props.getTool().setMaxCallsPerTool(2);
        graph.http.script(INTENT,
                intentCall("{\"city\":\"zhuhai\"}", "c1"),
                intentCall("{\"city\":\"zhuhai\",\"admin1\":\"广东\"}", "c2"),
                intentCall("{\"city\":\"zhuhai\",\"admin1\":\"广东\",\"seq\":1}", "c3"),
                FINAL_ANSWER);

        graph.conversationService.ask("查一下珠海今天天气");

        assertThat(toolInvocations.get()).isEqualTo(2);       // 第三次只换参数，不再执行
        // 1 次意图 + 3 轮工具 + 1 轮终答；第 3 轮的调用被限额挡住，提示回喂进了终答请求
        assertThat(graph.http.capturedRequests).hasSize(5);
        String finalMessages = graph.http.capturedRequests.get(4).get("messages").toString();
        assertThat(finalMessages).contains("本次不再执行");
    }

    @Test
    @DisplayName("端到端歧义闭环：第 1 次提问列编号，用户回编号后一次拿到天气")
    void ambiguityResolvesInOneExtraRound() {
        // 用真实 GeoCandidates 规则替掉 setUp 里的固定桩：没带 seq 就列编号，带了就出天气
        graph.toolFactory.remove("queryWeather");
        graph.toolFactory.registerDynamic("queryWeather", "按城市查天气",
                """
                        {"type":"object","properties":{"city":{"type":"string"},"cityCn":{"type":"string"},
                        "seq":{"type":"integer"}},"required":["city"]}
                        """,
                List.of("chatAgent"), false,
                argsJson -> {
                    toolInvocations.incrementAndGet();
                    if (argsJson.contains("seq")) {
                        return GeoCandidates.LOCATED_FLAG + "信宜（广东 茂名市｜居民点｜人口98259）\n"
                                + "{\"current\":{\"temperature_2m\":29}}";
                    }
                    return GeoCandidates.askUserText("xinyi",
                            List.of(new GeoCandidates.Numbered(1, candidate("信宜", "广东", "茂名市", 98259)),
                                    new GeoCandidates.Numbered(2, candidate("信宜", "江苏", "南京市", 90000))),
                            null);
                });

        // 第 1 次提问：工具列出编号，模型本轮就该把候选转述给用户
        graph.http.script(
                INTENT,
                intentCall("{\"city\":\"xinyi\",\"cityCn\":\"信宜\"}", "c1"),
                """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"找到两个信宜：1（广东茂名，seq=1）、2（江苏南京，seq=2），请回复编号。"}}],"usage":{}}
                """);
        var first = graph.conversationService.ask("信宜今天天气怎么样");

        assertThat(first.answer()).contains("请回复编号");
        assertThat(toolInvocations.get()).isEqualTo(1);
        assertThat(graph.http.capturedRequests).hasSize(3);      // 意图 + 1 轮工具 + 1 轮终答

        // 第 2 次提问：用户只回了一个编号，模型带 seq 再查，一次出天气
        int requestsBefore = graph.http.capturedRequests.size();
        graph.http.script(
                "[{\"intent\":\"agent_route\",\"confidence\":0.9,\"targetAgent\":\"chatAgent\"}]",
                intentCall("{\"city\":\"xinyi\",\"cityCn\":\"信宜\",\"seq\":1}", "c2"),
                """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"广东茂名信宜今天 29℃。"}}],"usage":{}}
                """);
        var second = graph.conversationService.ask("1");

        assertThat(second.answer()).isEqualTo("广东茂名信宜今天 29℃。");
        assertThat(toolInvocations.get()).isEqualTo(2);
        // 两次提问合计只有 2 次工具调用、6 次大模型请求（事故现场是 6 次工具 + 5 轮还没结果）
        assertThat(graph.http.capturedRequests).hasSize(requestsBefore + 3);
    }

    private static GeoCandidates.Candidate candidate(String name, String admin1, String admin2, long population) {
        return new GeoCandidates.Candidate(name, admin1, admin2, "PPL", population, "22.37", "110.94", 1L,
                GeoCandidates.TIER_EXACT);
    }

    @Test
    @DisplayName("同一条回答既有正文又有工具调用：按工具优先，正文不被静默丢弃")
    void toolCallsTakePriorityOverContent() {
        String both = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":"我先查一下珠海的天气。",
                  "tool_calls":[{"id":"c1","type":"function","function":{"name":"queryWeather",
                   "arguments":"{\\"city\\":\\"zhuhai\\",\\"cityCn\\":\\"珠海\\"}"}}]}}],"usage":{}}
                """;
        graph.http.script(INTENT, both, FINAL_ANSWER);

        var answer = graph.conversationService.ask("查一下珠海今天天气");

        assertThat(toolInvocations.get()).isEqualTo(1);           // 工具确实执行了，没被正文带过去
        assertThat(answer.answer()).startsWith("查到两个珠海");
        String secondMessages = graph.http.capturedRequests.get(2).get("messages").toString();
        assertThat(secondMessages)
                .contains("我先查一下珠海的天气。")                 // 模型那句正文留在上下文里
                .contains("c1");                                   // 工具结果按 tool_call_id 回传
    }

    @Test
    @DisplayName("模型把正文留在思考里（content 为空）时催一次，仍不回正文才降级")
    void blankAnswerIsNudgedOnceThenDegraded() {
        String blank = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":""}}],"usage":{}}
                """;
        graph.http.script(INTENT, blank, blank);

        var answer = graph.conversationService.ask("查一下珠海今天天气");

        assertThat(answer.answer()).startsWith("这次没能查出确定结果（模型连续 2 次没有返回正文）");
        // 第 2 次请求里带上了「请把正文写出来」的催办
        assertThat(graph.http.capturedRequests.get(2).get("messages").toString())
                .contains("请直接把要给用户看的中文正文写出来");
        assertThat(graph.http.capturedRequests).hasSize(3);
    }
}
