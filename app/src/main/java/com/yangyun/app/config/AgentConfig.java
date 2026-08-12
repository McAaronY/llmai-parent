package com.yangyun.app.config;

import com.yangyun.app.config.properties.AgentConfigProperties;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
@EnableConfigurationProperties(AgentConfigProperties.class)
public class AgentConfig {

    private final AgentConfigProperties properties;

    public AgentConfig(AgentConfigProperties properties) {
        this.properties = properties;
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
                log.info("agent[{}]: model={}, baseUrl={}, temperature={}, memoryEnabled={}",
                        k, v.getModel(), v.getBaseUrl(), v.getTemperature(), properties.isMemoryEnabled()));
    }
}

