package com.yangyun.llmai.ai.flow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.client.ModelNames;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 对外口径测试（需求：不能把真实的模型名称告诉用户，统一叫「YYL 模型」）。
 *
 * <p>三件事各管一段，缺一不可：</p>
 * <ol>
 *   <li>HTTP 响应里的 {@code model} / 调用明细 / subAgent 列表 —— 全部换成「YYL 模型」；</li>
 *   <li>响应里不能带内部中间态（{@code pauseState} 里含 apiKey / baseUrl / 完整内部消息）；</li>
 *   <li>提示词里写死身份约束，避免模型自己在正文里报出真名（前两条只管字段）。</li>
 * </ol>
 */
@DisplayName("模型名对外脱敏：真实模型名与内部配置不得出现在给用户的响应里")
class ModelVisibilityTest {

    private static final String REAL_CHAT_MODEL = "real-secret-chat-model-9000";
    private static final String REAL_ROUTER_MODEL = "real-secret-router-model-1";
    private static final String REAL_API_KEY = "sk-super-secret-api-key";
    private static final String REAL_BASE_URL = "https://secret-upstream.example.com/v1";

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = TestGraph.create();
        // 把「真实配置」设成一眼能认出来的字符串，方便断言它们没有漏进响应
        graph.props.setDefaultModel(REAL_CHAT_MODEL);
        graph.props.setApiKey(REAL_API_KEY);
        graph.props.setBaseUrl(REAL_BASE_URL);
        // default provider 在 TestGraph 构造时就从全局配置拷贝了一份，改了 props 必须同步它
        var defaultProvider = graph.providerRegistry.defaultProvider();
        defaultProvider.setDefaultModel(REAL_CHAT_MODEL);
        defaultProvider.setApiKey(REAL_API_KEY);
        defaultProvider.setBaseUrl(REAL_BASE_URL);

        var routerInstance = new AgentConfigProperties.AgentInstance();
        routerInstance.setModel(REAL_ROUTER_MODEL);
        routerInstance.setTemperature(0.0);
        graph.props.getAgents().put("routerAgent", routerInstance);

