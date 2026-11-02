package com.yangyun.llmai.ai.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.yangyun.llmai.ai.client.http.OkHttpLlmHttpClient;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.client.ModelStreamCapability;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OkHttp 模式的 LLM HTTP 客户端测试（本地 HttpServer，不依赖外网），
 * 验证 http 实现可撤换（jdk / okhttp 同一抽象）。
 */
class OkHttpLlmHttpClientTest {

    private HttpServer server;
    private String baseUrl;
    private final List<String> authHeaders = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        // /chat/completions: 返回标准 ChatResponse JSON
        server.createContext("/chat/completions", exchange -> {
            authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = """
                    {"choices":[{"index":0,"finish_reason":"stop",
                      "message":{"role":"assistant","content":"ok-http 回复"}}],
                     "usage":{"total_tokens":9}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        // /stream: 返回 SSE
        server.createContext("/stream", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write("data: {\"chunk\":1}\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.write("data: {\"chunk\":2}\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                os.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    @DisplayName("post: okhttp 发送 JSON 并解析响应；鉴权头正确")
    void postParsesChatResponse() throws Exception {
        OkHttpLlmHttpClient client = new OkHttpLlmHttpClient(new ObjectMapper(), null, new AgentConfigProperties());

        var resp = client.post(baseUrl + "/chat/completions", "sk-test-123",
                Map.of("model", "test-model"), ChatResponse.class);

        assertThat(resp.choices()).hasSize(1);
        assertThat(resp.choices().getFirst().message().content()).isEqualTo("ok-http 回复");
        assertThat(resp.usage().totalTokens()).isEqualTo(9);
        assertThat(authHeaders).containsExactly("Bearer sk-test-123");
    }

    @Test
    @DisplayName("postStream: SSE 逐行解析，[DONE] 结束回调")
    void postStreamParsesSse() throws Exception {
        OkHttpLlmHttpClient client = new OkHttpLlmHttpClient(new ObjectMapper(), null, new AgentConfigProperties());

        List<String> chunks = new ArrayList();
        List<Boolean> completed = new ArrayList();
        client.postStream(baseUrl + "/stream", "sk-test-123", Map.of(),
                chunks::add, () -> completed.add(true), e -> {});

        Thread.sleep(300); // 等待异步回调
        assertThat(chunks).containsExactly("{\"chunk\":1}", "{\"chunk\":2}");
        assertThat(completed).hasSize(1);
    }
}