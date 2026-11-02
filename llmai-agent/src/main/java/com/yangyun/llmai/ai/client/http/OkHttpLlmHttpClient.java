package com.yangyun.llmai.ai.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmHttpClient;
import com.yangyun.llmai.ai.client.ModelStreamCapability;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.StreamConfig;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * OkHttp 实现的 LLM HTTP 客户端。
 *
 * <p>支持流式响应（SSE）、自动探测端点流式能力、失败自动降级到非流式。</p>
 */
public class OkHttpLlmHttpClient implements LlmHttpClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OkHttpLlmHttpClient.class);
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final OkHttpClient client;
    private final ObjectMapper objectMapper;
    private final ModelStreamCapability streamCapability;
    private final StreamConfig streamConfig;
    private final long[] timeouts;

    public OkHttpLlmHttpClient(ObjectMapper objectMapper,
                               ModelStreamCapability streamCapability,
                               AgentConfigProperties props) {
        this(objectMapper, streamCapability, props, 15, 60, 30);
    }

    public OkHttpLlmHttpClient(ObjectMapper objectMapper,
                               ModelStreamCapability streamCapability,
                               AgentConfigProperties props,
                               int connectTimeoutSeconds,
                               int readTimeoutSeconds,
                               int writeTimeoutSeconds) {
        this.objectMapper = objectMapper;
        this.streamCapability = streamCapability;
        this.streamConfig = props != null ? props.getStream() : null;
        this.timeouts = new long[]{
                connectTimeoutSeconds > 0 ? connectTimeoutSeconds : 15,
                readTimeoutSeconds > 0 ? readTimeoutSeconds : 60,
                writeTimeoutSeconds > 0 ? writeTimeoutSeconds : 30};

        this.client = new OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(timeouts[0]))
                .readTimeout(timeouts[1], TimeUnit.SECONDS)
                .writeTimeout(timeouts[2], TimeUnit.SECONDS)
                .connectionPool(new okhttp3.ConnectionPool(20, 5, TimeUnit.MINUTES))
                .dns(hostname -> {
                    try {
                        return java.util.Arrays.asList(
                                java.net.InetAddress.getAllByName(hostname));
                    } catch (java.net.UnknownHostException e) {
                        throw new RuntimeException(e);
                    }
                })
                .protocols(java.util.List.of(
                        okhttp3.Protocol.HTTP_2,
                        okhttp3.Protocol.HTTP_1_1))
                .build();
    }

    @Override
    public <T> T post(String url, String apiKey, Object body, Class<T> responseType) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        log.info("[LLM request] POST {} body=\n{}", url, json);

        Request request = baseRequest(url, apiKey)
                .post(RequestBody.create(json, JSON))
                .build();

        long start = System.currentTimeMillis();
        try (Response response = client.newCall(request).execute()) {
            String respBody = response.body() != null ? response.body().string() : "";
            long cost = System.currentTimeMillis() - start;
            if (response.code() != 200) {
                log.error("[LLM response] code={} cost={}ms body={}",
                        response.code(), cost,respBody);
                throw new RuntimeException("LLM request failed code:" + response.code() + " body:" + respBody);
            }
            log.info("[LLM response] code=200 cost={}ms body={}",
                    cost, respBody);
            return objectMapper.readValue(respBody, responseType);
        }
    }

    @Override
    public void postStream(String url, String apiKey, Object body,
                           java.util.function.Consumer<String> onChunk,
                           Runnable onComplete,
                           java.util.function.Consumer<Throwable> onError) {
        postStreamInternal(url, apiKey, body, onChunk, onComplete, onError, false);
    }

    private void postStreamInternal(String url, String apiKey, Object body,
                                    java.util.function.Consumer<String> onChunk,
                                    Runnable onComplete,
                                    java.util.function.Consumer<Throwable> onError,
                                    boolean isAutoFallback) {
        try {
            String json = objectMapper.writeValueAsString(body);
            log.info("[LLM stream request] POST {} body={}", url, LlmHttpClient.abbreviate(json, 2000));
            long start = System.currentTimeMillis();

            Request request = baseRequest(url, apiKey)
                    .header("Accept", "text/event-stream")
                    .post(RequestBody.create(json, JSON))
                    .build();

            client.newCall(request).enqueue(new okhttp3.Callback() {
                @Override
                public void onFailure(okhttp3.Call call, java.io.IOException e) {
                    log.error("[LLM stream request] 连接失败: {}", e.getMessage());
                    if (!isAutoFallback) {
                        onError.accept(e);
                    } else {
                        log.warn("⚠️ 流式连接失败，触发降级: {}", e.getMessage());
                        onError.accept(e);
                    }
                }

                @Override
                public void onResponse(okhttp3.Call call, Response response) throws java.io.IOException {
                    if (response.code() != 200) {
                        String errBody = response.body() != null ? response.body().string() : "";
                        log.error("[LLM stream response] code={} body={}", response.code(), LlmHttpClient.abbreviate(errBody, 2000));
                        if (!isAutoFallback) {
                            onError.accept(new RuntimeException("流式请求失败: " + response.code() + " " + errBody));
                        } else {
                            log.warn("⚠️ 流式响应异常 HTTP {}, 触发降级", response.code());
                            onError.accept(new RuntimeException("流式请求失败: " + response.code()));
                        }
                        return;
                    }

                    String contentType = response.header("Content-Type");
                    if (contentType == null || !contentType.contains("text/event-stream")) {
                        log.warn("[LLM stream] 非 SSE 响应: Content-Type={}", contentType);
                        if (!isAutoFallback) {
                            onError.accept(new RuntimeException("响应非 SSE 格式: " + contentType));
                        } else {
                            onError.accept(new RuntimeException("响应非 SSE 格式"));
                        }
                        return;
                    }

                    log.info("[LLM stream response] code=200 cost={}ms 开始接收SSE", System.currentTimeMillis() - start);
                    int[] chunkCount = {0};
                    BufferedSource source = response.body().source();
                    try {
                        while (!source.exhausted()) {
                            String line = source.readUtf8Line();
                            if (line == null) continue;
                            if (line.startsWith("data: ")) {
                                String data = line.substring(6).trim();
                                if ("[DONE]".equals(data)) {
                                    log.info("[LLM stream] 完成: 共 {} 个chunk, 总耗时={}ms", chunkCount[0], System.currentTimeMillis() - start);
                                    onComplete.run();
                                    break;
                                } else if (!data.isEmpty()) {
                                    chunkCount[0]++;
                                    onChunk.accept(data);
                                }
                            }
                        }
                    } finally {
                        response.close();
                    }
                }
            });
        } catch (Exception e) {
            log.error("[LLM stream request] 发送失败: {}", url, e);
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
                          java.util.function.Consumer<String> onChunk,
                          Runnable onComplete,
                          java.util.function.Consumer<Throwable> onError) throws Exception {

        String modelKey = extractModelKey(url);
        String baseUrl = extractBaseUrl(url);

        boolean streamEnabled = streamConfig != null && streamConfig.isEnabled();
        boolean useStream = streamEnabled && supportsStream(modelKey, baseUrl, apiKey);

        if (!useStream) {
            log.info("[LLM postAuto] 流式未启用或不支持，直接走非流式");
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

        // 对于流式模式，postAuto 返回 null，结果通过回调传递
        // 这里阻塞等待降级完成（如果发生降级）
        return future.get();
    }

    private Object addStreamOptions(Object body) {
        return body;
    }

    private String extractModelKey(String url) {
        return "default";
    }

    private String extractBaseUrl(String url) {
        try {
            java.net.URI uri = new java.net.URI(url);
            return uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        } catch (Exception e) {
            return url;
        }
    }

    private Request.Builder baseRequest(String url, String apiKey) {
        return new Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey);
    }
}