package com.yangyun.app.controller;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.client.router.DefaultModelRouter;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.ModelProvider;
import com.yangyun.llmai.ai.config.ModelProviderProperties;
import com.yangyun.llmai.ai.config.ModelProviderRegistry;
import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("LLM 模型供应商后台接口")
class LlmAdminControllerTest {

    private AgentRegistry agentRegistry;
    private AgentConfigProperties props;
    private ModelProviderRegistry providerRegistry;
    private LlmAdminController controller;

    @BeforeEach
    void setUp() {
        agentRegistry = new AgentRegistry();
        agentRegistry.registerOrReplace(Agent.builder("chatAgent")
                .description("通用对话")
                .memoryEnabled(true)
                .build());

        props = new AgentConfigProperties();
        props.setBaseUrl("https://global.example.com/v1");
        props.setApiKey("global-secret");
        props.setDefaultModel("global-model");
        props.setMemoryStore("memory");
        props.setMemoryTtlSeconds(604800L);
        props.setHttpClientType("jdk");

        providerRegistry = new ModelProviderRegistry(
                props,
                new ModelProviderProperties(),
                new SemanticMemoryProperties());
        controller = new LlmAdminController(
                agentRegistry,
                new DefaultModelRouter(props, providerRegistry),
                providerRegistry,
                props);
    }

    @Test
    @DisplayName("providers 返回模型供应商列表而不是 Agent 列表")
    void providersReturnsModelProviders() {
        Result<List<Map<String, Object>>> result = controller.providers();

        assertThat(result.getCode()).isEqualTo(200);
        assertThat(result.getData())
                .extracting(row -> row.get("name"))
                .containsExactly("default");
        assertThat(result.getData().getFirst())
                .containsEntry("apiKeyConfigured", true)
                .doesNotContainValue("global-secret");
    }

    @Test
    @DisplayName("新增 provider 后列表包含 provider，current 仍按 Agent 显示当前供应商")
    void addProviderThenCurrentShowsAgentProviders() {
        ModelProvider request = new ModelProvider();
        request.setName("aliyun");
        request.setBaseUrl("https://ws-mvkscjtwi3tbgq2i.cn-beijing.maas.aliyuncs.com/compatible-mode/v1");
        request.setApiKey("aliyun-secret");
        request.setDefaultModel("qwen3.8-flash");
        request.setDefaultTemperature(0.1);
        request.setDefaultMaxTokens(4096);
        request.setMemoryEnabled(true);
        request.setMemoryMaxRounds(10);
        request.setMemoryStore("memory");
        request.setMemoryTtlSeconds(604800L);
        request.setHttpClientType("okhttp");
        SemanticMemoryProperties semantic = new SemanticMemoryProperties();
        semantic.setEnabled(true);
        semantic.setMaxHistoryChars(4000);
        request.setSemanticMemory(semantic);

        controller.addProvider(request);

        assertThat(controller.providers().getData())
                .extracting(row -> row.get("name"))
                .containsExactly("aliyun", "default");

        Map<String, Object> current = currentAgent("chatAgent");
        assertThat(current)
                .containsEntry("agentName", "chatAgent")
                .containsEntry("providerName", "default")
                .containsEntry("modelSource", "global-default");
    }

    @Test
    @DisplayName("Agent 切换模型供应商后 current 显示目标 provider 和实际模型")
    void switchAgentChangesCurrentProvider() {
        ModelProvider request = new ModelProvider();
        request.setName("aliyun");
        request.setBaseUrl("https://ws-mvkscjtwi3tbgq2i.cn-beijing.maas.aliyuncs.com/compatible-mode/v1");
        request.setApiKey("aliyun-secret");
        request.setDefaultModel("qwen3.8-flash");
        request.setDefaultTemperature(0.1);
        request.setDefaultMaxTokens(4096);
        request.setMemoryEnabled(true);
        request.setMemoryMaxRounds(10);
        request.setMemoryStore("memory");
        request.setMemoryTtlSeconds(604800L);
        request.setHttpClientType("okhttp");
        controller.addProvider(request);

        Result<Map<String, Object>> switched = controller.switchAgentProvider(
                new LlmAdminController.SwitchAgentProviderRequest("chatAgent", "aliyun"));

        assertThat(switched.getCode()).isEqualTo(200);
        Map<String, Object> current = currentAgent("chatAgent");
        assertThat(current)
                .containsEntry("providerName", "aliyun")
                .containsEntry("model", "qwen3.8-flash")
                .containsEntry("modelSource", "provider")
                .containsEntry("baseUrl", "https://ws-mvkscjtwi3tbgq2i.cn-beijing.maas.aliyuncs.com/compatible-mode/v1")
                .containsEntry("httpClientType", "okhttp");
    }

    @Test
    @DisplayName("切换到不存在的 provider 返回 404")
    void switchMissingProviderFails() {
        assertThatThrownBy(() -> controller.switchAgentProvider(
                new LlmAdminController.SwitchAgentProviderRequest("chatAgent", "missing")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("missing");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> currentAgent(String agentName) {
        Map<String, Object> data = controller.current().getData();
        List<Map<String, Object>> agents = (List<Map<String, Object>>) data.get("agents");
        return agents.stream().filter(row -> agentName.equals(row.get("agentName"))).findFirst().orElseThrow();
    }
}
