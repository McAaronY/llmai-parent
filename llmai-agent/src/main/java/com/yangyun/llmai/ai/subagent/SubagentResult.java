package com.yangyun.llmai.ai.subagent;

/**
 * 子 Agent 执行结果
 */
public record SubagentResult(
    String agentName,
    String summary,
    int rounds,
    boolean success,
    String errorMessage
) {
    public static SubagentResult ok(String agentName, String summary, int rounds) {
        return new SubagentResult(agentName, summary, rounds, true, null);
    }

    public static SubagentResult error(String agentName, String errorMessage) {
        return new SubagentResult(agentName, null, 0, false, errorMessage);
    }
}
