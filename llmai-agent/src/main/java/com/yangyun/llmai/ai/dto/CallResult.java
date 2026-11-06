package com.yangyun.llmai.ai.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 单次 LLM 调用的结果详情，是 {@link AgentCall} 对外序列化的安全形态。
 *
 * <p>由内部链路对象 {@link LlmResult} 转换而来（见 {@link #of(LlmResult)}），转换时做了两件事：
 * 把真实模型名替换为对外的「YYL 模型」；把暂停态收敛成 {@code pauseState} 对象。</p>
 *
 * <p>字段说明：</p>
 * <ul>
 *   <li>{@code text} — 本次 LLM 调用输出的正文；供应商未返回时为 {@code ""}（不会为 null）</li>
 *   <li>{@code model} — 对外展示的模型名，恒为「YYL 模型」；<b>真实模型名不对外暴露</b>，
 *       只留在服务端日志与 {@code ai_chat_message.model_real} 列做排障、成本核算</li>
 *   <li>{@code usage} — 本次调用的 token 用量；供应商未返回时为空用量 {@link TokenUsage#EMPTY}</li>
 *   <li>{@code pendingToolCalls} — 本次调用要求<b>前端</b>执行的工具（executor=FRONTEND）；
 *       后端自行执行的工具不会出现在这里。为空表示无待办，不会是 null</li>
 *   <li>{@code pauseState} — 工具循环被中断时的会话中间态（messages / config / llmTools / round 等），
 *       前端回喂 FRONTEND 工具结果后靠它恢复推理；无中断时为 null</li>
 *   <li>{@code sessionId} — 被中断的会话 ID，与 {@code pauseState} 配对，回喂工具结果时使用</li>
 *   <li>{@code paused} — 本轮是否停在等待前端执行工具的位置；{@code true} 时前端须回喂结果才能继续</li>
 * </ul>
 *
 * <p>注：{@code pauseState} 以 {@code Object} 承载，是为了让 dto 层不反向依赖运行时的
 * {@code PauseState} 类型；序列化后即为该对象的完整 JSON。</p>
 *
 * @see AgentCall
 * @see LlmResult
 */
public record CallResult(
        /** 本次 LLM 调用输出的正文；null 兜底为 {@code ""}，前端无需判空 */
        @JsonProperty("text") String text,
        /** 对外展示的模型名，恒为「YYL 模型」；真实模型名不外泄 */
        @JsonProperty("model") String model,
        /** 本次调用的 token 用量；未返回时为空用量 */
        @JsonProperty("usage") TokenUsage usage,
        /** 需前端执行的工具调用（executor=FRONTEND）；null 兜底为空列表 */
        @JsonProperty("pendingToolCalls") List<PendingToolCall> pendingToolCalls,
        /** 工具循环的会话中间态，用于前端回喂工具结果后恢复推理；无中断时为 null */
        @JsonProperty("pauseState") Object pauseState,
        /** 被中断的会话 ID，回喂工具结果时用于恢复 */
        @JsonProperty("sessionId") String sessionId,
        /** 是否停在等待前端执行工具的位置 */
        @JsonProperty("paused") boolean paused
) {
    public CallResult {
        if (text == null) text = "";
        if (pendingToolCalls == null) pendingToolCalls = List.of();
    }

    /** 空结果：无正文、模型名仍为对外口径、无 token、无待办工具、未中断 */
    public static CallResult empty() {
        return new CallResult("", "YYL 模型", TokenUsage.EMPTY, List.of(), null, null, false);
    }

    /** 把内部链路结果转成对外安全形态（真实模型名 → 「YYL 模型」） */
    public static CallResult of(LlmResult llmResult) {
        if (llmResult == null) return empty();
        return new CallResult(
                llmResult.text() != null ? llmResult.text() : "",
                "YYL 模型",
                llmResult.usage() != null ? llmResult.usage() : TokenUsage.EMPTY,
                llmResult.pendingToolCalls() != null ? llmResult.pendingToolCalls() : List.of(),
                llmResult.pauseState(),
                llmResult.sessionId(),
                llmResult.isPaused()
        );
    }

    /** 兼容 JavaBean 风格的 isPaused() 方法 */
    public boolean isPaused() {
        return paused;
    }
}