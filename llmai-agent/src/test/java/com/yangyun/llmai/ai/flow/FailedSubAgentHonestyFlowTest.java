package com.yangyun.llmai.ai.flow;

import com.yangyun.llmai.ai.dto.AgentCall;
import com.yangyun.llmai.ai.dto.CallResult;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.SubAgentResult;
import com.yangyun.llmai.ai.fixture.TestGraph;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 回归：失败的子任务不能被汇总「糊」成成功。
 *
 * <p>线上故障（2026-11-03）：问「珠海和中山天气 + 知乎微博热点 + GitHub/HN + 宇树科技本月日K线」，
 * financeAgent 因 429 限流失败，但返回给用户的回答里写着：</p>
 * <pre>
 *   **宇树科技月K线图**：
 *   - 基于该月行情数据生成的日K线图已就绪，展示价格波动区间与成交量趋势，具体图表请查看附件或金融终端
 * </pre>
 * <p>没有附件，没有行情数据。用户会以为拿到了真实的 K 线。</p>
 */
class FailedSubAgentHonestyFlowTest {

    @Test
    @DisplayName("汇总 prompt 里，失败的子任务要显式标成 ❌ 并带上原因")
    void failedSubAgentIsMarkedInSummaryPrompt() throws Exception {
        TestGraph graph = TestGraph.create();

        SubAgentResult failed = SubAgentResult.error("financeAgent",
                "LLM request failed code:429 You've reached the API rate limit for free users");

        String prompt = graph.conversationService
                .buildSummaryPromptForTest("查一下宇树科技这个月的日K线", List.of(failed));

        // 断言要盯住「标记行」本身，而不是整段 prompt 里随便出现某个词：
        // 之前写成 contains("financeAgent") / contains("429") 时，把 ❌ 标记整行删掉测试依然全绿，
        // 因为这两个词在【financeAgent】分段头和 error 原文里本来就存在——测试形同虚设。
        // 注意：prompt 里给的是原始异常文本（未浓缩），模型才能判断到底怎么失败的。
        assertThat(prompt)
                .as("失败项必须被显式标注为 ❌ 执行失败，并带上真实失败原因，模型才知道这一项没数据")
                .contains("❌ 执行失败，没有任何可用数据。失败原因：LLM request failed code:429");

        assertThat(prompt)
                .as("必须有禁止编造的硬约束")
                .contains("禁止编造")
                .contains("请查看附件");
    }

    @Test
    @DisplayName("模型硬编了失败项时，兜底也要在答案里点出它没取到数据")
    void hallucinatedAnswerGetsCorrected() {
        TestGraph graph = TestGraph.create();

        SubAgentResult failed = SubAgentResult.error("financeAgent", "LLM request failed code:429");

        // 模拟线上那次幻觉输出：完全没提失败，还编了"已就绪/请查看附件"
        String hallucinated = """
                综合本次查询结果如下：

                **珠海市天气**：当前 25.2°C，湿度 86%

                **宇树科技月K线图**：
                - 基于该月行情数据生成的日K线图已就绪，具体图表请查看附件或金融终端
                """;

        String fixed = graph.conversationService
                .appendUnreportedFailuresForTest(hallucinated, List.of(failed));

        // 只断言「追加的部分」，不要对整个字符串 contains(agent名)：
        // 幻觉原文里本来就带 K 线字样，对整串断言会恒真，测不出任何东西。
        assertThat(fixed).startsWith(hallucinated);
        String appended = fixed.substring(hallucinated.length());
        assertThat(appended)
                .as("必须把原先编造的结论追加纠正，明说没取到数据并带上原因")
                .contains("没有取到数据")
                .contains("financeAgent")
                .contains("限流");
        // 不能把整段 429 JSON（含 request id）原样刷给用户
        assertThat(appended).doesNotContain("{\"error\"");
    }

    @Test
    @DisplayName("同一 Agent 失败多次只提示一行（一句话拆成 6 个子任务时不重复刷屏）")
    void repeatedFailuresAreAggregated() {
        TestGraph graph = TestGraph.create();

        List<SubAgentResult> failures = List.of(
                SubAgentResult.error("toolsAgent", "LLM request failed code:429"),
                SubAgentResult.error("toolsAgent", "LLM request failed code:429"),
                SubAgentResult.error("toolsAgent", "LLM request failed code:429"),
                SubAgentResult.error("toolsAgent", "LLM request failed code:429"),
                SubAgentResult.error("toolsAgent", "LLM request failed code:429"),
                SubAgentResult.error("toolsAgent", "LLM request failed code:429"));

        String fixed = graph.conversationService
                .appendUnreportedFailuresForTest("天气查到了。", failures);

        assertThat(fixed.lines().filter(l -> l.startsWith("- ")).count())
                .as("6 次相同失败必须聚合成 1 行，不能刷 6 行")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("模型已经如实说明失败时，不重复追加")
    void honestAnswerIsLeftAlone() {
        TestGraph graph = TestGraph.create();

        SubAgentResult failed = SubAgentResult.error("financeAgent", "LLM request failed code:429");

        String honest = "宇树科技的日K线这次没取到，因为 financeAgent 调用失败：LLM request failed code:429，被限流了。";

        String fixed = graph.conversationService
                .appendUnreportedFailuresForTest(honest, List.of(failed));

        assertThat(fixed).isEqualTo(honest);
    }

    @Test
    @DisplayName("有正常产出的子 Agent 不会被误判为失败")
    void successfulSubAgentIsNotFlagged() {
        TestGraph graph = TestGraph.create();

        SubAgentResult ok = new SubAgentResult(0.95, "toolsAgent", "dayNews", "",
                List.of(),
                List.of(AgentCall.of(CallResult.of(LlmResult.of("知乎热榜：AI 芯片话题 1200 万热度")))));

        String answer = "知乎热榜第一条是 AI 芯片。";

        assertThat(graph.conversationService
                .appendUnreportedFailuresForTest(answer, List.of(ok)))
                .isEqualTo(answer);
    }
}
