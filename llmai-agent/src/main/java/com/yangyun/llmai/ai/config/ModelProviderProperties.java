package com.yangyun.llmai.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.Map;

/**
 * 绑定 {@code llm.model-providers.<name>.*} 配置。
 *
 * <p>与 {@link AgentConfigProperties} 共用 {@code llm} 前缀，但只负责模型供应商列表；
 * Agent 本身的描述、工具、路由示例仍然留在 {@code llm.agents} 下。</p>
 */
@ConfigurationProperties(prefix = "llm")
public class ModelProviderProperties {

    /** 模型供应商：providerName -> providerConfig */
    private Map<String, ModelProvider> modelProviders = new HashMap<>();

    // ==================== 手动 getter/setter ====================

    public Map<String, ModelProvider> getModelProviders() { return modelProviders; }
    public void setModelProviders(Map<String, ModelProvider> modelProviders) { this.modelProviders = modelProviders; }

}

