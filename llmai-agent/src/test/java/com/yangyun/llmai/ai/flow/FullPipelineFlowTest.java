package com.yangyun.llmai.ai.flow;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.fixture.WeatherReport;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 完整流程端到端测试：
 *
 * <pre>
 * 用户提问题 → 意图识别 → Agent调用 → 工具调用 → 输出用户
 * </pre>
 *
 * 用 StubLlmHttpClient 脚本化多次 LLM 响应：
 * 第1次：意图识别（返回目标 Agent）
 * 第2次：chatAgent 第一轮（要求调用 queryWeather 工具）
 * 第3次：chatAgent 第二轮（根据工具结果输出最终回答）
 */
class FullPipelineFlowTest {

    private TestGraph graph;

    /** 工具是否真实被执行过（证明走到了"工具调用"环节） */
    private final AtomicInteger toolInvocations = new AtomicInteger();
    private final AtomicReference<String> receivedCity = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();

        // 1) 注册一个真实可执行的工具（POJO 返回值）
        graph.toolFactory.registerDynamic("queryWeather", "根据城市名称查询当日天气",
                """
                        {"type":"object","properties":{"city":{"type":"string","description":"城市中文名"}},"required":["city"]}
                        """,
                List.of("chatAgent"),
                false,
                argsJson -> {
                    toolInvocations.incrementAndGet();
                    try {
                        var node = graph.objectMapper.readTree(argsJson);
                        receivedCity.set(node.path("city").asText());
                    } catch (Exception ignored) {
                    }
                    return new WeatherReport(receivedCity.get() == null ? "" : receivedCity.get(), "晴", 25.0);
                });

        // 2) 建造者模式新建 chatAgent 并注册（绑定工具）
        Agent chatAgent = Agent.builder("chatAgent")
                .description("通用对话助手，回答日常问题")
                .systemPrompt("你是智能助手，简洁回答问题")
                .tool("queryWeather")
                .memoryEnabled(true)
                .build();
        graph.registry.register(chatAgent);

