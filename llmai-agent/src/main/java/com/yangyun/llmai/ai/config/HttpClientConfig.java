package com.yangyun.llmai.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmHttpClient;
import com.yangyun.llmai.ai.client.http.JdkLlmHttpClient;
import com.yangyun.llmai.ai.client.http.OkHttpLlmHttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * LLM HTTP 客户端可撤换配置：
 * 通过 llm.http.client-type=jdk|okhttp 选择底层实现，默认 jdk。
 */
@Configuration
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class HttpClientConfig {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(HttpClientConfig.class);

    @Bean
    @Primary
    public LlmHttpClient llmHttpClient(AgentConfigProperties props, ObjectMapper objectMapper) {
        String type = props.getHttpClientType() == null ? "jdk" : props.getHttpClientType().toLowerCase();
        log.info("=== LLM HTTP 客户端模式: {} 超时: 连接{}s 读{}s 写{}s ===", type,
                props.getHttp().getConnectTimeoutSeconds(), props.getHttp().getReadTimeoutSeconds(),
                props.getHttp().getWriteTimeoutSeconds());
        return switch (type) {
            case "okhttp" -> new OkHttpLlmHttpClient(objectMapper,
                    props.getHttp().getConnectTimeoutSeconds(), props.getHttp().getReadTimeoutSeconds(),
                    props.getHttp().getWriteTimeoutSeconds());
            case "jdk" -> new JdkLlmHttpClient(objectMapper);
            default -> throw new IllegalArgumentException("不支持的 http client 类型: " + type);
        };
    }
}
