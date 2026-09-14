package com.yangyun.llmai.ai.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
@EnableConfigurationProperties({AgentConfigProperties.class, ModelProviderProperties.class})
public class AgentConfig {

    private final AgentConfigProperties properties;
    private final ModelProviderProperties providerProperties;

    public AgentConfig(AgentConfigProperties properties, ModelProviderProperties providerProperties) {
        this.properties = properties;
        this.providerProperties = providerProperties;
    }

    @PostConstruct
    public void logConfig() {
        log.info("=== AgentConfigProperties 加载完成 ===");
        log.info("全局 baseUrl={}, model={}, temperature={}, maxTokens={}",
                properties.getBaseUrl(), properties.getDefaultModel(),
                properties.getDefaultTemperature(), properties.getDefaultMaxTokens());
        log.info("agents.size={}, agents.keys={}",
                properties.getAgents().size(), properties.getAgents().keySet());
        properties.getAgents().forEach((k, v) ->
                log.info("agent[{}]: model={}, baseUrl={},apikey={}, temperature={}, memoryEnabled={}",
                        k, v.getModel(), v.getBaseUrl(),v.getApiKey(), v.getTemperature(), properties.isMemoryEnabled()));
        log.info("modelProviders.size={}, modelProviders.keys={}",
                providerProperties.getModelProviders().size(), providerProperties.getModelProviders().keySet());
    }
}

