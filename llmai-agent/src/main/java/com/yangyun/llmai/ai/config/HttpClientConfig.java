package com.yangyun.llmai.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmHttpClient;
import com.yangyun.llmai.ai.client.http.JdkLlmHttpClient;
import com.yangyun.llmai.ai.client.http.OkHttpLlmHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * LLM HTTP 客户端可撤换配置：
 * 通过 llm.http.client-type=jdk|okhttp 选择底层实现，默认 jdk。
 */
@Slf4j
@Configuration
public class HttpClientConfig {

    @Bean
    @Primary
    public LlmHttpClient llmHttpClient(AgentConfigProperties props, ObjectMapper objectMapper) {
        String type = props.getHttpClientType() == null ? "jdk" : props.getHttpClientType().toLowerCase();
        log.info("=== LLM HTTP 客户端模式: {} ===", type);
        return switch (type) {
            case "okhttp" -> new OkHttpLlmHttpClient(objectMapper);
            case "jdk" -> new JdkLlmHttpClient(objectMapper);
            default -> throw new IllegalArgumentException("不支持的 http client 类型: " + type);
        };
    }
}
