package com.yangyun.llmai.ai.flow;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 规划粒度约束测试（agent-change-01.md 问题 3.1）。
 *
 * <p>用户原话：</p>
 * <pre>
 * 查一下珠海市和中山的天气，已经知乎和微博的热点新闻以及 github和hack，获取一个宇树科技的这个月的日k线图
 * </pre>
 * <p>合理拆分只有 2 条 plan（toolsAgent 一条覆盖天气+资讯，financeAgent 一条查K线），
 * 但早期实现会把「知乎/微博/github/hack」各拆一条，产生 4 次同质 toolsAgent 请求，
 * 每次都是一次完整 LLM 对话，白白把额度与延迟乘上 4。</p>
 *
 * <p>这些用例锁定的是「prompt 必须明确下达合并规则」，不依赖真实模型是否能听懂——</p>
 */
class PlanGranularityPromptTest {

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        graph.registry.register(Agent.builder("chatAgent")
                .description("总调度助手").build());
        graph.registry.register(Agent.builder("toolsAgent")
                .description("工具调用助手，查天气/新闻/热点").build());
        graph.registry.register(Agent.builder("financeAgent")
                .description("金融数据分析师，查股票/指数/基金").build());
    }

    private String prompt() {
        return graph.conversationService.buildChatAgentPlanPromptForTest(
                "查一下珠海市和中山的天气，已经知乎和微博的热点新闻以及 github和hack，"
                        + "获取一个宇树科技的这个月的日k线图");
    }

    @Test
    @DisplayName("规划 prompt 包含用户原始问题，不得丢失")
    void promptCarriesUserQuery() {
        assertThat(prompt()).contains("珠海市和中山的天气").contains("宇树科技");
    }

    @Test
    @DisplayName("规划 prompt 明确禁止把同一个 Agent 拆成多条 plan")
    void promptForbidsSplittingSameAgent() {
        String p = prompt();
        assertThat(p).contains("禁止把同一个 Agent 的请求拆成多条");
        assertThat(p).contains("多一条 plan = 多一个并行请求");
    }

    @Test
    @DisplayName("规划 prompt 告诉模型：拆分目标是按 Agent 分块，而非按对象逐条")
    void promptExplainsGranularityGoal() {
        String p = prompt();
        // 这两句只出现在「拆分粒度约束」章节，是全文件的唯一铺点，
        // 删掉它们就等于没告诉模型该怎么把握粒度（其他处的关键词仍在，但不足以传递语义）
        assertThat(p).contains("拆分的目标是「一个 Agent 处理一块」，不是「一句话对应一个目标对象」");
        assertThat(p).contains("同一个 Agent 能承担的内容必须合并成一条 plan");
        // 章节标题也是专属铺点：删标题说明这堆规则被从规划上下文里摘掉了
        assertThat(p).contains("必须合并的典型情形");
    }

    @Test
    @DisplayName("规划 prompt 配上“一条 plan = 一次请求”的代价说明，模型才有理由合并")
    void promptExplainsCostOfExtraPlan() {
        String p = prompt();
        assertThat(p).contains("多一条 plan = 多一个并行请求 = 多一份额度与延迟");
        assertThat(p).contains("plan 的条数应等于真正需要协作的子 Agent 个数");
    }

    @Test
    @DisplayName("规划 prompt 给出正确的合并示例（新闻四站点 / 两城市天气）")
    void promptShowsMergedExample() {
        String p = prompt();
        // 正例：四个新闻源写在 1 条 intent 里、两城市天气写在 1 条 intent 里
        assertThat(p).contains("查询知乎、微博、GitHub 和 Hacker News 的热点新闻");
        assertThat(p).contains("查询珠海市和中山的天气");
    }

    @Test
    @DisplayName("规划 prompt 给出拆分过细的反例，避免模型效仿")
    void promptShowsOverSplitCounterExample() {
        String p = prompt();
        assertThat(p).contains("拆分粒度反例");
        // 反例必须点明「同一个 Agent 被拆成 4 条」这个错在哪，
        // 否则模型只会看到四条像模像样的 intent，反而照着学
        assertThat(p).contains("同一个 Agent 被拆成 4 条");
        assertThat(p).contains("必须合并成 1 条");
    }
}
