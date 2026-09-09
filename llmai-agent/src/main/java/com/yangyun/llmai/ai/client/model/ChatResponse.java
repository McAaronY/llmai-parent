package com.yangyun.llmai.ai.client.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * OpenAI 兼容的 chat/completions 响应体。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatResponse(
        List<Choice> choices,
        Usage usage
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Choice(
            int index,
            ChatMessage message,
            @JsonProperty("finish_reason") String finishReason
    ) {}

    /**
     * Token 用量（OpenAI 兼容）
     * <ul>
     *   <li>promptTokens / completionTokens / totalTokens：标准字段</li>
     *   <li>cachedTokens：缓存命中 token（部分供应商如 OpenAI / 阿里百炼返回在
     *       {@code prompt_tokens_details.cached_tokens}，这里扁平化处理，缺失时为 0）</li>
     * </ul>
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Usage(
            @JsonProperty("prompt_tokens") Integer promptTokens,
            @JsonProperty("completion_tokens") Integer completionTokens,
            @JsonProperty("total_tokens") Integer totalTokens,
            /** 缓存命中 token：部分供应商（OpenAI / 阿里百炼 / DeepSeek）扁平化返回在
             *  {@code prompt_tokens_details.cached_tokens}，缺失时为 null。 */
            @JsonProperty("cached_tokens") Integer cachedTokens
    ) {}
}
