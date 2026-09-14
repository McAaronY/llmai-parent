package com.yangyun.app.controller;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentBuilder;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.client.router.ModelRouter;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.ModelProvider;
import com.yangyun.llmai.ai.config.ModelProviderRegistry;
import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LLM 模型供应商管理后台接口。
 *
 * <p>这里的 provider 是模型供应商配置，不是 Agent 列表；Agent 通过切换 provider 改变
 * 当前使用的模型供应商。当前接口只展示 Agent 正在使用的 provider 与解析后的模型参数。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/llm")
@RequiredArgsConstructor
@Tag(name = "LLM 模型供应商管理", description = "模型供应商列表 / 新增模型供应商 / 查看 Agent 当前供应商 / Agent 切换供应商（需 ADMIN）")
public class LlmAdminController {

    private final AgentRegistry agentRegistry;
    private final ModelRouter modelRouter;
    private final ModelProviderRegistry providerRegistry;
    private final AgentConfigProperties agentConfigProperties;

    /**
     * 查看所有已注册 Agent 当前使用的模型供应商与模型参数。
     */
    @GetMapping("/current")
    @Operation(summary = "查看当前 Agent 正在使用的模型供应商",
               description = "返回当前进程内所有 Agent 的 modelKey、provider、实际 baseUrl/model/temperature/maxTokens，" +
                             "并标记模型来源：provider、legacy-agent-config 或 global-default。")
    public Result<Map<String, Object>> current() {
        List<Map<String, Object>> agents = new ArrayList<>();
        for (Agent agent : agentRegistry.list()) {
            agents.add(currentAgentView(agent));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("agentCount", agents.size());
        data.put("defaultProvider", providerRegistry.defaultProviderName());
        data.put("agents", agents);
        return Resp.ok(data);
    }

    /**
     * 获取所有可用模型供应商。
     *
     * <p>列表来自 {@code llm.model-providers} 和后台运行时新增的 provider，
     * 不包含 {@code llm.agents} 的 Agent 清单。</p>
     */
    @GetMapping("/providers")
    @Operation(summary = "查询模型供应商列表",
               description = "返回系统中所有可用的模型供应商配置（apiKey 默认脱敏），不是 Agent 列表。")
    public Result<List<Map<String, Object>>> providers() {
        List<Map<String, Object>> rows = providerRegistry.list().stream()
                .map(this::providerView)
                .toList();
        return Resp.ok(rows);
    }

    /**
     * 查询单个模型供应商。
     */
    @GetMapping("/providers/{providerName}")
    @Operation(summary = "查询单个模型供应商",
               description = "按 providerName 查询模型供应商配置；apiKey 默认脱敏。")
    public Result<Map<String, Object>> provider(@PathVariable String providerName) {
        ModelProvider provider = providerRegistry.find(providerName)
                .orElseThrow(() -> new BusinessException(404, "模型供应商不存在: " + providerName));
        return Resp.ok(providerView(provider));
    }

    /**
     * 新增或覆盖一个模型供应商。
     */
    @PostMapping("/providers")
    @Operation(summary = "新增/覆盖模型供应商",
               description = "按请求体中的 name 写入内存注册中心；字段留空时继承全局 llm.* 默认值。" +
                             "重启后如需保留，请同步到 llm.model-providers.<name>。")
    public Result<Map<String, Object>> addProvider(@RequestBody ModelProvider request) {
        if (request == null || request.getName() == null || request.getName().isBlank()) {
            throw BusinessException.badRequest("模型供应商 name 不能为空");
        }
        ModelProvider saved;
        try {
            saved = providerRegistry.upsert(request.getName(), request);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(400, e.getMessage());
        }
        return Resp.ok(providerView(saved));
    }

    /**
     * Agent 切换模型供应商。
     */
    @PostMapping("/switch")
    @Operation(summary = "Agent 切换模型供应商",
               description = "将指定 Agent 的模型路由键切换到目标 providerName；切换后该 Agent 的下一次对话使用目标模型供应商。")
    public Result<Map<String, Object>> switchAgentProvider(@RequestBody SwitchAgentProviderRequest req) {
        if (req == null || req.agentName() == null || req.agentName().isBlank()) {
            throw BusinessException.badRequest("agentName 不能为空");
        }
        if (req.providerName() == null || req.providerName().isBlank()) {
            throw BusinessException.badRequest("providerName 不能为空");
        }
        Agent agent = agentRegistry.get(req.agentName())
                .orElseThrow(() -> new BusinessException(404, "Agent 不存在: " + req.agentName()));
        if (!providerRegistry.contains(req.providerName())) {
            throw new BusinessException(404, "模型供应商不存在: " + req.providerName());
        }

        Agent switched = AgentBuilder.from(agent)
                .configKey(req.providerName().trim())
                .build();
        agentRegistry.registerOrReplace(switched);
        log.info("🧭 Agent[{}] 已从 provider {} 切换到 {}", agent.getName(), agent.getConfigKey(), req.providerName());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("agentName", switched.getName());
        data.put("oldProvider", agent.getConfigKey());
        data.put("newProvider", switched.getConfigKey());
        data.put("current", currentAgentView(switched));
        return Resp.ok(data);
    }

    private Map<String, Object> currentAgentView(Agent agent) {
        String requestedKey = agent.getConfigKey();
        boolean providerConfigured = providerRegistry.contains(requestedKey);
        boolean legacyAgentConfigured = agentConfigProperties.getAgents().containsKey(requestedKey);
        ModelProvider activeProvider = providerConfigured
                ? providerRegistry.find(requestedKey).orElse(providerRegistry.defaultProvider())
                : providerRegistry.defaultProvider();
        ResolvedConfig config = modelRouter.select(requestedKey);

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("agentName", agent.getName());
        row.put("description", agent.getDescription());
        row.put("modelKey", requestedKey);
        row.put("providerName", activeProvider.getName());
        row.put("providerConfigured", providerConfigured);
        row.put("modelSource", providerConfigured ? "provider" : legacyAgentConfigured ? "legacy-agent" : "global-default");
        row.put("baseUrl", config.baseUrl());
        row.put("model", config.model());
        row.put("temperature", config.temperature());
        row.put("maxTokens", config.maxTokens());
        row.put("memoryEnabled", config.memoryEnabled());
        row.put("memoryMaxRounds", activeProvider.getMemoryMaxRounds());
        row.put("memoryStore", activeProvider.getMemoryStore());
        row.put("memoryTtlSeconds", activeProvider.getMemoryTtlSeconds());
        row.put("httpClientType", activeProvider.getHttpClientType());
        row.put("apiKey", maskApiKey(config.apiKey()));
        row.put("provider", providerView(activeProvider));
        return row;
    }

    private Map<String, Object> providerView(ModelProvider provider) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("name", provider.getName());
        row.put("baseUrl", provider.getBaseUrl());
        row.put("apiKey", maskApiKey(provider.getApiKey()));
        row.put("apiKeyConfigured", provider.getApiKey() != null && !provider.getApiKey().isBlank());
        row.put("defaultModel", provider.getDefaultModel());
        row.put("defaultTemperature", provider.getDefaultTemperature());
        row.put("defaultMaxTokens", provider.getDefaultMaxTokens());
        row.put("memoryEnabled", provider.getMemoryEnabled());
        row.put("memoryMaxRounds", provider.getMemoryMaxRounds());
        row.put("memoryStore", provider.getMemoryStore());
        row.put("memoryTtlSeconds", provider.getMemoryTtlSeconds());
        row.put("fallbackModels", provider.getFallbackModels() == null ? List.of() : List.copyOf(provider.getFallbackModels()));
        row.put("semanticMemory", semanticMemoryView(provider.getSemanticMemory()));
        row.put("httpClientType", provider.getHttpClientType());
        return row;
    }

    private Map<String, Object> semanticMemoryView(SemanticMemoryProperties semantic) {
        Map<String, Object> row = new LinkedHashMap<>();
        if (semantic == null) {
            return row;
        }
        row.put("enabled", semantic.isEnabled());
        row.put("asyncEnabled", semantic.isAsyncEnabled());
        row.put("maxFacts", semantic.getMaxFacts());
        row.put("maxChars", semantic.getMaxChars());
        row.put("maxSummaryChars", semantic.getMaxSummaryChars());
        row.put("maxTurns", semantic.getMaxTurns());
        row.put("maxHistoryFacts", semantic.getMaxHistoryFacts());
        row.put("maxHistoryChars", semantic.getMaxHistoryChars());
        row.put("asyncConfigKey", semantic.getAsyncConfigKey());
        return row;
    }

    private static String maskApiKey(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            return "";
        }
        String trimmed = apiKey.trim();
        if (trimmed.length() <= 8) {
            return "****";
        }
        return trimmed.substring(0, 3) + "****" + trimmed.substring(trimmed.length() - 3);
    }

    public record SwitchAgentProviderRequest(String agentName, String providerName) {}
}
