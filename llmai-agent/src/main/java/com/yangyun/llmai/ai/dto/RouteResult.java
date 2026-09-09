package com.yangyun.llmai.ai.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 意图识别结果（对外暴露给大模型 + HTTP 客户端的字段仅 5 个，其余为本地运行时统计）。
 *
 * <p>5 个标准字段由大模型返回；{@code model} / {@code usage} 由客户端在调用后填充，
 * 不参与 JSON 序列化（避免污染大模型回复的 schema）。</p>
 */
public record RouteResult(
        @JsonProperty("intent") String intent,
        @JsonProperty("confidence") Double confidence,
        @JsonProperty("targetAgent") String targetAgent,
        @JsonProperty("toolHint") String toolHint,
        @JsonProperty("message") String message,
        /** 本次意图识别实际命中的模型（不参与序列化） */
        @JsonIgnore String model,
        /** 本次意图识别消耗的 token（不参与序列化） */
        @JsonIgnore TokenUsage usage
) {
    /** 兼容旧调用方：仅核心三字段 */
    public RouteResult(String intent, Double confidence, String targetAgent) {
        this(intent, confidence, targetAgent, "none", "", null, TokenUsage.EMPTY);
    }

    /** 5 字段构造器（不携带本地统计） */
    public RouteResult(String intent, Double confidence, String targetAgent,
                       String toolHint, String message) {
        this(intent, confidence, targetAgent, toolHint, message, null, TokenUsage.EMPTY);
    }

    /** 携带本地统计（model / usage） */
    public RouteResult withRuntime(String model, TokenUsage usage) {
        return new RouteResult(intent, confidence, targetAgent, toolHint, message,
                model, usage == null ? TokenUsage.EMPTY : usage);
    }
}