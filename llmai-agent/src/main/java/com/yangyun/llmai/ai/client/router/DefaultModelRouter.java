package com.yangyun.llmai.ai.client.router;

import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 默认模型路由：全局配置 + 按 agentKey（llm.agents.<key>）覆盖，
 * 失败时按 fallbackModels 列表顺序切换备用模型。
 */
@Component("networkRouter")
@Slf4j
public class DefaultModelRouter implements ModelRouter {

    private final AgentConfigProperties props;

    public DefaultModelRouter(AgentConfigProperties props) {
        this.props = props;
    }

    @Override
    public ResolvedConfig select(String agentKey) {
        String baseUrl = props.getBaseUrl();
        String apiKey = props.getApiKey();
        String model = props.getDefaultModel();
        double temperature = props.getDefaultTemperature();
        int maxTokens = props.getDefaultMaxTokens();
        boolean memoryEnabled = props.isMemoryEnabled();

        if (agentKey != null) {
            AgentConfigProperties.AgentInstance instance = props.resolveAgentConfig(agentKey);
            if (instance != null) {
                if (notBlank(instance.getBaseUrl())) baseUrl = instance.getBaseUrl();
                if (notBlank(instance.getApiKey())) apiKey = instance.getApiKey();
                if (notBlank(instance.getModel())) model = instance.getModel();
                if (instance.getTemperature() != null) temperature = instance.getTemperature();
                if (instance.getMaxTokens() != null) maxTokens = instance.getMaxTokens();
                if (instance.getMemoryEnabled() != null) memoryEnabled = instance.getMemoryEnabled();
            }
        }
        return new ResolvedConfig(baseUrl, apiKey, model, temperature, maxTokens, memoryEnabled);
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

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
