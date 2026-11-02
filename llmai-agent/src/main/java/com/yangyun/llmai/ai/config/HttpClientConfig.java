package com.yangyun.llmai.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmHttpClient;
import com.yangyun.llmai.ai.client.ModelStreamCapability;
import com.yangyun.llmai.ai.client.http.JdkLlmHttpClient;
import com.yangyun.llmai.ai.client.http.OkHttpLlmHttpClient;
import okhttp3.OkHttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * LLM HTTP 客户端可撤换配置：
 * 通过 llm.http.client-type=jdk|okhttp 选择底层实现，默认 jdk。
 * 新增：流式能力探测、自动降级、增量工具解析集成。
 */
@Configuration
//  (临时禁用 Lombok，手动声明 log)
public class HttpClientConfig {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(HttpClientConfig.class);

    @Bean
    public ModelStreamCapability modelStreamCapability(OkHttpClient sharedClient, AgentConfigProperties props) {
        return new ModelStreamCapability(sharedClient, props);
    }

    @Bean
    public OkHttpClient sharedOkHttpClient(AgentConfigProperties props) {
        long connectTimeout = props.getHttp() != null ? props.getHttp().getConnectTimeoutSeconds() : 15;
        long readTimeout = props.getHttp() != null ? props.getHttp().getReadTimeoutSeconds() : 60;
        long writeTimeout = props.getHttp() != null ? props.getHttp().getWriteTimeoutSeconds() : 30;

        return new OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(connectTimeout))
                .readTimeout(readTimeout, java.util.concurrent.TimeUnit.SECONDS)
                .writeTimeout(writeTimeout, java.util.concurrent.TimeUnit.SECONDS)
                .connectionPool(new okhttp3.ConnectionPool(20, 5, java.util.concurrent.TimeUnit.MINUTES))
                .dns(hostname -> {
                    try {
                        return java.util.Arrays.asList(java.net.InetAddress.getAllByName(hostname));
                    } catch (java.net.UnknownHostException e) {
                        throw new RuntimeException(e);
                    }
                })
                .protocols(java.util.List.of(
                        okhttp3.Protocol.HTTP_2,
                        okhttp3.Protocol.HTTP_1_1))
                .build();
    }

    @Bean
    @Primary
    public LlmHttpClient llmHttpClient(AgentConfigProperties props, ObjectMapper objectMapper,
                                       OkHttpClient sharedClient, ModelStreamCapability streamCapability) {
        String type = props.getHttpClientType() == null ? "jdk" : props.getHttpClientType().toLowerCase();
        log.info("=== LLM HTTP 客户端模式: {} 超时: 连接{}s 读{}s 写{}s 流式={} ===", type,
                props.getHttp().getConnectTimeoutSeconds(), props.getHttp().getReadTimeoutSeconds(),
                props.getHttp().getWriteTimeoutSeconds(),
                props.getStream() != null && props.getStream().isEnabled() ? "开启" : "关闭");
        return switch (type) {
            case "okhttp" -> new OkHttpLlmHttpClient(objectMapper, streamCapability, props);
            case "jdk" -> new JdkLlmHttpClient(objectMapper, streamCapability, props);
            default -> throw new IllegalArgumentException("不支持的 http client 类型: " + type);
        };
    }
}