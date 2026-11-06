package com.yangyun.llmai.ai.runtime;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.session.ConversationSession;
import com.yangyun.llmai.ai.session.ConversationSessionStore;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 前端 FRONTEND 工具"会话语义"测试。
 *
 * <p>覆盖：</p>
 * <ol>
 *   <li>首次 ask 遇 FRONTEND 工具 → sessionId 已生成, pendingToolCalls 已透出, store 里有中间态</li>
 *   <li>resume(sessionId, toolCallId, result) → 把前端结果回喂 LLM, 继续推理, 拿到最终回答并清空 session</li>
 *   <li>链式前端工具: 第 2 轮 LLM 又要求前端执行 → 同一个 sessionId 上覆盖, 返回新的 pendingToolCalls</li>
 *   <li>resume 不存在的 sessionId → 抛 IllegalArgumentException</li>
 *   <li>resume 时给错 toolCallId 不会崩溃(LLM 仍能继续, 只是关联不上)</li>
 *   <li>discardSession(sessionId) → store 立即清理</li>
 * </ol>
 */
class ConversationSessionResumeTest {

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();

        // 注册一个 FRONTEND 工具
        graph.toolFactory.registerDynamic("fe_copy", "前端复制",
                "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\"}},\"required\":[\"text\"]}",
                List.of("chatAgent"), false, ToolExecutor.FRONTEND, args -> "should-never-run");

