package com.yangyun.llmai.ai.goal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Goal Loop 配置属性
 */
@Component
@ConfigurationProperties(prefix = "llm.goal")
public class GoalProperties {

    /**
     * 是否启用目标循环
     */
    private boolean enabled = true;

    /**
     * 判断器模型（可用更小/更快的模型）
     */
    private String judgeModel = "";

    /**
     * 最大自动续轮次数
     */
    private int maxAutoContinues = 10;

    /**
     * 检查间隔（轮数）
     */
    private int checkIntervalRounds = 1;

    /**
     * 仅在工具调用后评估 Goal（纯文本回答不评估，避免简单问候多轮判断）
     */
    private boolean onlyOnToolUse = true;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getJudgeModel() {
        return judgeModel;
    }

    public void setJudgeModel(String judgeModel) {
        this.judgeModel = judgeModel;
    }

    public int getMaxAutoContinues() {
        return maxAutoContinues;
    }

    public void setMaxAutoContinues(int maxAutoContinues) {
        this.maxAutoContinues = maxAutoContinues;
    }

    public int getCheckIntervalRounds() {
        return checkIntervalRounds;
    }

    public void setCheckIntervalRounds(int checkIntervalRounds) {
        this.checkIntervalRounds = checkIntervalRounds;
    }

    public boolean isOnlyOnToolUse() {
        return onlyOnToolUse;
    }

    public void setOnlyOnToolUse(boolean onlyOnToolUse) {
        this.onlyOnToolUse = onlyOnToolUse;
    }
}