package com.yangyun.llmai.ai.fixture;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmHttpClient;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/**
 * 测试夹具：可编程的假 LLM HTTP 客户端。
 *
 * <p>按脚本顺序返回预设的 OpenAI 格式 JSON 响应，
 * 并捕获每个请求体供断言使用，从而在不联网的情况下验证完整流程。</p>
 */
public class StubLlmHttpClient implements LlmHttpClient {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 脚本队列：每次 post 弹出一个预设响应 JSON；写 __THROW_TIMEOUT__ 表示这次请求抛超时 */
    private final Deque<String> scriptedResponses = new ArrayDeque<>();

    /** 捕获的请求体（JSON） */
    public final List<JsonNode> capturedRequests = new ArrayList<>();

    public void script(String... responseJsonList) {
        scriptedResponses.addAll(List.of(responseJsonList));
    }

    public JsonNode lastRequest() {
        return capturedRequests.getLast();
    }

    public void onUnexpectedCall(Consumer<JsonNode> handler) {
        this.unexpectedCallHandler = handler;
    }

    private Consumer<JsonNode> unexpectedCallHandler;

    @Override
    @SuppressWarnings("unchecked")
    public <T> T post(String url, String apiKey, Object body, Class<T> responseType) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        capturedRequests.add(objectMapper.readTree(json));

        String response = scriptedResponses.isEmpty() ? null : scriptedResponses.peek();
        if ("__THROW_TIMEOUT__".equals(response)) {   // 脚本里写这个标记 = 本次请求模拟网络超时
            scriptedResponses.poll();
            throw new java.net.SocketTimeoutException("simulated read timeout");
        }
        if (scriptedResponses.isEmpty()) {
            if (unexpectedCallHandler != null) {
                unexpectedCallHandler.accept(capturedRequests.getLast());
            }
            throw new IllegalStateException("StubLlmHttpClient 没有更多脚本响应了, 请求: " + json);
        }
        scriptedResponses.poll();
        JsonNode node;
        try {
            node = objectMapper.readTree(response);
        } catch (Exception e) {
            // 非 JSON 文本（如带代码块围栏的输出）直接作为大模型文本返回
            node = null;
        }
        Object parsed;
        if (node != null && node.has("choices")) {
            // 标准 OpenAI 响应结构，直接反序列化，保证与真实链路一致
            parsed = objectMapper.treeToValue(node, responseType);
        } else {
            // 裸脚本（数组/对象/纯文本）视为大模型的文本输出，自动包装为 ChatResponse
            String content;
            if (node == null || node.isTextual()) {
                content = node == null ? response.trim() : node.asText();
            } else {
                content = objectMapper.writeValueAsString(node);
            }
            String wrapped = objectMapper.writeValueAsString(new com.yangyun.llmai.ai.client.model.ChatResponse(
                    List.of(new com.yangyun.llmai.ai.client.model.ChatResponse.Choice(
                            0, new com.yangyun.llmai.ai.client.model.ChatMessage("assistant", content), "stop")),
                    null));
            parsed = objectMapper.readValue(wrapped, responseType);
        }
        return (T) parsed;
    }

    @Override
    public void postStream(String url, String apiKey, Object body,
                           Consumer<String> onChunk, Runnable onComplete, Consumer<Throwable> onError) {
        throw new UnsupportedOperationException("测试桩不支持流式");
    }

    @Override
    public <T> T postAuto(String url, String apiKey, Object body, Class<T> responseType,
                          Consumer<String> onChunk, Runnable onComplete, Consumer<Throwable> onError) throws Exception {
        // 测试桩不支持流式，直接走普通 post
        return post(url, apiKey, body, responseType);
    }

    @Override
    public boolean supportsStream(String modelKey, String baseUrl, String apiKey) {
        return false;
    }
}
