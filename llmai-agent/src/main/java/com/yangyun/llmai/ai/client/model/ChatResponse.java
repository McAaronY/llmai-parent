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
     * 第一个 choice 的 finish_reason，没有 choices 时返回 null。
     *
     * <p>用来判断 {@code length}（被 max_tokens 截断）与 {@code tool_calls}，
     * 免得每个调用点都写一遍判空。</p>
     */
    public String finishReasonOfFirstChoice() {
        if (choices == null || choices.isEmpty()) {
            return null;
        }
        return choices.getFirst().finishReason();
    }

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
