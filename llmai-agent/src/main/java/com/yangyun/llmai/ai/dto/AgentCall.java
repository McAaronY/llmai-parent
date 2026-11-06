package com.yangyun.llmai.ai.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 单次 Agent 内部的 LLM 调用记录，对应 JSON {@code subAgent[].calls[]} 数组中的一个元素。
 *
 * <p>一个子 Agent 可能与大模型来回多轮（每轮带工具调用），{@code calls} 就是这些轮次的按序留痕：
 * 前端据此展示「这个 Agent 想了什么、调了哪些工具、耗了多少 token」。</p>
 *
 * <p>字段说明：</p>
 * <ul>
 *   <li>{@code result} — 本次调用的结果详情（文本、模型、token 用量、待执行工具调用等），
 *       见 {@link CallResult}；<b>不可为 null</b>，构造时传入 null 会自动补 {@link CallResult#empty()}</li>
 * </ul>
 *
 * @see CallResult
 * @see SubAgentResult
 */
public record AgentCall(
        /** 本次调用的结果详情；null 会被构造器兜底成 {@link CallResult#empty()}，避免下游 NPE */
        @JsonProperty("result") CallResult result
) {
    public AgentCall {
        if (result == null) result = CallResult.empty();
    }

    /** 由调用结果包装出一条调用记录 */
    public static AgentCall of(CallResult result) {
        return new AgentCall(result);
    }
}