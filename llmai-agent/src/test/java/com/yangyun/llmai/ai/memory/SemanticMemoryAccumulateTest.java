package com.yangyun.llmai.ai.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 语义记忆「累计」行为测试（对应 docs/design/LLM_Memory.md 需求1/需求3/需求4）。
 *
 * <p>要验证的核心事实：语义记忆记录的是<b>整场对话</b>，不是一次一次被替换掉的「最后一次总结」——
 * 每一轮问答都会留下一条逐轮要点，累计总结只增不减。</p>
 */
@DisplayName("语义记忆：整场对话累计")
class SemanticMemoryAccumulateTest {

    private static final String SESSION = "s-accumulate";
    private static final String AGENT = "chatAgent";

    private SemanticMemoryProperties props;
    private SemanticMemoryCodec codec;
    private DefaultAgentMemoryService memory;

    @BeforeEach
    void setUp() {
        props = new SemanticMemoryProperties();
        props.setEnabled(true);
        codec = new SemanticMemoryCodec(new ObjectMapper(), props);
        // 同步执行：断言紧接着写操作读回，异步执行器会让上一轮要点还没落地就进下一轮
        memory = new DefaultAgentMemoryService(new InMemoryMemoryStore(),
                new com.yangyun.llmai.ai.config.AgentConfigProperties(), props, Runnable::run);
    }

    /** 模拟「第 round 轮大模型回带语义记忆」 */
    private SemanticMemory modelRound(int round, String userIntent, String assistantSummary,
                                      String cumulativeSummary, List<String> facts, String status) {
        String json = """
                {"task":"查询天气","status":"%s","userIntent":"%s","assistantSummary":"%s",
                 "summary":"%s","facts":%s,"nextActions":[],"error":null}
                """.formatted(status, userIntent, assistantSummary, cumulativeSummary, toJson(facts));
        SemanticMemory parsed = codec.parseJson(SESSION, AGENT, round, json);
        assertThat(parsed).isNotNull();
        memory.saveSemantic(parsed);
        return parsed;
    }

