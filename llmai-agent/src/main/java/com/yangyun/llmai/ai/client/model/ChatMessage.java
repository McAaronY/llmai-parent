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
        @JsonProperty("tool_calls") List<ToolCall> toolCalls
) {
    public ChatMessage(String role, String content) {
        this(role, content, null, null);
    }

    public ChatMessage(String role, String content, String toolCallId) {
        this(role, content, toolCallId, null);
    }

    public ChatMessage(String role, List<ContentPart> parts) {
        this(role, parts, null, null);
    }
}