        // 3) 意图识别走 routerAgent 专属模型配置（验证配置路由）
        var routerInstance = new com.yangyun.llmai.ai.config.AgentConfigProperties.AgentInstance();
        routerInstance.setModel("router-model-x");
        routerInstance.setTemperature(0.1);
        graph.props.getAgents().put("routerAgent", routerInstance);
    }

    @Test
    @DisplayName("完整链路: 提问→意图识别→Agent调用→工具调用→输出用户")
    void fullPipelineFromQuestionToAnswer() {
        // ===== 脚本化三段 LLM 响应 =====
        // 第1段：意图识别（裸 JSON 数组 → stub 自动包装为大模型文本输出）
        String intentResponse = """
                [{"intent":"weather_tool","confidence":0.95,"targetAgent":"chatAgent","toolHint":"queryWeather","message":""}]
                """;
        // 第2段：chatAgent 要求调用工具
        String toolCallResponse = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,
                  "tool_calls":[{"id":"call_001","type":"function",
                    "function":{"name":"queryWeather","arguments":"{\\"city\\":\\"北京市\\"}"}}]}}],
                 "usage":{"prompt_tokens":50,"completion_tokens":20,"total_tokens":70}}
                """;
        // 第3段：拿到工具结果后的最终回答
        String finalResponse = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"北京市今天晴，气温25度。"}}],
                 "usage":{"total_tokens":150}}
                """;
        graph.http.script(intentResponse, toolCallResponse, finalResponse);

        // ===== 执行完整流程 =====
        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("北京今天天气怎么样？");

        // ---- 断言1：意图识别结果正确 ----
        assertThat(answer.intents()).hasSize(1);
        assertThat(answer.intents().getFirst().targetAgent()).isEqualTo("chatAgent");
        assertThat(answer.intents().getFirst().intent()).isEqualTo("weather_tool");
        assertThat(answer.intents().getFirst().toolHint()).isEqualTo("queryWeather");

        // ---- 断言2：工具真的被调用了，参数来自大模型的 JSON ----
        assertThat(toolInvocations.get()).isEqualTo(1);
        assertThat(receivedCity.get()).isEqualTo("北京市");

        // ---- 断言3：输出用户的最终回答 ----
        assertThat(answer.answer()).isEqualTo("北京市今天晴，气温25度。");

        // ---- 断言4：共发起 3 次 LLM 请求，且各阶段请求结构正确 ----
        assertThat(graph.http.capturedRequests).hasSize(3);

        // 请求1：意图识别 —— 使用 routerAgent 专属模型、无 tools 字段
        var intentReq = graph.http.capturedRequests.get(0);
        assertThat(intentReq.get("model").asText()).isEqualTo("router-model-x");
        assertThat(intentReq.has("tools")).isFalse();

        // 请求2：Agent 第一轮 —— 带 tools 定义、包含系统提示词和用户问题
        var round1 = graph.http.capturedRequests.get(1);
        assertThat(round1.get("model").asText()).isEqualTo(graph.props.getDefaultModel());
        assertThat(round1.get("tools").toString())
                .contains("\"name\":\"queryWeather\"")
                .contains("\"type\":\"function\"");
        String r1Messages = round1.get("messages").toString();
        assertThat(r1Messages)
                .contains("你是智能助手")           // system prompt 来自建造者配置
                .contains("北京今天天气怎么样？");   // 用户原始提问

        // 请求3：第二轮 —— 把 assistant 的 tool_calls 与 tool 结果都回传给了大模型
        var round2 = graph.http.capturedRequests.get(2);
        String r2Messages = round2.get("messages").toString();
        assertThat(r2Messages)
                .contains("call_001")                                // 关联调用 id
                .contains("queryWeather")                            // assistant 的调用请求
                .contains("北京市")                                   // 工具入参与 POJO 结果回显
                .contains("temperatureCelsius")
                .contains("晴");                                      // 工具结果内容

        // ---- 断言5：记忆按 agentKey 写入（保持原有 memory 模式）----
        var history = graph.memory.getHistory("chatAgent");
        assertThat(history).hasSize(2);
        assertThat(history.get(0).role()).isEqualTo("user");
        assertThat(history.get(0).content()).contains("北京今天天气怎么样");
        assertThat(history.get(1).role()).isEqualTo("assistant");
        assertThat(history.get(1).content()).isEqualTo("北京市今天晴，气温25度。");
    }

    @Test
    @DisplayName("多轮工具调用：两连击工具后给出最终答案")
    void multipleToolRounds() {
        graph.toolFactory.registerDynamic("dayNews", "获取新闻标题",
                "{\"type\":\"object\",\"properties\":{\"category\":{\"type\":\"string\"}}}",
                List.of("chatAgent"), true, // sync 工具
                argsJson -> "今日头条:AI大模型技术突破");

        String intent = """
                [{"intent":"news_tool","confidence":0.9,"targetAgent":"chatAgent","toolHint":"dayNews"}]
                """;
        String round1Call = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,
                  "tool_calls":[{"id":"c1","type":"function","function":{"name":"queryWeather",
                   "arguments":"{\\"city\\":\\"上海市\\"}"}}]}}],"usage":{}}
                """;
        String round2Call = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,
                  "tool_calls":[{"id":"c2","type":"function","function":{"name":"dayNews",
                   "arguments":"{\\"category\\":\\"tech\\"}"}}]}}],"usage":{}}
                """;
        String finalAnswer = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"上海晴25度；新闻:AI大模型技术突破"}}],"usage":{}}
                """;

        graph.http.script(intent, round1Call, round2Call, finalAnswer);

        var answer = graph.conversationService.ask("上海天气如何？顺便来点科技新闻");

        assertThat(toolInvocations.get()).isEqualTo(1);      // weather 工具执行了一次
        assertThat(answer.answer()).isEqualTo("上海晴25度；新闻:AI大模型技术突破");
        assertThat(graph.http.capturedRequests).hasSize(4);  // 1次意图 + 3轮对话

        // 第2次请求的 messages 里已回传第一轮 weather 的 POJO 结果
        String round2Messages = graph.http.capturedRequests.get(2).get("messages").toString();
        assertThat(round2Messages)
                .contains("c1")
                .contains("上海市")
                .contains("temperatureCelsius");

        // 第3次请求的 messages 里包含 sync 新闻工具的结果
        String round3Messages = graph.http.capturedRequests.get(3).get("messages").toString();
        assertThat(round3Messages)
                .contains("c2")
                .contains("今日头条:AI大模型技术突破");
    }

    @Test
    @DisplayName("意图指向不存在的 Agent 时兜底默认 chatAgent，流程不中断")
    void fallbackWhenTargetAgentMissing() {
        graph.toolFactory.registerDynamic("echoTool", "回声",
                "{}", List.of(), false, args -> "ok");

        graph.http.script(
                // 意图识别返回一个不存在的 agent
                """
                [{"intent":"ghost","confidence":0.9,"targetAgent":"ghostAgent"}]
                """,
                // 兜底 chatAgent 直接给最终回答
                """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"我是通用助手，可以帮你查天气。"}}],"usage":{}}
                """);

        var answer = graph.conversationService.ask("你好呀");

        assertThat(answer.answer()).isEqualTo("我是通用助手，可以帮你查天气。");
        assertThat(graph.http.capturedRequests).hasSize(2);
    }

    @Test
    @DisplayName("LLM 全挂掉时返回友好错误信息而不是抛出异常")
    void gracefulErrorWhenLlmDown() {
        TestGraph g = TestGraph.create();
        g.registry.register(Agent.builder("chatAgent").description("聊天").build());

        g.http.script("[{\"intent\":\"chat\",\"confidence\":1,\"targetAgent\":\"chatAgent\"}]");
        // chat 阶段无脚本可用 → 抛异常 → 服务层捕获
        var answer = g.conversationService.ask("在吗");

        // 新契约：不管底层什么异常，用户拿到的必须是一句人话，
        // 不能是 "处理失败：timeout" / "处理失败：null" 这种把内部信息甩出来的文案
        assertThat(answer.answer()).contains("这一轮没能完成回答").contains("换个问法");
        assertThat(answer.answer()).doesNotContain("处理失败").doesNotContain("=null");
    }
}