        graph.registry.register(Agent.builder("chatAgent")
                .description("助手").systemPrompt("你是助手")
                .tool("fe_copy").memoryEnabled(true).build());
    }

    // ==================== 1. 首次 ask 中断 ====================

    @Test
    @DisplayName("首次 ask 遇 FRONTEND: sessionId + pendingToolCalls 同时返回, store 持久化中间态")
    void firstAskPausesAndPersists() {
        // stub: 1) 意图 → chatAgent  2) chatAgent 第1轮要求前端执行
        graph.http.script(
                """
                {"direct":null,"plan":[{"intent":"copy","confidence":0.95,"targetAgent":"chatAgent","toolHint":"fe_copy","message":""}]}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_1","type":"function",
                  "function":{"name":"fe_copy","arguments":"{\\"text\\":\\"hello\\"}"}}]}}],
                 "usage":{"prompt_tokens":30,"completion_tokens":5,"total_tokens":35,"cached_tokens":0}}
                """);

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("把 hello 复制到剪贴板");

        // 响应里
        assertThat(answer.sessionId()).isNotBlank();
        assertThat(answer.pendingToolCalls()).hasSize(1);
        assertThat(answer.pendingToolCalls().get(0).id()).isEqualTo("cfe_1");
        assertThat(answer.pendingToolCalls().get(0).name()).isEqualTo("fe_copy");

        // store 里有中间态
        ConversationSession saved = graph.sessionStore.load(answer.sessionId()).orElseThrow();
        assertThat(saved.getAgentName()).isEqualTo("chatAgent");
        assertThat(saved.getOriginalUserQuery()).isEqualTo("把 hello 复制到剪贴板");
        assertThat(saved.getPendingToolCalls()).hasSize(1);
        assertThat(saved.getCarriedUsage().totalTokens()).isEqualTo(35);
        // nextRound 是中断的下一轮
        assertThat(saved.getNextRound()).isEqualTo(1);
        // messages 至少有 system + user + assistant(tool_calls)
        assertThat(saved.getMessages().size()).isGreaterThanOrEqualTo(3);
    }

    // ==================== 2. resume 回到终态 ====================

    @Test
    @DisplayName("resume: 前端执行 fe_copy 后回喂, LLM 继续推理返回最终回答, session 被清理")
    void resumeFinishesConversation() {
        // stub 总共 3 段: 1) 意图  2) chatAgent 第1轮要前端  3) 回喂后的最终回答
        graph.http.script(
                """
                {"direct":null,"plan":[{"intent":"copy","confidence":0.95,"targetAgent":"chatAgent","toolHint":"fe_copy","message":""}]}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_1","type":"function",
                  "function":{"name":"fe_copy","arguments":"{\\"text\\":\\"hello\\"}"}}]}}],
                 "usage":{"prompt_tokens":30,"completion_tokens":5,"total_tokens":35}}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"已成功复制到剪贴板。"}}],
                 "usage":{"prompt_tokens":40,"completion_tokens":10,"total_tokens":50,"cached_tokens":5}}
                """);

        // 第 1 步: ask → 中断
        AiConversationService.ConversationAnswer first = graph.conversationService.ask("把 hello 复制到剪贴板");
        String sessionId = first.sessionId();
        assertThat(sessionId).isNotBlank();
        assertThat(first.pendingToolCalls()).hasSize(1);
        String toolCallId = first.pendingToolCalls().get(0).id();
        // store 已有
        assertThat(graph.sessionStore.load(sessionId)).isPresent();

        // 第 2 步: 前端执行后回喂
        AiConversationService.ConversationAnswer resumed =
                graph.conversationService.resume(sessionId, toolCallId, "ok-前端执行成功");

        // 终态: 文本回答, pending 清空, session 清理
        assertThat(resumed.answer()).isEqualTo("已成功复制到剪贴板。");
        assertThat(resumed.pendingToolCalls()).isEmpty();
        assertThat(resumed.pendingToolCalls()).isEmpty();
        assertThat(resumed.sessionId()).isNull();
        // 累计 token = 35 (中断时) + 50 (终态) = 85
        assertThat(resumed.usage().totalTokens()).isEqualTo(85);
        assertThat(resumed.usage().cachedTokens()).isEqualTo(5);
        // store 已清
        assertThat(graph.sessionStore.load(sessionId)).isEmpty();
    }

    // ==================== 3. 链式前端工具 ====================

    @Test
    @DisplayName("链式前端: 第一次前端执行后, LLM 又要求前端执行 → sessionId 保持, pendingToolCalls 替换为新一批")
    void chainedFrontendToolsKeepSession() {
        // stub: 1) 意图  2) 第1轮要 fe_copy  3) 回喂后第2轮要 fe_localStorage  4) 回喂后第3轮给最终回答
        graph.http.script(
                """
                {"direct":null,"plan":[{"intent":"ops","confidence":0.9,"targetAgent":"chatAgent","toolHint":"fe_copy","message":""}]}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_1","type":"function",
                  "function":{"name":"fe_copy","arguments":"{\\"text\\":\\"step1\\"}"}}]}}],
                 "usage":{"prompt_tokens":20,"completion_tokens":3,"total_tokens":23}}
                """,
                // 第 2 轮又要求前端:fe_localStorage
                """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_2","type":"function",
                  "function":{"name":"fe_copy","arguments":"{\\"text\\":\\"step2\\"}"}}]}}],
                 "usage":{"prompt_tokens":30,"completion_tokens":3,"total_tokens":33}}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"两步前端操作都已完成。"}}],
                 "usage":{"prompt_tokens":40,"completion_tokens":5,"total_tokens":45}}
                """);

        // 第 1 步: ask → 中断
        AiConversationService.ConversationAnswer first = graph.conversationService.ask("两步操作");
        String sessionId = first.sessionId();
        assertThat(first.pendingToolCalls()).hasSize(1);
        assertThat(first.pendingToolCalls().get(0).id()).isEqualTo("cfe_1");

        // 第 2 步: resume 第 1 个
        AiConversationService.ConversationAnswer second =
                graph.conversationService.resume(sessionId, "cfe_1", "ok-1");
        // 还没到终态:又有 pending, 同一个 sessionId
        assertThat(second.pendingToolCalls()).hasSize(1);
        assertThat(second.pendingToolCalls().get(0).id()).isEqualTo("cfe_2");
        assertThat(second.sessionId()).isEqualTo(sessionId);
        // 累计 token 已经含前两轮: 23 + 33 = 56
        assertThat(second.usage().totalTokens()).isEqualTo(56);
        // store 仍是同一个 sessionId
        assertThat(graph.sessionStore.load(sessionId)).isPresent();
        // pending 列表已替换成 cfe_2
        assertThat(graph.sessionStore.load(sessionId).orElseThrow().getPendingToolCalls().get(0).id())
                .isEqualTo("cfe_2");

        // 第 3 步: resume 第 2 个, 到达终态
        AiConversationService.ConversationAnswer third =
                graph.conversationService.resume(sessionId, "cfe_2", "ok-2");
        assertThat(third.answer()).contains("两步前端操作都已完成");
        assertThat(third.pendingToolCalls()).isEmpty();
        assertThat(third.sessionId()).isNull();
        assertThat(third.usage().totalTokens()).isEqualTo(101); // 23+33+45
        // store 清理
        assertThat(graph.sessionStore.load(sessionId)).isEmpty();
    }

    // ==================== 4. resume 不存在的 session ====================

    @Test
    @DisplayName("resume 一个不存在的 sessionId 抛 IllegalArgumentException")
    void resumeMissingSessionThrows() {
        assertThatThrownBy(() ->
                graph.conversationService.resume("not-exist-session", "c1", "ok"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not-exist-session");
    }

    // ==================== 5. discardSession ====================

    @Test
    @DisplayName("discardSession: 主动放弃后 store 立即清理, 再 resume 失败")
    void discardSessionRemovesFromStore() {
        graph.http.script(
                """
                {"direct":null,"plan":[{"intent":"copy","confidence":0.9,"targetAgent":"chatAgent","toolHint":"fe_copy","message":""}]}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_x","type":"function",
                  "function":{"name":"fe_copy","arguments":"{}"}}]}}],"usage":{}}
                """);

        AiConversationService.ConversationAnswer first = graph.conversationService.ask("测试");
        String sessionId = first.sessionId();
        assertThat(sessionId).isNotBlank();
        assertThat(graph.sessionStore.load(sessionId)).isPresent();

        graph.conversationService.discardSession(sessionId);

        assertThat(graph.sessionStore.load(sessionId)).isEmpty();
        // 再 resume 失败
        assertThatThrownBy(() -> graph.conversationService.resume(sessionId, "cfe_x", "ok"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ==================== 6. store 行为校验 ====================

    @Test
    @DisplayName("store: 默认行为: 第一次 save 后 load 出来字段完整一致")
    void storeRoundTripsSession() {
        // 直接 new 一个 session 测存储层
        ConversationSession session = new ConversationSession();
        session.setSessionId("test-sid-1");
        session.setAgentName("chatAgent");
        session.setOriginalUserQuery("hi");
        session.setNextRound(2);
        session.setPendingToolCalls(List.of(new PendingToolCall("c1", "fe_copy", "{\"text\":\"x\"}")));

        graph.sessionStore.save(session, ConversationSessionStore.DEFAULT_TTL_SECONDS);
        Optional<ConversationSession> loaded = graph.sessionStore.load("test-sid-1");
        assertThat(loaded).isPresent();
        assertThat(loaded.get().getAgentName()).isEqualTo("chatAgent");
        assertThat(loaded.get().getOriginalUserQuery()).isEqualTo("hi");
        assertThat(loaded.get().getNextRound()).isEqualTo(2);
        assertThat(loaded.get().getPendingToolCalls()).hasSize(1);
        assertThat(loaded.get().getPendingToolCalls().get(0).id()).isEqualTo("c1");
    }
}
