package com.yangyun.llmai.ai.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * 子 Agent 执行结果（新格式，对应 agent-change-01.md 要求的 subAgent 结构），
 * 也是对外 HTTP 响应中 {@code subAgent} 数组的元素。
 *
 * <p>生命周期：先由 chatAgent 的<b>规划</b>阶段生出一批“待执行项”（此时 calls 为空），
 * 再由 {@code AiConversationService#executeSubAgents} 逐个真正调用子 Agent 并把结果写回 calls。
 * 所以同一个类型的同一字段，在规划和执行两个阶段含义不同——下面逐字段标明。</p>
 *
 * <p>字段说明：</p>
 * <ul>
 *   <li>{@code confidence} — 规划阶段给出的置信度（0~1，越高表示越确信该任务应交给这个 Agent）；
 *       失败时为 {@code 0.0}；允许为 null，下游展示时自行兜底</li>
 *   <li>{@code targetAgent} — 目标 Agent 名（如 {@code financeAgent} / {@code toolsAgent}），
 *       同时也是执行阶段“把子任务派给谁”的依据</li>
 *   <li>{@code toolHint} — 工具提示，告诉执行阶段优先用哪个工具；<b>无特定工具时为字符串
 *       {@code "none"}</b>（非 null，前端直接当普通字符串展示即可）</li>
 *   <li>{@code message} — <b>双职字段，需结合场景理解</b>：
 *     <ul>
 *       <li>规划阶段：存子任务意图（intent），即“该子 Agent 要干什么”，
 *           执行阶段会拿它当作发给子 Agent 的提问（见 {@link #planned}）</li>
 *       <li>执行阶段：存需追问用户的内容（见 {@link #needInput}）；无需追问时为 {@code ""}</li>
 *     </ul>
 *   </li>
 *   <li>{@code subAgent} — 嵌套子 Agent（子任务内部的再拆分），目前<b>暂未使用</b>，保留做扩展；
 *       可能为空列表，永不为 null</li>
 *   <li>{@code calls} — 本次调用子 Agent 的逐轮 LLM 明细（见 {@link AgentCall}）；
 *       规划阶段为空列表，执行阶段才有值，为 null 时兜底为空列表</li>
 * </ul>
 *
 * @see AgentCall
 * @see CallResult
 */
public record SubAgentResult(
        /** 规划阶段给出的置信度（0~1）；失败时为 0.0；允许 null */
        @JsonProperty("confidence") Double confidence,
        /** 目标 Agent 名称，执行阶段靠它分发子任务 */
        @JsonProperty("targetAgent") String targetAgent,
        /** 建议优先使用的工具名；无特定工具时为 {@code "none"} */
        @JsonProperty("toolHint") String toolHint,
        /** 双职：规划阶段=子任务意图(intent)；执行阶段=需追问用户的内容，无需追问为 {@code ""} */
        @JsonProperty("message") String message,
        /** 嵌套子 Agent，目前暂未使用，仅预留扩展；空列表表示无，不会为 null */
        @JsonProperty("subAgent") List<SubAgentResult> subAgent,
        /** 本次调用子 Agent 的逐轮 LLM 明细；规划阶段为空，执行阶段才有值 */
        @JsonProperty("calls") List<AgentCall> calls
) {
    public SubAgentResult {
        if (subAgent == null) subAgent = List.of();
        if (calls == null) calls = List.of();
        if (toolHint == null) toolHint = "none";
        if (message == null) message = "";
    }

    /** 成功执行的子 Agent 结果 */
    public static SubAgentResult ok(String targetAgent, String toolHint, List<AgentCall> calls) {
        return new SubAgentResult(0.95, targetAgent, toolHint, "", List.of(), calls);
    }

    /** 成功执行的子 Agent 结果（带自定义置信度） */
    public static SubAgentResult ok(double confidence, String targetAgent, String toolHint, List<AgentCall> calls) {
        return new SubAgentResult(confidence, targetAgent, toolHint, "", List.of(), calls);
    }

    /**
     * 规划阶段专用：保留子任务意图（intent），供执行阶段作为该子 Agent 的输入提示。
     *
     * <p>注意 message 在 agent-change-01 里兼作「意图」字段：规划时存 intent，
     * 执行时由 {@code AiConversationService#executeSubAgents} 取它当子 Agent 的问题。
     * 不提供这个重载的话，plan 解析完 intent 就丢了，下游只能退回用用户原话，
     * 导致同一个 Agent 被多个子任务重复调用同一份完整输入，甚至来回重复调工具。</p>
     */
    public static SubAgentResult planned(double confidence, String targetAgent,
                                         String toolHint, String intent, List<AgentCall> calls) {
        return new SubAgentResult(confidence, targetAgent, toolHint, intent, List.of(), calls);
    }

    /** 需要追问用户的子 Agent 结果 */
    public static SubAgentResult needInput(String targetAgent, String message, List<AgentCall> calls) {
        return new SubAgentResult(0.9, targetAgent, "none", message, List.of(), calls);
    }

    /** 失败结果：置信度 0、toolHint=none、calls 空；错误原因经 message 携带给上层汇总 */
    public static SubAgentResult error(String targetAgent, String errorMessage) {
        return new SubAgentResult(0.0, targetAgent, "none", errorMessage, List.of(), List.of());
    }
}