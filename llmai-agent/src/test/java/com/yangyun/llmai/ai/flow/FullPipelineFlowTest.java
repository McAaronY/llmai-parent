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
 * 完整流程端到端测试（新流程：chatAgent 做意图识别+规划+总结）。
 *
 * <pre>
 * 用户提问题 → chatAgent(规划) → 子 Agent 并行执行 → chatAgent(汇总) → 输出用户
 * </pre>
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
                List.of("chatAgent", "toolsAgent"),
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

        // 2) 建造者模式新建 chatAgent 和 toolsAgent 并注册
        Agent chatAgent = Agent.builder("chatAgent")
                .description("通用对话助手，回答日常问题")
                .systemPrompt("你是智能助手，简洁回答问题")
                .tool("queryWeather")
                .memoryEnabled(true)
                .build();
        graph.registry.register(chatAgent);

        Agent toolsAgent = Agent.builder("toolsAgent")
                .description("工具调用助手，负责天气、新闻、网页查询")
                .systemPrompt("你是工具调用助手，使用工具查询信息")
                .tool("queryWeather")
                .memoryEnabled(true)
                .build();
        graph.registry.register(toolsAgent);
    }

    @Test
    @DisplayName("完整链路: 提问→chatAgent规划→toolsAgent执行工具→chatAgent汇总→输出用户")
    void fullPipelineFromQuestionToAnswer() {
        // ===== 脚本化四段 LLM 响应 =====
        // 第1段：chatAgent 规划 - 识别需要查天气，分发给 toolsAgent
        String planResponse = """
                {"direct":null,"plan":[{"intent":"查询北京天气","targetAgent":"toolsAgent","toolHint":"queryWeather","confidence":0.95}]}
                """;
        // 第2段：toolsAgent 要求调用工具
        String toolCallResponse = """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,
                  "tool_calls":[{"id":"call_001","type":"function",
                    "function":{"name":"queryWeather","arguments":"{\\"city\\":\\"北京市\\"}"}}]}}],
                 "usage":{"prompt_tokens":50,"completion_tokens":20,"total_tokens":70}}
                """;
        // 第3段：toolsAgent 拿到工具结果后的回答
        String toolsAgentResponse = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"北京市今天晴，气温25度。"}}],
                 "usage":{"total_tokens":150}}
                """;
        // 第4段：chatAgent 汇总生成最终回答
        String summaryResponse = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"北京市今天晴，气温25度。"}}],
                 "usage":{"total_tokens":50}}
                """;
        graph.http.script(planResponse, toolCallResponse, toolsAgentResponse, summaryResponse);

        // ===== 执行完整流程 =====
        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("北京今天天气怎么样？");

        // ---- 断言1：subAgent 计划正确 ----
        assertThat(answer.subAgent()).hasSize(1);
        assertThat(answer.subAgent().getFirst().targetAgent()).isEqualTo("toolsAgent");
        assertThat(answer.subAgent().getFirst().toolHint()).isEqualTo("queryWeather");

        // ---- 断言2：工具真的被调用了，参数来自大模型的 JSON ----
        assertThat(toolInvocations.get()).isEqualTo(1);
        assertThat(receivedCity.get()).isEqualTo("北京市");

        // ---- 断言3：输出用户的最终回答 ----
        assertThat(answer.answer()).isEqualTo("北京市今天晴，气温25度。");

        // ---- 断言4：共发起 4 次 LLM 请求 ----
        assertThat(graph.http.capturedRequests).hasSize(4);

        // 请求1：chatAgent 规划
        var planReq = graph.http.capturedRequests.get(0);
        String planMessages = planReq.get("messages").toString();
        assertThat(planMessages).contains("你是总调度助手 chatAgent");

        // 请求2：toolsAgent 第一轮
        var round1 = graph.http.capturedRequests.get(1);
        assertThat(round1.get("tools").toString())
                .contains("\"name\":\"queryWeather\"");
        String r1Messages = round1.get("messages").toString();
        // A 方案：子 Agent 只收到自己那条 intent，不再收到用户原话。
        // 这正是多 Agent 分工的语义——toolsAgent 不需要知道用户还问过什么别的事。
        assertThat(r1Messages).contains("查询北京天气");
        assertThat(r1Messages).doesNotContain("北京今天天气怎么样？");

        // 请求3：toolsAgent 第二轮（工具结果后）
        var round2 = graph.http.capturedRequests.get(2);
        String r2Messages = round2.get("messages").toString();
        assertThat(r2Messages).contains("call_001").contains("北京市").contains("晴");

        // 请求4：chatAgent 汇总
        var summaryReq = graph.http.capturedRequests.get(3);
        String sumMessages = summaryReq.get("messages").toString();
        assertThat(sumMessages).contains("以下是各专业 Agent 的执行结果");
    }

    @Test
    @DisplayName("多轮工具调用：两连击工具后给出最终答案")
    void multipleToolRounds() {
        graph.toolFactory.registerDynamic("dayNews", "获取新闻标题",
                "{\"type\":\"object\",\"properties\":{\"category\":{\"type\":\"string\"}}}",
                List.of("toolsAgent"), true,
                argsJson -> "今日头条:AI大模型技术突破");

        String plan = """
                {"direct":null,"plan":[{"intent":"查询上海天气和新闻","targetAgent":"toolsAgent","toolHint":"queryWeather","confidence":0.9}]}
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
        String toolsAgentFinal = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"上海晴25度；新闻:AI大模型技术突破"}}],"usage":{}}
                """;
        String summary = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"上海晴25度；新闻:AI大模型技术突破"}}],"usage":{}}
                """;

        graph.http.script(plan, round1Call, round2Call, toolsAgentFinal, summary);

        var answer = graph.conversationService.ask("上海天气如何？顺便来点科技新闻");

        assertThat(toolInvocations.get()).isEqualTo(1);
        assertThat(answer.answer()).isEqualTo("上海晴25度；新闻:AI大模型技术突破");
        assertThat(graph.http.capturedRequests).hasSize(5);  // plan + 3轮toolsAgent + summary
    }

    @Test
    @DisplayName("chatAgent 规划直接回答（无需分发），流程不中断")
    void chatAgentDirectAnswer() {
        // chatAgent 规划时直接返回 direct 回答
        String planResponse = """
                {"direct":"你好！我是通用助手，有什么可以帮你的吗？","plan":[]}
                """;
        graph.http.script(planResponse);

        var answer = graph.conversationService.ask("你好呀");

        assertThat(answer.answer()).isEqualTo("你好！我是通用助手，有什么可以帮你的吗？");
        assertThat(answer.subAgent()).isEmpty();
        assertThat(graph.http.capturedRequests).hasSize(1);
    }

    @Test
    @DisplayName("LLM 全挂掉时返回友好错误信息而不是抛出异常")
    void gracefulErrorWhenLlmDown() {
        TestGraph g = TestGraph.create();
        g.registry.register(Agent.builder("chatAgent").description("聊天").build());
        g.registry.register(Agent.builder("toolsAgent").description("工具").build());

        g.http.script(""" 
                {"direct":null,"plan":[{"intent":"chat","targetAgent":"toolsAgent","toolHint":"none","confidence":0.9}]}
                """);
        // toolsAgent 阶段无脚本可用 → 抛异常 → 服务层捕获
        var answer = g.conversationService.ask("在吗");

        assertThat(answer.answer()).contains("这一轮没能完成回答").contains("换个问法");
        assertThat(answer.answer()).doesNotContain("处理失败").doesNotContain("=null");
    }

    @Test
    @DisplayName("子 Agent 记忆隔离：每个子任务写自己的子会话，不污染主会话")
    void subAgentsUseIsolatedSessions() {
        TestGraph g = TestGraph.create();
        g.registry.register(Agent.builder("chatAgent")
                .description("总调度").systemPrompt("你是总调度助手").build());
        g.registry.register(Agent.builder("toolsAgent")
                .description("工具助手").systemPrompt("你是工具助手")
                .tool("queryWeather").memoryEnabled(true).build());

        // 两个子任务同日一个 Agent：并行派发时必须各用各的子会话
        String plan = """
                {"direct":null,"plan":[
                  {"intent":"查询北京天气","targetAgent":"toolsAgent","toolHint":"queryWeather","confidence":0.9},
                  {"intent":"查询上海天气","targetAgent":"toolsAgent","toolHint":"queryWeather","confidence":0.9}
                ]}
                """;
        String reply1 = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"北京晴"}}],"usage":{"total_tokens":10}}
                """;
        String reply2 = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"上海阴"}}],"usage":{"total_tokens":10}}
                """;
        String summary = """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"北京晴，上海阴"}}],"usage":{"total_tokens":10}}
                """;
        g.http.script(plan, reply1, reply2, summary);

        g.conversationService.ask("北京和上海天气");

        // 每个子任务的记忆必须落在独立的子会话下，且不能在主会话下互相串
        List<String> sessions = g.memoryStore.findAll().stream()
                .map(r -> r.getSessionId())
                .filter(s -> s.contains(":sub"))
                .distinct()
                .toList();

        assertThat(sessions)
                .as("子任务必须各自落到独立的 :sub<N>-<agent> 子会话")
                .isNotEmpty()
                .allMatch(s -> s.endsWith(":sub0-toolsAgent") || s.endsWith(":sub1-toolsAgent"));
    }
}