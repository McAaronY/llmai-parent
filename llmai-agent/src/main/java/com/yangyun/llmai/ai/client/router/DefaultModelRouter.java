package com.yangyun.llmai.ai.client.router;

import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.ModelProvider;
import com.yangyun.llmai.ai.config.ModelProviderRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * 默认模型路由：
 * <ol>
 *   <li>优先按模型供应商（{@code llm.model-providers.<provider>}）选择；</li>
 *   <li>找不到 provider 时兼容旧配置（{@code llm.agents.<key>}）；</li>
 *   <li>两者都没有时退回全局默认模型。</li>
 * </ol>
 *
 * <p>失败时按全局 fallbackModels 列表顺序切换备用模型。</p>
 */
@Component("networkRouter")
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class DefaultModelRouter implements ModelRouter {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DefaultModelRouter.class);

    private final AgentConfigProperties props;
    private final ModelProviderRegistry providerRegistry;

    public DefaultModelRouter(AgentConfigProperties props, ModelProviderRegistry providerRegistry) {
        this.props = props;
        this.providerRegistry = providerRegistry;
    }

    @Override
    public ResolvedConfig select(String agentKey) {
        Optional<ModelProvider> provider = providerRegistry.find(agentKey);
        if (provider.isPresent() && isProviderConfigured(agentKey)) {
            log.debug("🧭 模型路由命中 provider: key={}", agentKey);
            return providerRegistry.toResolvedConfig(provider.get());
        }

        if (agentKey != null) {
            AgentConfigProperties.AgentInstance instance = props.resolveAgentConfig(agentKey);
            if (instance != null) {
                log.debug("🧭 模型路由兼容旧 agent 配置: key={}", agentKey);
                return selectFromLegacyAgent(instance);
            }
        }
        return providerRegistry.resolve(providerRegistry.defaultProviderName());
    }

    @Override
    public ResolvedConfig nextFallback(ResolvedConfig current, Exception e) {
        List<String> fallbacks = props.getFallbackModels();
        if (fallbacks == null || fallbacks.isEmpty()) return null;

        int idx = fallbacks.indexOf(current.model());
        if (idx >= 0 && idx + 1 < fallbacks.size()) {
            return new ResolvedConfig(current.baseUrl(), current.apiKey(),
                    fallbacks.get(idx + 1), current.temperature(), current.maxTokens(), current.memoryEnabled());
        }
        return null;
    }

    private ResolvedConfig selectFromLegacyAgent(AgentConfigProperties.AgentInstance instance) {
        String baseUrl = notBlank(instance.getBaseUrl()) ? instance.getBaseUrl() : props.getBaseUrl();
        String apiKey = notBlank(instance.getApiKey()) ? instance.getApiKey() : props.getApiKey();
        String model = notBlank(instance.getModel()) ? instance.getModel() : props.getDefaultModel();
        double temperature = instance.getTemperature() == null ? props.getDefaultTemperature() : instance.getTemperature();
        int maxTokens = instance.getMaxTokens() == null ? props.getDefaultMaxTokens() : instance.getMaxTokens();
        boolean memoryEnabled = instance.getMemoryEnabled() == null ? props.isMemoryEnabled() : instance.getMemoryEnabled();
        return new ResolvedConfig(baseUrl, apiKey, model, temperature, maxTokens, memoryEnabled);
    }

    private boolean isProviderConfigured(String agentKey) {
        return agentKey != null && !agentKey.isBlank() && providerRegistry.contains(agentKey);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
