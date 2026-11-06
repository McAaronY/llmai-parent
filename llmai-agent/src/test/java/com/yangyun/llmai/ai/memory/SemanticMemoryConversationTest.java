package com.yangyun.llmai.ai.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.fixture.TestGraph;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 端到端验证「大模型每轮只收到三条消息」+「语义记忆累计整场对话」（docs/design/LLM_Memory.md 需求2/3/4）。
 *
 * <p>用 StubLlmHttpClient 捕获真实发出的请求体，断言的就是大模型实际收到的消息结构：</p>
 * <ul>
 *   <li>第 1 问：system + user（还没有历史，不插 assistant）</li>
 *   <li>第 2 问起：system + assistant（前面所有轮次的语义总结）+ user（本轮提问），一共 3 条</li>
 *   <li>assistant 那条里必须能看到<b>之前每一轮</b>用户问过什么、助手答过什么，
 *       不再把原始对话流水当独立消息提交</li>
 * </ul>
 */
@DisplayName("语义记忆：每轮只提交 system/assistant/user，assistant 含整场对话")
class SemanticMemoryConversationTest {

    private static final String SESSION = "s-conv";
    private static final String AGENT = "chatAgent";

    private TestGraph graph;
    private Agent agent;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        graph.withSemanticMemory();
        // 脚本按「一次提问一次请求」写死，异步补写单独用一条用例验证
        graph.semanticProps.setAsyncEnabled(false);
        agent = Agent.builder(AGENT)
                .description("通用对话助手")
                .systemPrompt("你是智能助手，简洁回答问题")
                .memoryEnabled(true)
                .build();
        graph.registry.register(agent);
    }

    // ==================== 用例 ====================

    @Test
    @DisplayName("连续三问：每次请求只有 system/assistant/user，assistant 里带着前两轮全部语义")
    void threeRoundsKeepWholeConversation() throws Exception {
        ask("北京明天天气怎么样？", "北京明天晴，25度。",
                "想知道北京明天的天气", "已给出北京明天晴 25 度",
                "用户问北京明天天气，助手答晴 25 度。",
                List.of("城市=北京", "天气=晴"));

        List<JsonNode> first = sentMessages(0);
        assertThat(first).hasSize(2);
        assertThat(roles(first)).containsExactly("system", "user");
        assertThat(first.get(1).get("content").asText()).isEqualTo("北京明天天气怎么样？");
        // 协议指令并进同一条 system，不再单独占一条消息
        assertThat(first.get(0).get("content").asText())
                .contains("你是智能助手")
                .contains("语义记忆协议");

        ask("那我穿什么合适？", "建议穿薄外套。",
                "想要穿衣建议", "建议穿薄外套",
                "用户问北京明天天气，助手答晴 25 度；接着问穿衣，助手建议薄外套。",
                List.of("城市=北京", "天气=晴", "穿衣=薄外套"));

        List<JsonNode> second = sentMessages(1);
        assertThat(second).hasSize(3);
        assertThat(roles(second)).containsExactly("system", "assistant", "user");
        assertThat(second.get(1).get("content").asText())
                .contains("想知道北京明天的天气")      // 第 1 轮用户语义
                .contains("已给出北京明天晴 25 度")    // 第 1 轮助手语义
                .contains("1. 用户：")
                .doesNotContain("那我穿什么合适");     // 本轮提问只在 user 消息里
        assertThat(second.get(2).get("content").asText()).isEqualTo("那我穿什么合适？");

        ask("后天呢？", "北京后天有雨，记得带伞。",
                "想知道后天天气", "已答复后天有雨需带伞",
                "用户先问北京明天天气（晴25度），再问穿衣（薄外套），最后问后天，助手答复有雨带伞。",
                List.of("城市=北京", "穿衣=薄外套", "后天=有雨"));

        List<JsonNode> third = sentMessages(2);
        assertThat(third).hasSize(3);
        assertThat(roles(third)).containsExactly("system", "assistant", "user");
        String thirdHistory = third.get(1).get("content").asText();
        // 关键：前两问两答全部浓缩在这条 assistant 消息里
        assertThat(thirdHistory)
                .contains("共 2 轮问答")
                .contains("想知道北京明天的天气").contains("已给出北京明天晴 25 度")
                .contains("想要穿衣建议").contains("建议穿薄外套")
                .contains("穿衣=薄外套");
        assertThat(third.get(2).get("content").asText()).isEqualTo("后天呢？");

        SemanticMemory semantic = graph.memory.findSemantic(SESSION, AGENT).orElseThrow();
        assertThat(semantic.getRound()).isEqualTo(3);
        assertThat(semantic.getTurns()).hasSize(3);
        assertThat(semantic.getTurns().getFirst().user()).isEqualTo("想知道北京明天的天气");
        assertThat(semantic.getTurns().get(1).assistant()).isEqualTo("建议穿薄外套");
        assertThat(semantic.getFacts()).containsExactly("城市=北京", "天气=晴", "穿衣=薄外套", "后天=有雨");
        // 给用户看的正文剥掉了协议标签
        assertThat(lastAnswer).isEqualTo("北京后天有雨，记得带伞。");
    }

    @Test
    @DisplayName("模型当轮没回带语义记忆：按原文兜底累计，下一轮仍然看得见本轮")
    void fallbackKeepsRoundVisible() throws Exception {
        plainAsk("北京明天天气？", "北京明天晴，25度。");
        plainAsk("穿什么合适？", "建议穿薄外套。");

        List<JsonNode> second = sentMessages(1);
        assertThat(roles(second)).containsExactly("system", "assistant", "user");
        assertThat(second.get(1).get("content").asText())
                .contains("北京明天天气？")
                .contains("北京明天晴，25度");

        SemanticMemory semantic = graph.memory.findSemantic(SESSION, AGENT).orElseThrow();
        assertThat(semantic.getSource()).isEqualTo(SemanticMemorySource.SYSTEM);
        assertThat(semantic.getTurns()).hasSize(2);   // 两轮都按原文兜底累计了
    }

    @Test
    @DisplayName("异步补写：只提炼同一轮要点，不会把历史重复追加")
    void asyncSummaryRefinesSameRoundOnly() throws Exception {
        graph.semanticProps.setAsyncEnabled(true);

        // 第 1 轮：主回答不按协议回带 → 系统先按原文落库 → 异步再提炼（多一次 LLM 请求）
        graph.http.script(openAiText("北京明天晴，25度。"), summaryJson(
                "想知道北京明天天气", "已答复晴25度", "用户问北京明天天气，助手答晴25度。",
                List.of("城市=北京")));
        askClient("北京明天天气？");
        awaitNoPendingSummary();

        SemanticMemory afterAsync = graph.memory.findSemantic(SESSION, AGENT).orElseThrow();
        assertThat(afterAsync.getTurns()).hasSize(1);
        assertThat(afterAsync.getSource()).isEqualTo(SemanticMemorySource.MODEL_ASYNC);
        assertThat(afterAsync.getTurns().getFirst().user()).isEqualTo("想知道北京明天天气");
        assertThat(afterAsync.getFacts()).containsExactly("城市=北京");

        // 第 2 轮
        graph.http.script(openAiText("建议穿薄外套。"), summaryJson(
                "想要穿衣建议", "建议穿薄外套", "用户先问天气再问穿衣，助手分别给了气温与穿衣建议。",
                List.of("穿衣=薄外套")));
        askClient("穿什么？");
        awaitNoPendingSummary();

        // 请求顺序：第1轮主答 / 第1轮异步提炼 / 第2轮主答
        List<JsonNode> second = sentMessages(2);
        assertThat(second).hasSize(3);
        assertThat(roles(second)).containsExactly("system", "assistant", "user");
        String history = second.get(1).get("content").asText();
        assertThat(history).contains("共 1 轮问答");            // 没有重复追加
        assertThat(history).contains("想知道北京明天天气").contains("已答复晴25度");

        SemanticMemory finalMemory = graph.memory.findSemantic(SESSION, AGENT).orElseThrow();
        assertThat(finalMemory.getTurns()).hasSize(2);
    }

    @Test
    @DisplayName("语义记忆关闭时退化为滑动窗口：仍按原话提交多条历史消息")
    void fallsBackToSlidingWindowWhenDisabled() throws Exception {
        graph.semanticProps.setEnabled(false);

        plainAsk("北京天气？", "北京明天晴。");
        plainAsk("上海呢？", "上海明天多云。");

        List<JsonNode> second = sentMessages(1);
        assertThat(roles(second)).containsExactly("system", "user", "assistant", "user");
        assertThat(second.getFirst().get("content").asText()).doesNotContain("语义记忆协议");
    }

    @Test
    @DisplayName("模型只回带语义记忆块、没写正文：用本轮记忆内容兜底，不再误报「无法处理」")
    void onlySemanticMemoryBlockStillAnswers() throws Exception {
        // 还原线上场景：工具跑完了，模型把全部输出都写进了 <semantic_memory>，标签外是空的
        ask("珠海市今天天气怎么样?", "",
                "用户想了解珠海市今天的天气情况",
                "已获取珠海市当前天气数据，包括温度、湿度、风速、降水等详细信息",
                "用户问珠海今天天气，助手给出当前气温湿度等数据。",
                List.of("珠海市当前气温为29.4°C", "相对湿度为64%"));

        assertThat(lastAnswer)
                .isNotBlank()
                .doesNotContain("抱歉")
                .contains("已获取珠海市当前天气数据")
                .contains("珠海市当前气温为29.4°C");
        // 语义记忆仍然正常累计，下一轮看得见
        SemanticMemory semantic = graph.memory.findSemantic(SESSION, AGENT).orElseThrow();
        assertThat(semantic.getTurns()).hasSize(1);

        graph.http.script(openAiText("今天适合出门，记得防晒。"));
        askClient("那适合出门吗？");
        List<JsonNode> second = sentMessages(1);
        assertThat(roles(second)).containsExactly("system", "assistant", "user");
        assertThat(second.get(1).get("content").asText())
                .contains("用户想了解珠海市今天的天气情况")
                .contains("已获取珠海市当前天气数据");
    }

    // ==================== 内部 ====================

    /** 用户可见的最后一轮回答（断言协议标签被剥掉） */
    private String lastAnswer = "";

    /** 发一轮「按协议回带语义记忆」的提问 */
    private void ask(String question, String answerText, String userIntent, String assistantSummary,
                     String summary, List<String> facts) throws Exception {
        Map<String, Object> memory = new LinkedHashMap<>();
        memory.put("task", "天气与穿衣");
        memory.put("status", "已完成");
        memory.put("userIntent", userIntent);
        memory.put("assistantSummary", assistantSummary);
        memory.put("summary", summary);
        memory.put("facts", facts);
        memory.put("nextActions", List.of());
        memory.put("error", null);
        String content = answerText + SemanticMemoryCodec.OPEN_TAG
                + graph.objectMapper.writeValueAsString(memory)
                + SemanticMemoryCodec.CLOSE_TAG;
        graph.http.script(openAiText(content));
        lastAnswer = askClient(question).text();
    }

    /** 发一轮「不按协议回带」的提问 */
    private void plainAsk(String question, String answerText) throws Exception {
        graph.http.script(openAiText(answerText));
        lastAnswer = askClient(question).text();
    }

    private LlmResult askClient(String question) throws Exception {
        return graph.chatClient.runWithToolsResult(agent, question, SESSION);
    }

    /** 异步补写请求的返回：裸 JSON 会被 stub 当作模型文本 */
    private static String summaryJson(String userIntent, String assistantSummary,
                                      String summary, List<String> facts) throws Exception {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("task", "天气与穿衣");
        json.put("status", "已完成");
        json.put("userIntent", userIntent);
        json.put("assistantSummary", assistantSummary);
        json.put("summary", summary);
        json.put("facts", facts);
        json.put("nextActions", List.of());
        json.put("error", null);
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .writerWithDefaultPrettyPrinter().writeValueAsString(json);
    }

    private String openAiText(String content) throws Exception {
        Map<String, Object> message = Map.of("role", "assistant", "content", content);
        Map<String, Object> choice = Map.of("index", 0, "finish_reason", "stop", "message", message);
        Map<String, Object> body = Map.of("choices", List.of(choice),
                "usage", Map.of("total_tokens", 50));
        return graph.objectMapper.writeValueAsString(body);
    }

    private List<JsonNode> sentMessages(int requestIndex) {
        List<JsonNode> list = new ArrayList<>();
        graph.http.capturedRequests.get(requestIndex).get("messages").forEach(list::add);
        return list;
    }

    private static List<String> roles(List<JsonNode> messages) {
        return messages.stream().map(node -> node.get("role").asText()).toList();
    }

    /** 等异步补写线程跑完（线程池是守护线程，测试里轮询等待） */
    @Test
    @DisplayName("异步总结的输出预算取 llm.semantic-memory.summarizer-max-tokens（以前写死 512 会截断语义 JSON）")
    void summarizerUsesConfiguredMaxTokens() throws Exception {
        graph.semanticProps.setSummarizerMaxTokens(1234);
        graph.http.script("{\"task\":\"写博客\",\"status\":\"已完成\",\"userIntent\":\"写博客\","
                + "\"assistantSummary\":\"已交付\",\"summary\":\"用户要写博客，助手已交付\","
                + "\"facts\":[],\"nextActions\":[],\"error\":null}");

        graph.semanticSummarizer.summarize("s-budget", AGENT,
                new com.yangyun.llmai.ai.client.model.ResolvedConfig(
                        "http://stub", "sk-test", "stub-model", 0.1, 16384, true),
                1, "帮我写一篇博客", "已交付初稿");

        assertThat(graph.http.lastRequest().get("max_tokens").asInt()).isEqualTo(1234);
        assertThat(graph.http.lastRequest().get("temperature").asDouble()).isZero();
    }

    private void awaitNoPendingSummary() throws InterruptedException {
        // 不能只看 pendingSummaryTasks()==0：summarizeLater 提交到线程池与 inFlight.add(key)
        // 之间有一个微小的空窗期，此时队列为空、inFlight 也为空，立即返回会漏掉尚未真正
        // 开始的那一次补写（表现为断言拿到兜底版本 SYSTEM 而不是提炼版本 MODEL_ASYNC）。
        // 所以先让出一次调度，让已提交的任务拿到线程，再等它真正跑完。
        Thread.sleep(50);
        for (int i = 0; i < 200; i++) {
            if (graph.semanticMemory.pendingSummaryTasks() == 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("异步语义补写超时仍有排队任务: "
                + graph.semanticMemory.pendingSummaryTasks());
    }
}
