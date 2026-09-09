package com.yangyun.llmai.ai.memory;

import java.time.LocalDateTime;

/**
 * 异常记录（记忆实体里的第三块内容）。
 *
 * <p>记录「哪个会话、哪个 Agent、在哪一步、因为什么失败」，供语义记忆总结时参考，
 * 也方便运维按 sessionId 追一整条链路的失败原因。</p>
 *
 * @param sessionId 会话 ID
 * @param agentName Agent 名（意图识别用 {@code __intent_router__}）
 * @param stage     失败发生在哪一步，例如「Agent 调用」「工具调用超轮次」「意图识别降级」
 * @param error     异常摘要（异常类名 + message，或大模型给出的原因）
 * @param at        发生时间
 */
public record MemoryExceptionRecord(
        String sessionId,
        String agentName,
        String stage,
        String error,
        LocalDateTime at
) {
    public static MemoryExceptionRecord of(String sessionId, String agentName, String stage, String error) {
        return new MemoryExceptionRecord(sessionId, agentName, stage,
                error == null ? "unknown" : truncate(error), LocalDateTime.now());
    }

    /** 只留关键信息，堆栈交给日志系统 */
    private static String truncate(String error) {
        String text = error.replace('\n', ' ').trim();
        return text.length() <= 500 ? text : text.substring(0, 500) + "...";
    }
}