    private static String toJson(List<String> list) {
        try {
            return new ObjectMapper().writeValueAsString(list);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Optional<SemanticMemory> current() {
        return memory.findSemantic(SESSION, AGENT);
    }

    @Test
    @DisplayName("首轮提问：只建「开始」记忆，还没有任何逐轮要点")
    void firstQuestionHasNoHistoryYet() {
        SemanticMemory memory1 = memory.beginRound(SESSION, AGENT, "北京天气怎么样");

        assertThat(memory1.getRound()).isEqualTo(1);
        assertThat(memory1.hasHistory()).isFalse();
        // 首轮没有历史，就不往大模型消息里插 assistant 总结
        assertThat(codec.renderHistoryMessage(memory1, SESSION)).isNull();
    }

    @Test
    @DisplayName("每一轮都追加一条逐轮要点，历史不会被本轮覆盖")
    void eachRoundAppendsTurn() {
        memory.beginRound(SESSION, AGENT, "北京天气怎么样");
        modelRound(1, "想知道北京天气", "已答复北京晴25度",
                "用户问北京天气，助手答晴25度。", List.of("城市=北京"), "已完成");

        memory.beginRound(SESSION, AGENT, "上海呢");
        modelRound(2, "想知道上海天气", "已答复上海多云18度",
                "用户问北京天气，助手答晴25度；随后问上海，助手答多云18度。",
                List.of("城市=上海"), "已完成");

        SemanticMemory semantic = current().orElseThrow();
        assertThat(semantic.getRound()).isEqualTo(2);
        assertThat(semantic.getTurns()).hasSize(2);
        assertThat(semantic.getTurns().getFirst().user()).isEqualTo("想知道北京天气");
        assertThat(semantic.getTurns().getFirst().assistant()).isEqualTo("已答复北京晴25度");
        assertThat(semantic.getTurns().getLast().user()).isEqualTo("想知道上海天气");
        // 关键事实跨轮累计
        assertThat(semantic.getFacts()).containsExactly("城市=北京", "城市=上海");
    }

    @Test
    @DisplayName("整场对话会被渲染成一条 assistant 消息（含每一轮的用户与助手语义）")
    void historyMessageCoversAllRounds() {
        memory.beginRound(SESSION, AGENT, "北京天气怎么样");
        modelRound(1, "想知道北京天气", "已答复北京晴25度", "第一轮总结。", List.of("城市=北京"), "已完成");
        memory.beginRound(SESSION, AGENT, "穿什么衣服");
        modelRound(2, "想要穿衣建议", "建议穿薄外套",
                "用户先问北京天气（晴25度），再问穿衣，助手建议穿薄外套。", List.of(), "已完成");

        SemanticMemory beforeThird = current().orElseThrow();
        assertThat(beforeThird.getTurns()).hasSize(2);

        memory.beginRound(SESSION, AGENT, "再来个湿度");
        String history = codec.renderHistoryMessage(current().orElseThrow(), SESSION);

        assertThat(history)
                .contains("本会话历史对话")
                .contains("共 2 轮问答")
                .contains("想知道北京天气").contains("已答复北京晴25度")
                .contains("想要穿衣建议").contains("建议穿薄外套")
                .contains("助手建议穿薄外套");
        // 逐轮要点必须真的被写进消息，大模型才看得到「用户问过什么、助手答过什么」
        assertThat(history).contains("1. 用户：").contains("2. 用户：");
    }

    @Test
    @DisplayName("累计总结：模型没写时后端按逐轮要点拼，两轮内容都在")
    void summaryBuiltFromTurnsWhenModelSkipsIt() {
        memory.beginRound(SESSION, AGENT, "第一问");
        modelRound(1, "想知道A", "已答A", "用户问A，助手答A。", List.of(), "已完成");
        memory.beginRound(SESSION, AGENT, "第二问");
        // 模型本轮没写累计总结（summary 为空）：后端按逐轮要点拼出整场总结
        modelRound(2, "想知道B", "已答B", "", List.of(), "已完成");

        String summary = current().orElseThrow().getSummary();
        assertThat(summary).contains("第1轮").contains("想知道A").contains("已答A");
        assertThat(summary).contains("第2轮").contains("想知道B").contains("已答B");
    }

    @Test
    @DisplayName("同一轮被重复写入时只覆盖该轮要点（异步补写不会把历史翻倍）")
    void sameRoundUpsertDoesNotDuplicate() {
        memory.beginRound(SESSION, AGENT, "第一问");
        modelRound(1, "用户原文很长的一段提问内容", "助手原文回复内容", "第一轮。", List.of("城市=北京"), "已完成");
        // 异步补写：同一轮，内容被提炼过
        modelRound(1, "想知道北京天气", "已答复晴25度", "用户问北京天气，助手答晴25度。",
                List.of("城市=北京"), "已完成");
        memory.beginRound(SESSION, AGENT, "第二问");
        modelRound(2, "想知道上海天气", "已答复多云18度", "累计两轮。", List.of("城市=上海"), "已完成");

        SemanticMemory semantic = current().orElseThrow();
        assertThat(semantic.getTurns()).hasSize(2);
        assertThat(semantic.getTurns().getFirst().user()).isEqualTo("想知道北京天气");
        assertThat(semantic.getRound()).isEqualTo(2);
        // 轮号没有被重复写库带偏：第一次提问=第1轮，第二次提问=第2轮
        assertThat(memory.currentRound(SESSION, AGENT)).isEqualTo(2);
    }

    @Test
    @DisplayName("逐轮要点超出上限时丢最旧，累计总结不受影响")
    void trimsOldestTurns() {
        props.setMaxTurns(3);
        memory.beginRound(SESSION, AGENT, "开场");
        for (int round = 1; round <= 5; round++) {
            if (round > 1) {
                memory.beginRound(SESSION, AGENT, "第" + round + "问");
            }
            modelRound(round, "问题" + round, "回答" + round,
                    "这是覆盖全部五轮的累计总结。", List.of(), "已完成");
        }

        SemanticMemory semantic = current().orElseThrow();
        assertThat(semantic.getTurns()).hasSize(3);
        assertThat(semantic.getTurns().getFirst().user()).isEqualTo("问题3");
        assertThat(semantic.getTurns().getLast().user()).isEqualTo("问题5");
        assertThat(semantic.getSummary()).contains("覆盖全部五轮");
    }

    @Test
    @DisplayName("模型没总结也没关系：兜底要点按原文落成一条，下一轮仍然看得见")
    void fallbackMemoryRecordsRawRound() {
        memory.beginRound(SESSION, AGENT, "第一问");
        modelRound(1, "想知道北京天气", "已答复晴25度", "第一轮。", List.of(), "已完成");

        memory.beginRound(SESSION, AGENT, "上海天气");
        // 模型这一轮没回带语义记忆 → 系统按原文兜底
        memory.saveSemantic(codec.fallbackMemory(SESSION, AGENT, 2,
                "上海天气怎么样啊", "上海今天小雨，气温20度。"));

        SemanticMemory semantic = current().orElseThrow();
        assertThat(semantic.getTurns()).hasSize(2);
        assertThat(semantic.getTurns().getLast().user()).contains("上海天气怎么样");
        assertThat(semantic.getTurns().getLast().assistant()).contains("小雨");
        assertThat(codec.renderHistoryMessage(semantic, SESSION))
                .contains("上海天气怎么样啊")
                .contains("想知道北京天气");
    }

    @Test
    @DisplayName("状态推进（等前端工具）不会新增逐轮要点")
    void statusUpdateDoesNotAddTurn() {
        memory.beginRound(SESSION, AGENT, "第一问");
        modelRound(1, "想知道北京天气", "已答复晴25度", "第一轮。", List.of(), "已完成");
        memory.beginRound(SESSION, AGENT, "第二问");
        memory.updateSemanticStatus(SESSION, AGENT, TaskStatus.PROCESSING, "等待前端执行工具: showCard");

        SemanticMemory semantic = current().orElseThrow();
        assertThat(semantic.getTurns()).hasSize(1);
        assertThat(semantic.getStatus()).isEqualTo(TaskStatus.PROCESSING);
        assertThat(semantic.getNextActions()).anyMatch(action -> action.contains("showCard"));
    }
}
