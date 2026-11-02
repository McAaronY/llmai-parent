package com.yangyun.llmai.ai.client;

import com.yangyun.llmai.ai.config.AgentConfigProperties;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 模型/端点流式能力探测与缓存。
 *
 * <p>启动时或首次请求时探测：发送 {@code stream: true} 请求，
 * 检查响应 {@code Content-Type: text/event-stream}。
 * 结果缓存（默认 TTL 1h），避免重复探测。
 */
@Component
public class ModelStreamCapability {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ModelStreamCapability.class);

    /** 探测结果缓存：modelKey -> {supported, timestamp} */
    private final Map<String, CapabilityEntry> cache = new ConcurrentHashMap<>();

    /** 缓存 TTL（毫秒），默认 1 小时 */
    private final long ttlMs;

    /** 用于探测的 HTTP 客户端（复用主客户端的连接池/配置） */
    private final OkHttpClient probeClient;

    private final AgentConfigProperties props;

    public ModelStreamCapability(OkHttpClient sharedClient, AgentConfigProperties props) {
        this.props = props;
        this.ttlMs = Duration.ofHours(1).toMillis();

        // 探测客户端：复用主连接池，但缩短超时
        this.probeClient = sharedClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .readTimeout(Duration.ofSeconds(10))
                .writeTimeout(Duration.ofSeconds(5))
                .build();

        log.info("模型流式能力探测器就绪: TTL={}ms", ttlMs);
    }

    /**
     * 判断模型/端点是否支持流式。
     * <ul>
     *   <li>配置显式指定 true/false → 直接返回</li>
     *   <li>auto（默认） → 缓存中有则返回，无则发起探测</li>
     * </ul>
     */
    public boolean isStreamSupported(String modelKey, String baseUrl, String apiKey) {
        // 1. 显式配置优先：检查 agents 中对应的 stream 配置
        AgentConfigProperties.AgentInstance agentCfg = props.resolveAgentConfig(modelKey);
        if (agentCfg != null && agentCfg.getStream() != null) {
            boolean configured = agentCfg.getStream();
            log.debug("模型 {} 流式能力来自显式配置: {}", modelKey, configured);
            return configured;
        }

        // 2. 缓存命中
        CapabilityEntry entry = cache.get(modelKey);
        long now = System.currentTimeMillis();
        if (entry != null && (now - entry.timestampMs) < ttlMs) {
            log.debug("模型 {} 流式能力缓存命中: {}", modelKey, entry.supported);
            return entry.supported;
        }

        // 3. 发起探测
        boolean supported = probeStream(baseUrl, apiKey);
        cache.put(modelKey, new CapabilityEntry(supported, now));
        log.info("模型 {} 流式探测完成: {} (缓存 {}h)", modelKey, supported, ttlMs / 3600000);
        return supported;
    }

    /** 发起探测请求：最小载荷 + stream=true，检查 Content-Type */
    private boolean probeStream(String baseUrl, String apiKey) {
        String probeUrl = baseUrl.endsWith("/") ? baseUrl + "chat/completions" : baseUrl + "/chat/completions";

        String payload = """
                {"model":"probe","messages":[{"role":"user","content":"ping"}],"stream":true,"max_tokens":1}
                """;

        Request request = new Request.Builder()
                .url(probeUrl)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .header("Accept", "text/event-stream")
                .post(RequestBody.create(payload.getBytes(), MediaType.get("application/json")))
                .build();

        try (Response response = probeClient.newCall(request).execute()) {
            if (response.code() != 200) {
                log.warn("流式探测 HTTP {}: {}", response.code(), probeUrl);
                return false;
            }
            String contentType = response.header("Content-Type");
            boolean isSse = contentType != null && contentType.contains("text/event-stream");
            if (!isSse) {
                log.warn("流式探测非 SSE 响应: Content-Type={}", contentType);
            }
            // 关键：消费 body 释放连接
            if (response.body() != null) {
                response.body().close();
            }
            return isSse;
        } catch (Exception e) {
            log.warn("流式探测异常: {}", e.toString());
            return false;
        }
    }

    /** 手动刷新/失效缓存（配置变更时调用） */
    public void invalidate(String modelKey) {
        cache.remove(modelKey);
        log.info("模型 {} 流式能力缓存已失效", modelKey);
    }

    /** 全部失效 */
    public void invalidateAll() {
        cache.clear();
        log.info("所有模型流式能力缓存已失效");
    }

    /** 缓存条目 */
    private static class CapabilityEntry {
        final boolean supported;
        final long timestampMs;

        CapabilityEntry(boolean supported, long timestampMs) {
            this.supported = supported;
            this.timestampMs = timestampMs;
        }
    }
}