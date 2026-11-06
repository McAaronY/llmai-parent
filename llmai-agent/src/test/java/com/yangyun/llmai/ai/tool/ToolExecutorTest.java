package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 工具执行位置（BACKEND / FRONTEND）相关测试。
 *
 * <p>覆盖：</p>
 * <ol>
 *   <li>{@link ToolExecutor#from(String)} 大小写/容错</li>
 *   <li>ToolFactory: FRONTEND 工具在 {@code invokeAll} 中不执行 handler,生成占位结果,
 *       并把 (id, name, args) 收集到 pendingCollector</li>
 *   <li>ToolFactory: 混合 BACKEND + FRONTEND 时,后端正常执行,前端透出</li>
 *   <li>ToolFactory: 未注册的工具返回明确错误</li>
 *   <li>LlmChatClient.runWithToolsResult: 遇到 FRONTEND 工具时立即暂停循环,
 *       把 pendingToolCalls 放进 LlmResult,文本为空</li>
 *   <li>AiConversationService: pendingToolCalls 累加到 ConversationAnswer,
 *       并在 answer 里追加前端执行提示</li>
 * </ol>
 */
class ToolExecutorTest {

    private ObjectMapper om;
    private ToolFactory factory;

    @BeforeEach
    void setUp() {
        om = new ObjectMapper();
        factory = new ToolFactory(om);
    }

    // ==================== 1. ToolExecutor 解析 ====================

    @Test
    @DisplayName("ToolExecutor.from：大小写/空白/空值/非法都容错退回 BACKEND")
    void fromIsLenient() {
        assertThat(ToolExecutor.from(null)).isEqualTo(ToolExecutor.BACKEND);
        assertThat(ToolExecutor.from("")).isEqualTo(ToolExecutor.BACKEND);
        assertThat(ToolExecutor.from("   ")).isEqualTo(ToolExecutor.BACKEND);
        assertThat(ToolExecutor.from("backend")).isEqualTo(ToolExecutor.BACKEND);
        assertThat(ToolExecutor.from("BACKEND")).isEqualTo(ToolExecutor.BACKEND);
        assertThat(ToolExecutor.from("  Frontend ")).isEqualTo(ToolExecutor.FRONTEND);
        assertThat(ToolExecutor.from("FRONTEND")).isEqualTo(ToolExecutor.FRONTEND);
        // 无法识别的值：退回 BACKEND（不让工具静默失效）
        assertThat(ToolExecutor.from("xxx-cloud")).isEqualTo(ToolExecutor.BACKEND);
    }

    // ==================== 2. ToolFactory: FRONTEND 不执行 ====================

    @Test
    @DisplayName("FRONTEND 工具：invokeAll 不调 handler，占位文本 + 收集 pending")
    void frontendToolSkipsHandler() {
        AtomicInteger backendHandlerCalls = new AtomicInteger();
        AtomicInteger frontendHandlerCalls = new AtomicInteger();

        factory.registerDynamic("be_echo", "后端回声", "{}",
                List.of(), false, args -> {
                    backendHandlerCalls.incrementAndGet();
                    return "backend-ok:" + args;
                });
        factory.registerDynamic("fe_copy", "前端复制到剪贴板", "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}",
                List.of(), false, ToolExecutor.FRONTEND, args -> {
                    frontendHandlerCalls.incrementAndGet();
                    // 这里永远不该被执行
                    return "should-never-run";
                });

        List<ToolCall> calls = List.of(
                new ToolCall("call_be_1", "function", new ToolCallFunction("be_echo", "{\"x\":1}")),
                new ToolCall("call_fe_1", "function", new ToolCallFunction("fe_copy", "{\"text\":\"hi\"}")),
                new ToolCall("call_fe_2", "function", new ToolCallFunction("fe_copy", "{\"text\":\"world\"}"))
        );

        List<PendingToolCall> pending = new ArrayList<>();
        List<String> results = factory.invokeAll(calls, pending);

        // 后端 handler 执行 1 次
        assertThat(backendHandlerCalls.get()).isEqualTo(1);
        // 前端 handler 0 次
        assertThat(frontendHandlerCalls.get()).isEqualTo(0);

        // 按调用顺序返回: 1 个真实结果 + 2 个占位
        assertThat(results).hasSize(3);
        assertThat(results.get(0)).isEqualTo("backend-ok:{\"x\":1}");
        assertThat(results.get(1)).contains("前端执行").contains("call_fe_1");
        assertThat(results.get(2)).contains("前端执行").contains("call_fe_2");

        // pending 收齐 2 个前端调用
        assertThat(pending).hasSize(2);
        assertThat(pending.get(0).id()).isEqualTo("call_fe_1");
        assertThat(pending.get(0).name()).isEqualTo("fe_copy");
        assertThat(pending.get(0).arguments()).isEqualTo("{\"text\":\"hi\"}");
        assertThat(pending.get(1).id()).isEqualTo("call_fe_2");
        assertThat(pending.get(1).arguments()).isEqualTo("{\"text\":\"world\"}");
    }

    @Test
    @DisplayName("未注册的工具: invokeAll 返回明确错误文本，不抛异常")
    void unknownToolReturnsErrorText() {
        List<ToolCall> calls = List.of(
                new ToolCall("c1", "function", new ToolCallFunction("ghost_tool", "{}")));
        List<String> results = factory.invokeAll(calls);

        assertThat(results).hasSize(1);
        assertThat(results.get(0)).contains("工具未注册").contains("ghost_tool");
    }

    @Test
    @DisplayName("invokeAll(toolCalls) 无参重载：FRONTEND 工具不报错（不收集）")
    void noArgOverloadStillWorks() {
        factory.registerDynamic("fe_x", "前端", "{}", List.of(), false, ToolExecutor.FRONTEND,
                args -> "should-not-run");
        List<ToolCall> calls = List.of(
                new ToolCall("c1", "function", new ToolCallFunction("fe_x", "{}")));
        List<String> results = factory.invokeAll(calls);
        assertThat(results).hasSize(1);
        assertThat(results.get(0)).contains("前端执行");
    }

    @Test
    @DisplayName("getToolsForAgent + convertToLlmTools: executor 不影响工具清单的 schema 渲染")
    void frontendToolExposedToLlmNormally() {
        factory.registerDynamic("fe_copy", "前端复制", "{\"type\":\"object\"}",
                List.of("chatAgent"), false, ToolExecutor.FRONTEND, args -> null);
        factory.registerDynamic("be_echo", "后端回声", "{\"type\":\"object\"}",
                List.of("chatAgent"), false, args -> "ok");

        var metas = factory.getToolsForAgent("chatAgent", java.util.Set.of());
        var llmTools = factory.convertToLlmTools(metas);

        assertThat(metas).hasSize(2);
        // executor 已经透出到元数据
        assertThat(metas.stream().map(ToolMeta::executor).toList())
                .containsExactlyInAnyOrder(ToolExecutor.FRONTEND, ToolExecutor.BACKEND);
        // 转换给 LLM 的 tools schema 完全一致（前端/后端都是普通 function）
        assertThat(llmTools).hasSize(2);
        assertThat(llmTools.get(0).get("type")).isEqualTo("function");
    }

    // ==================== 3. LlmChatClient: 暂停循环 + 透出 pending ====================

    @Test
    @DisplayName("runWithToolsResult: 遇到 FRONTEND 工具时立即暂停，text 为空，pendingToolCalls 已填充")
    void runWithToolsPausesOnFrontend() throws Exception {
        TestGraph g = TestGraph.create();
        // 注册一个 FRONTEND 工具
        g.toolFactory.registerDynamic("fe_copy", "前端复制",
                "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}}}",
                List.of("chatAgent"), false, ToolExecutor.FRONTEND, args -> "should-not-run");
        g.registry.register(Agent.builder("chatAgent")
                .description("助手").systemPrompt("助手")
                .tool("fe_copy").memoryEnabled(true).build());

        // 大模型：第一轮就要求调前端工具
        g.http.script("""
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_1","type":"function",
                  "function":{"name":"fe_copy","arguments":"{\\"text\\":\\"hi\\"}"}}]}}],
                 "usage":{"prompt_tokens":20,"completion_tokens":5,"total_tokens":25}}
                """);

        LlmResult result = g.chatClient.runWithToolsResult(
                g.registry.require("chatAgent"), "把 'hi' 复制到剪贴板");

        // 1) 文本为空（循环被中断）
        assertThat(result.text()).isEmpty();
        // 2) model 是 chatAgent 的全局默认
        assertThat(result.model()).isEqualTo(g.props.getDefaultModel());
        // 3) usage 仍累计本轮
        assertThat(result.usage().totalTokens()).isEqualTo(25);
        // 4) pendingToolCalls 收齐
        assertThat(result.hasPendingToolCalls()).isTrue();
        assertThat(result.pendingToolCalls()).hasSize(1);
        assertThat(result.pendingToolCalls().get(0).id()).isEqualTo("cfe_1");
        assertThat(result.pendingToolCalls().get(0).name()).isEqualTo("fe_copy");
        // 5) 只发起 1 次 LLM 请求（没把占位结果再喂回去）
        assertThat(g.http.capturedRequests).hasSize(1);
    }

    // ==================== 4. AiConversationService: pending 累加 ====================

    @Test
    @DisplayName("ConversationAnswer.pendingToolCalls 聚合全部 Agent 的前端调用，answer 含前端执行提示")
    void conversationAnswerCollectsPending() {
        TestGraph g = TestGraph.create();
        g.toolFactory.registerDynamic("fe_copy", "前端复制", "{\"type\":\"object\"}",
                List.of("chatAgent"), false, ToolExecutor.FRONTEND, args -> null);
        g.registry.register(Agent.builder("chatAgent")
                .description("助手").systemPrompt("助手").tool("fe_copy").build());

        // stub: 1) 意图 → chatAgent  2) chatAgent 第1轮要求前端执行
        g.http.script(
                """
                {"direct":null,"plan":[{"intent":"copy","confidence":0.95,"targetAgent":"chatAgent","toolHint":"fe_copy","message":""}]}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_42","type":"function",
                  "function":{"name":"fe_copy","arguments":"{\\"text\\":\\"hello\\"}"}}]}}],
                 "usage":{"prompt_tokens":30,"completion_tokens":5,"total_tokens":35}}
                """);

        AiConversationService.ConversationAnswer answer =
                g.conversationService.ask("把 hello 复制到剪贴板");

        // pendingToolCalls 已合并
        assertThat(answer.pendingToolCalls()).hasSize(1);
        assertThat(answer.pendingToolCalls().get(0).id()).isEqualTo("cfe_42");
        assertThat(answer.pendingToolCalls().get(0).name()).isEqualTo("fe_copy");
        assertThat(answer.pendingToolCalls().get(0).arguments()).isEqualTo("{\"text\":\"hello\"}");

        // answer 文本说明「有工具需要前端执行、执行完回传」（有 pending 时跳过 chatAgent 汇总）
        assertThat(answer.answer()).contains("前端");
        // 调用明细：chatAgent(plan) + chatAgent 执行（含前端工具调用）= 2
        assertThat(answer.calls()).hasSize(2);
        // LLM 实际只发了 2 次请求：规划 + 子 Agent 第 1 轮（有 pending 时不再调 summarize）
        assertThat(g.http.capturedRequests).hasSize(2);
    }
}
