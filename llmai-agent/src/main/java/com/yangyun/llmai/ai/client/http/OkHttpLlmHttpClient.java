package com.yangyun.llmai.ai.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmHttpClient;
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
 * OkHttp 实现的 LLM HTTP 客户端（与 {@link JdkLlmHttpClient} 可互相撤换）。
 *
 * <p>通过配置 llm.http.client-type=okhttp 启用。</p>
 */
//  (临时禁用 Lombok，手动声明 log)
public class OkHttpLlmHttpClient implements LlmHttpClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OkHttpLlmHttpClient.class);

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final OkHttpClient client;
    private final ObjectMapper objectMapper;

    /** 三个超时（秒）：connect / read / write，来自 {@code llm.http.*} */
    private final long[] timeouts;

    public OkHttpLlmHttpClient(ObjectMapper objectMapper) {
        this(objectMapper, 15, 120, 30);
    }

    public OkHttpLlmHttpClient(ObjectMapper objectMapper, int connectTimeoutSeconds,
                               int readTimeoutSeconds, int writeTimeoutSeconds) {
        this.objectMapper = objectMapper;
        this.timeouts = new long[]{
                connectTimeoutSeconds > 0 ? connectTimeoutSeconds : 15,
                readTimeoutSeconds > 0 ? readTimeoutSeconds : 120,
                writeTimeoutSeconds > 0 ? writeTimeoutSeconds : 30};
        
        // 连接池配置：复用 TCP 连接，减少握手开销
        this.client = new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(timeouts[0]))
                .readTimeout(timeouts[1], TimeUnit.SECONDS)
                .writeTimeout(timeouts[2], TimeUnit.SECONDS)
                // 连接池：最多 20 个空闲连接，保持活动 5 分钟
                .connectionPool(new okhttp3.ConnectionPool(20, 5, TimeUnit.MINUTES))
                // DNS 缓存：避免重复 DNS 查询
                .dns(hostname -> {
                    try {
                        return java.util.Arrays.asList(
                                java.net.InetAddress.getAllByName(hostname));
                    } catch (java.net.UnknownHostException e) {
                        throw new RuntimeException(e);
                    }
                })
                // HTTP/2 支持（如果服务器支持）
                .protocols(java.util.List.of(
                        okhttp3.Protocol.HTTP_2, 
                        okhttp3.Protocol.HTTP_1_1))
                .build();
    }

    @Override
    public <T> T post(String url, String apiKey, Object body, Class<T> responseType) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        log.info("📤 [LLM请求-okhttp] POST {} body={}", url, LlmHttpClient.abbreviate(json, 2000));

        Request request = baseRequest(url, apiKey)
                .post(RequestBody.create(json, JSON))
                .build();

        long start = System.currentTimeMillis();
        try (Response response = client.newCall(request).execute()) {
            String respBody = response.body() != null ? response.body().string() : "";
            long cost = System.currentTimeMillis() - start;
            if (response.code() != 200) {
                log.error("❌ [LLM响应-okhttp] code={} cost={}ms body={}",
                        response.code(), cost, LlmHttpClient.abbreviate(respBody, 2000));
                throw new RuntimeException("LLM请求失败 code:" + response.code() + " body:" + respBody);
            }
            log.info("📥 [LLM响应-okhttp] code=200 cost={}ms body={}",
                    cost, LlmHttpClient.abbreviate(respBody, 1000));
            return objectMapper.readValue(respBody, responseType);
        }
    }

    @Override
    public void postStream(String url, String apiKey, Object body,
                           Consumer<String> onChunk, Runnable onComplete, Consumer<Throwable> onError) {
        byte[] payload;
        try {
            payload = objectMapper.writeValueAsBytes(body);
        } catch (Exception e) {
            log.error("❌ [LLM流式请求-okhttp] 序列化失败: {}", url, e);
            onError.accept(e);
            return;
        }
        log.info("📤 [LLM流式请求-okhttp] POST {} body={}", url,
                LlmHttpClient.abbreviate(new String(payload, java.nio.charset.StandardCharsets.UTF_8), 2000));
        Request request = baseRequest(url, apiKey)
                .post(RequestBody.create(payload, MediaType.get("application/json")))
                .header("Accept", "text/event-stream")
                .build();

        long start = System.currentTimeMillis();
        // 异步执行，SSE 逐行解析
        client.newCall(request).enqueue(new okhttp3.Callback() {
            @Override
            public void onFailure(okhttp3.Call call, java.io.IOException e) {
                log.error("❌ [LLM流式请求-okhttp] 异常: {}", url, e);
                onError.accept(e);
            }

            @Override
            public void onResponse(okhttp3.Call call, Response response) throws java.io.IOException {
                try (ResponseBody responseBody = response.body()) {
                    if (response.code() != 200 || responseBody == null) {
                        log.error("❌ [LLM流式响应-okhttp] code={}", response.code());
                        onError.accept(new RuntimeException("流式请求失败: " + response.code()));
                        return;
                    }
                    log.info("📥 [LLM流式响应-okhttp] code=200 cost={}ms 开始接收SSE",
                            System.currentTimeMillis() - start);
                    BufferedSource source = responseBody.source();
                    int chunkCount = 0;
                    boolean done = false;
                    while (!done && !source.exhausted()) {
                        String line = source.readUtf8Line();
                        if (line == null) break;
                        if (!line.startsWith("data: ")) continue;
                        String data = line.substring(6).trim();
                        if ("[DONE]".equals(data)) {
                            done = true;
                            log.info("✅ [LLM流式结束-okhttp] 共收到 {} 个chunk, 总耗时={}ms",
                                    chunkCount, System.currentTimeMillis() - start);
                            onComplete.run();
                        } else if (!data.isEmpty()) {
                            chunkCount++;
                            onChunk.accept(data);
                        }
                    }
                    if (!done) onComplete.run();
                } catch (Exception e) {
                    log.error("❌ [LLM流式响应-okhttp] 解析异常", e);
                    onError.accept(e);
                }
            }
        });
    }

    private Request.Builder baseRequest(String url, String apiKey) {
        return new Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey);
    }
}
