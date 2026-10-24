package com.yangyun.llmai.ai.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmHttpClient;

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
 */
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class JdkLlmHttpClient implements LlmHttpClient {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(JdkLlmHttpClient.class);

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public JdkLlmHttpClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .proxy(ProxySelector.of(null))
                .build();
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
                .timeout(Duration.ofSeconds(90))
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
        // 简化版 SSE 解析，生产可完善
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
                    .timeout(Duration.ofSeconds(120))
                    .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofLines())
                    .thenAccept(resp -> {
                        if (resp.statusCode() != 200) {
                            log.error("❌ [LLM流式响应-jdk] code={}", resp.statusCode());
                            onError.accept(new RuntimeException("流式请求失败: " + resp.statusCode()));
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
                        onError.accept(ex);
                        return null;
                    });
        } catch (Exception e) {
            log.error("❌ [LLM流式请求-jdk] 发送失败: {}", url, e);
            onError.accept(e);
        }
    }
}