        graph.registry.register(Agent.builder("chatAgent")
                .description("通用对话助手").systemPrompt("你是助手")
                .memoryEnabled(true).build());
    }

    @Test
    @DisplayName("普通问答：model / 调用明细 / subAgent 都只出现「YYL 模型」")
    void plainAnswerMasksModelEverywhere() throws Exception {
        scriptIntentThenAnswer();

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("北京今天天气怎么样");

        assertThat(answer.answer()).isEqualTo("北京今天晴。");
        assertThat(answer.model()).isEqualTo(ModelNames.PUBLIC_MODEL);
        assertThat(answer.calls()).isNotEmpty();
        assertThat(answer.calls()).allSatisfy(call ->
                assertThat(call.result().model()).isIn(null, ModelNames.PUBLIC_MODEL));
        // subAgent 里的 calls 也要脱敏
        for (var sub : answer.subAgent()) {
            for (var call : sub.calls()) {
                assertThat(call.result().model()).isIn(null, ModelNames.PUBLIC_MODEL);
            }
        }

        // 整体 JSON（等价于 HTTP 响应体）里不能出现任何真实模型名
        String json = new ObjectMapper().writeValueAsString(answer);
        assertThat(json).doesNotContain(REAL_CHAT_MODEL).doesNotContain(REAL_ROUTER_MODEL);
        assertThat(json).doesNotContain("realModel").doesNotContain("real_model");
        // 但服端内部（会话历史落库的 model_real 列）仍然拿得到真名
        assertThat(answer.realModel()).isEqualTo(REAL_CHAT_MODEL);
    }

    @Test
    @DisplayName("FRONTEND 工具暂停：响应里不再带 pauseState（apiKey / baseUrl / 内部消息不外泄）")
    void pausedAnswerCarriesNoInternalState() throws Exception {
        graph.toolFactory.registerDynamic("fe_copy", "前端复制", "{\"type\":\"object\"}",
                List.of("chatAgent"), false, ToolExecutor.FRONTEND, args -> "should-never-run");
        graph.registry.registerOrReplace(Agent.builder("chatAgent")
                .description("通用对话助手").systemPrompt("你是助手").tool("fe_copy").build());
        // 新流程：chatAgent(plan) -> chatAgent(执行并暂停)
        graph.http.script(
                """
                {"direct":null,"plan":[{"intent":"复制文本","targetAgent":"chatAgent","toolHint":"fe_copy","confidence":0.95}]}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_1","type":"function",
                  "function":{"name":"fe_copy","arguments":"{\\"text\\":\\"hello\\"}"}}]}}],
                 "usage":{"prompt_tokens":30,"completion_tokens":5,"total_tokens":35}}
                """);

        AiConversationService.ConversationAnswer answer =
                graph.conversationService.ask("把 hello 复制到剪贴板");

        // 功能没坏：暂停态与会话 ID 照常给前端
        assertThat(answer.sessionId()).isNotBlank();
        assertThat(answer.pendingToolCalls()).hasSize(1);
        // 中间态不外泄：Redis 里那份仍然完整（否则恢复不了），但响应里必须干净
        assertThat(answer.calls()).allSatisfy(call -> assertThat(call.result().isPaused()).isFalse());
        assertThat(graph.sessionStore.load(answer.sessionId())).isPresent();

        String json = new ObjectMapper().writeValueAsString(answer);
        assertThat(json)
                .doesNotContain(REAL_API_KEY)
                .doesNotContain(REAL_BASE_URL)
                .doesNotContain(REAL_CHAT_MODEL)
                .doesNotContain(REAL_ROUTER_MODEL);
    }

    @Test
    @DisplayName("恢复会话（工具回喂）后的回答同样脱敏")
    void resumeAnswerIsMasked() throws Exception {
        graph.toolFactory.registerDynamic("fe_copy", "前端复制", "{\"type\":\"object\"}",
                List.of("chatAgent"), false, ToolExecutor.FRONTEND, args -> "should-never-run");
        graph.registry.registerOrReplace(Agent.builder("chatAgent")
                .description("通用对话助手").systemPrompt("你是助手").tool("fe_copy").build());
        // 新流程：chatAgent(plan) -> chatAgent(执行并暂停) -> resume -> chatAgent(继续并汇总)
        graph.http.script(
                """
                {"direct":null,"plan":[{"intent":"复制文本","targetAgent":"chatAgent","toolHint":"fe_copy","confidence":0.95}]}
                """,
                """
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                  "content":null,"tool_calls":[{"id":"cfe_1","type":"function",
                  "function":{"name":"fe_copy","arguments":"{\\"text\\":\\"hello\\"}"}}]}}],
                 "usage":{"prompt_tokens":30,"completion_tokens":5,"total_tokens":35}}
                """,
                // resume 调用 continueToolLoop，继续工具循环
                """
                {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                  "content":"已经帮你复制好了。"}}],
                 "usage":{"prompt_tokens":40,"completion_tokens":6,"total_tokens":46}}
                """);

        AiConversationService.ConversationAnswer paused =
                graph.conversationService.ask("把 hello 复制到剪贴板");
        AiConversationService.ConversationAnswer resumed =
                graph.conversationService.resume(paused.sessionId(), "cfe_1", "ok");

        assertThat(resumed.answer()).contains("已经帮你复制好了");
        assertThat(resumed.model()).isEqualTo(ModelNames.PUBLIC_MODEL);
        String json = new ObjectMapper().writeValueAsString(resumed);
        assertThat(json).doesNotContain(REAL_API_KEY).doesNotContain(REAL_CHAT_MODEL);
    }

    @Test
    @DisplayName("提交给模型的 system 提示词带身份约束（防模型自己报出真名）")
    void systemPromptCarriesIdentityGuard() {
        scriptIntentThenAnswer();

        graph.conversationService.ask("北京今天天气怎么样");

        // 最后一次请求 = chatAgent(summarize) 的请求
        JsonNode body = graph.http.lastRequest();
        String system = "";
        for (JsonNode message : body.get("messages")) {
            if ("system".equals(message.path("role").asText())) {
                system = message.path("content").asText();
            }
        }
        assertThat(system).contains("YYL 模型").contains("禁止");
        assertThat(system).doesNotContain(REAL_CHAT_MODEL);
    }

    @Test
    @DisplayName("ModelNames.mask：没拿到模型时不编假名，拿到才统一改名")
    void maskKeepsEmptyAsIs() {
        assertThat(ModelNames.mask(null)).isNull();
        assertThat(ModelNames.mask("  ")).isEqualTo("  ");
        assertThat(ModelNames.mask("qwen-max")).isEqualTo(ModelNames.PUBLIC_MODEL);
        assertThat(ModelNames.PUBLIC_MODEL).isEqualTo("YYL 模型");
    }

    // ==================== 辅助 ====================

    private void scriptIntentThenAnswer() {
        // 新流程：chatAgent(plan) 直接返回 direct
        graph.http.script(
                """
                {"direct":"北京今天晴。","plan":[]}
                """);
    }
}