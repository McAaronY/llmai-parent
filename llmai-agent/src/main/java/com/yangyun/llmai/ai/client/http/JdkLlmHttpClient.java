package com.yangyun.llmai.ai.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmHttpClient;
import com.yangyun.llmai.ai.client.ModelStreamCapability;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.StreamConfig;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.function.Consumer;

/**
 * JDK HttpClient 实现的 LLM HTTP 客户端。
 *
 * <p>不再直接标注 @Component，由 {@link com.yangyun.llmai.ai.config.HttpClientConfig}
 * 根据配置 llm.http.client-type 选择 jdk / okhttp 实现。</p>
 * <p>新增：流式能力探测、自动降级（简化实现）。</p>
 */
//  (临时禁用 Lombok，手动声明 log)
public class JdkLlmHttpClient implements LlmHttpClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(JdkLlmHttpClient.class);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final ModelStreamCapability streamCapability;
    private final StreamConfig streamConfig;

    public JdkLlmHttpClient(ObjectMapper objectMapper,
                            ModelStreamCapability streamCapability,
                            AgentConfigProperties props) {
        this.objectMapper = objectMapper;
        this.streamCapability = streamCapability;
        this.streamConfig = props != null ? props.getStream() : null;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .proxy(ProxySelector.of(null))
                .build();
        log.info("🌐 JDK LLM 客户端就绪: 流式={}",
                streamConfig != null && streamConfig.isEnabled() ? "开启" : "关闭");
    }

    @Override
    public <T> T post(String url, String apiKey, Object body, Class<T> responseType) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        log.info("📤 [LLM请求-jdk] POST {} body={}", url, LlmHttpClient.abbreviate(json, 2000));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofSeconds(60))
                .build();

        long start = System.currentTimeMillis();
        HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        long cost = System.currentTimeMillis() - start;

        if (resp.statusCode() != 200) {
            log.error("❌ [LLM响应-jdk] code={} cost={}ms body={}",
                    resp.statusCode(), cost, LlmHttpClient.abbreviate(resp.body(), 2000));
            throw new RuntimeException("LLM请求失败 code:" + resp.statusCode() + " body:" + resp.body());
        }
        log.info("📥 [LLM响应-jdk] code=200 cost={}ms body={}",
                cost, LlmHttpClient.abbreviate(resp.body(), 1000));
        return objectMapper.readValue(resp.body(), responseType);
    }

    @Override
    public void postStream(String url, String apiKey, Object body,
                           Consumer<String> onChunk, Runnable onComplete, Consumer<Throwable> onError) {
        postStreamInternal(url, apiKey, body, onChunk, onComplete, onError, false);
    }

    private void postStreamInternal(String url, String apiKey, Object body,
                                    Consumer<String> onChunk, Runnable onComplete,
                                    Consumer<Throwable> onError, boolean isAutoFallback) {
        try {
            String json = objectMapper.writeValueAsString(body);
            log.info("📤 [LLM流式请求-jdk] POST {} body={}", url, LlmHttpClient.abbreviate(json, 2000));
            long start = System.currentTimeMillis();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .timeout(Duration.ofSeconds(60))
                    .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofLines())
                    .thenAccept(resp -> {
                        if (resp.statusCode() != 200) {
                            log.error("❌ [LLM流式响应-jdk] code={}", resp.statusCode());
                            if (!isAutoFallback) {
                                onError.accept(new RuntimeException("流式请求失败: " + resp.statusCode()));
                            } else {
                                log.warn("⚠️ 流式响应异常 HTTP {}, 触发降级", resp.statusCode());
                                onError.accept(new RuntimeException("流式请求失败: " + resp.statusCode()));
                            }
                            return;
                        }
                        log.info("📥 [LLM流式响应-jdk] code=200 cost={}ms 开始接收SSE",
                                System.currentTimeMillis() - start);
                        int[] chunkCount = {0};
                        resp.body().forEach(line -> {
                            if (line.startsWith("data: ")) {
                                String data = line.substring(6).trim();
                                if ("[DONE]".equals(data)) {
                                    log.info("✅ [LLM流式结束-jdk] 共收到 {} 个chunk, 总耗时={}ms",
                                            chunkCount[0], System.currentTimeMillis() - start);
                                    onComplete.run();
                                } else if (!data.isEmpty()) {
                                    chunkCount[0]++;
                                    onChunk.accept(data);
                                }
                            }
                        });
                    })
                    .exceptionally(ex -> {
                        log.error("❌ [LLM流式请求-jdk] 异常", ex);
                        if (!isAutoFallback) {
                            onError.accept(ex);
                        } else {
                            log.warn("⚠️ 流式异常，触发降级: {}", ex.getMessage());
                            onError.accept(ex);
                        }
                        return null;
                    });
        } catch (Exception e) {
            log.error("❌ [LLM流式请求-jdk] 发送失败: {}", url, e);
            onError.accept(e);
        }
    }

    @Override
    public boolean supportsStream(String modelKey, String baseUrl, String apiKey) {
        if (streamConfig != null && streamConfig.isEnabled()) {
            return streamCapability.isStreamSupported(modelKey, baseUrl, apiKey);
        }
        return false;
    }

    @Override
    public <T> T postAuto(String url,
                          String apiKey,
                          Object body,
                          Class<T> responseType,
                          Consumer<String> onChunk,
                          Runnable onComplete,
                          Consumer<Throwable> onError) throws Exception {

        String modelKey = "default";
        String baseUrl = extractBaseUrl(url);

        boolean streamEnabled = streamConfig != null && streamConfig.isEnabled();
        boolean useStream = streamEnabled && supportsStream(modelKey, baseUrl, apiKey);

        if (!useStream) {
            return post(url, apiKey, body, responseType);
        }

        java.util.concurrent.CompletableFuture<T> future = new java.util.concurrent.CompletableFuture<>();

        postStreamInternal(url, apiKey, body,
                chunk -> onChunk.accept(chunk),
                () -> {},
                err -> {
                    if (!future.isDone()) {
                        log.warn("⚠️ 流式异常，自动降级到非流式: {}", err.getMessage());
                        try {
                            T result = post(url, apiKey, body, responseType);
                            future.complete(result);
                        } catch (Exception e) {
                            future.completeExceptionally(e);
                        }
                    }
                }, true);

        return null;
    }

    private String extractBaseUrl(String url) {
        try {
            URI uri = new URI(url);
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        } catch (Exception e) {
            return url;
        }
    }
}