package com.yangyun.app.config.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.Map;

@Setter
@Getter
@ConfigurationProperties(prefix = "llm")
public class AgentConfigProperties {

    private String baseUrl = "https://apihub.agnes-ai.com/v1";
    private String apiKey = "";
    private String defaultModel = "agnes-2.0-flash";
    private double defaultTemperature = 0.1;
    private int defaultMaxTokens = 4096;
    private boolean memoryEnabled = true;
    private int memoryMaxRounds = 10;

    private Map<String, AgentInstance> agents = new HashMap<>();

    public AgentInstance resolveAgentConfig(String beanName) {
        return agents.get(beanName);
    }

    @Setter
    @Getter
    public static class AgentInstance {
        private String baseUrl;
        private String apiKey;
        private String model;
        private Double temperature;
        private Integer maxTokens;
        private Boolean memoryEnabled;
    }
}
