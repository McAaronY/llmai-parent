package com.yangyun.llmai.ai.goal;

/**
 * 目标判断结果
 * <p>
 * 对应 learn-claude-code s17: Goal Loop
 * 独立判断器审查对话历史，决定是否继续
 */
public record GoalJudgement(
        boolean shouldContinue,      // 是否继续
        String reason,               // 判断理由
        String nextActionHint,       // 下一步建议
        boolean goalAchieved,        // 目标是否达成
        boolean goalImpossible       // 目标是否不可能
) {
    public static GoalJudgement continueWith(String reason, String nextActionHint) {
        return new GoalJudgement(true, reason, nextActionHint, false, false);
    }

    public static GoalJudgement achieved(String reason) {
        return new GoalJudgement(false, reason, null, true, false);
    }

    public static GoalJudgement impossible(String reason) {
        return new GoalJudgement(false, reason, null, false, true);
    }

    public static GoalJudgement stop(String reason) {
        return new GoalJudgement(false, reason, null, false, false);
    }
}