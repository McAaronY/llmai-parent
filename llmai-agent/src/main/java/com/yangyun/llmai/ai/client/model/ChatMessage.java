package com.yangyun.llmai.ai.client.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yangyun.llmai.ai.tool.ToolCall;

import java.util.List;

/**
 * OpenAI 兼容的聊天消息。
 *
 * <p>content 既可以是纯字符串，也可以是多模态 {@link ContentPart} 列表。</p>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatMessage(
        String role,
        Object content,
        @JsonProperty("tool_call_id") String toolCallId,
        @JsonProperty("tool_calls") List<ToolCall> toolCalls,
        /**
         * 带思考的供应商（deepseek/qwen/agnes 等）把推理内容放在这里。
         *
         * <p>只在反序列化时接收：{@code @JsonInclude(NON_NULL)} 保证它不会跟着请求发回供应商
         * （发回去会被当成不认识的角色内容）。正文为空时用它兜底，见
         * {@link com.yangyun.llmai.ai.client.ModelText#content}。</p>
         */
        @JsonProperty("reasoning_content") String reasoningContent
) {
    /** 兼容加 reasoningContent 之前的 4 参构造（老调用方与测试还在用） */
    public ChatMessage(String role, Object content, String toolCallId, List<ToolCall> toolCalls) {
        this(role, content, toolCallId, toolCalls, null);
    }

    public ChatMessage(String role, String content) {
        this(role, content, null, null, null);
    }

    public ChatMessage(String role, String content, String toolCallId) {
        this(role, content, toolCallId, null, null);
    }

    public ChatMessage(String role, List<ContentPart> parts) {
        this(role, parts, null, null, null);
    }
}
