package com.yangyun.llmai.ai.client;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.dto.TokenUsage;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 一次 LLM HTTP 请求的执行器：把「请求体怎么拼、供应商差异怎么处理」收在一处。
 *
 * <p>被两处复用：</p>
 * <ul>
 *   <li>{@link LlmChatClient} —— Agent 对话 + function calling 工具循环</li>
 *   <li>语义记忆的异步总结（{@link com.yangyun.llmai.ai.memory.SemanticMemorySummarizer}）</li>
 * </ul>
 */
@Component
//  (临时禁用 Lombok，手动声明 log)
public class LlmRequestExecutor {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(LlmRequestExecutor.class);

    private final LlmHttpClient httpClient;

    public LlmRequestExecutor(LlmHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    /** 带工具的对话请求（tools 为空就是不启用 function calling） */
    public ChatResponse chat(ResolvedConfig config, List<ChatMessage> messages,
                             List<Map<String, Object>> tools) throws Exception {
        return chat(config, messages, tools, false);
    }

    /** 带工具的对话请求，支持流式 */
    public ChatResponse chat(ResolvedConfig config, List<ChatMessage> messages,
                             List<Map<String, Object>> tools, boolean stream) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("messages", messages);
        body.put("temperature", config.temperature());
        body.put("max_tokens", config.maxTokens());
        body.put("stream", stream);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }
        Map<String, Object> extraBody = buildExtraBody(config);
        if (extraBody != null) {
            body.putAll(extraBody);
        }
        
        if (stream) {
            return chatStreaming(config, body);
        }
        return httpClient.post(config.baseUrl() + "/chat/completions",
                config.apiKey(), body, ChatResponse.class);
    }

    /** 流式对话：通过 postAuto 自动探测/降级 */
    private ChatResponse chatStreaming(ResolvedConfig config, Map<String, Object> body) throws Exception {
        CompletableFuture<ChatResponse> future = new CompletableFuture<>();
        StringBuilder contentBuilder = new StringBuilder();
        
        httpClient.postAuto(
                config.baseUrl() + "/chat/completions",
                config.apiKey(),
                body,
                ChatResponse.class,
                chunk -> {
                    try {
                        var delta = parseDelta(chunk);
                        if (delta != null && delta.get("content") != null) {
                            String content = delta.get("content").asText();
                            contentBuilder.append(content);
                        }
                    } catch (Exception e) {
                        log.warn("解析流式 chunk 失败: {}", e.getMessage());
                    }
                },
                () -> {
                    ChatMessage message = new ChatMessage("assistant", contentBuilder.toString());
                    ChatResponse.Choice choice = new ChatResponse.Choice(0, message, "stop");
                    ChatResponse resp = new ChatResponse(
                            List.of(choice),
                            new ChatResponse.Usage(0, 0, 0, 0)
                    );
                    future.complete(resp);
                },
                err -> future.completeExceptionally(err)
        );
        
        return future.get();
    }

    /** 解析 SSE delta 片段 */
    private com.fasterxml.jackson.databind.JsonNode parseDelta(String chunk) {
        try {
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            var node = mapper.readTree(chunk);
            if (node.has("choices") && node.get("choices").isArray() && node.get("choices").size() > 0) {
                return node.get("choices").get(0).get("delta");
            }
        } catch (Exception e) {
        }
        return null;
    }

    /** 纯文本对话（不带工具）：意图识别、语义记忆总结都用这个 */
    public ChatResponse chat(ResolvedConfig config, List<ChatMessage> messages) throws Exception {
        return chat(config, messages, List.of());
    }

    /**
     * 取出回复正文：content 为空时退回 reasoning_content，并清掉 &lt;/s&gt; 之类的控制 token。
     * 统一走 {@link ModelText}，避免每个调用点各写一遍判空。
     */
    public String content(ChatResponse resp) {
        if (resp == null || resp.choices() == null || resp.choices().isEmpty()) {
            throw new RuntimeException("LLM 返回为空");
        }
        String text = ModelText.content(resp);
        if (text.isBlank() && "length".equalsIgnoreCase(resp.finishReasonOfFirstChoice())) {
            log.warn("⚠️ 大模型回带 finish_reason=length 且正文为空：输出预算不够（思考内容也计入 completion）");
        }
        return text;
    }

    /** ChatResponse.Usage → TokenUsage（任一字段为 null 时不参与计算） */
    public static TokenUsage toUsage(ChatResponse.Usage usage) {
        if (usage == null) {
            return TokenUsage.EMPTY;
        }
        return new TokenUsage(
                usage.promptTokens(),
                usage.completionTokens(),
                usage.totalTokens(),
                usage.cachedTokens()
        );
    }

    /** 不同供应商的额外请求体 */
    private Map<String, Object> buildExtraBody(ResolvedConfig config) {
        if (config.apiKey() != null && config.apiKey().contains("nvapi")) {
            return null;
        }
        return Map.of("enable_thinking", false);
    }

    /**
     * 从大模型回复里抠出 JSON（容忍 ```json 代码块围栏、以及前后解释文字）。
     */
    public static String extractJson(String content) {
        return ModelText.extractJson(content);
    }
}
