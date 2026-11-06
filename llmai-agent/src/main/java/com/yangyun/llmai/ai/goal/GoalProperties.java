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

    /**
     * 停滞检测：连续多少轮「回答内容 + 已执行工具签名」完全没变化就停止续轮。
     *
     * <p>阀值不能只看 {@link #maxAutoContinues}：模型有时会反复产出同样的空回答，
     * 每轮都消耗一次 LLM 调用，直到把 10 轮额度烧完,用户要干等很久。
     * 默认 2 表示「第一轮无进展只记下，第二轮还没进展就判死」。</p>
     */
    private int maxNoProgressRounds = 2;

    /**
     * 整个 Goal Loop 的时间预算（毫秒），超过就不再续轮。
     *
     * <p>续轮次数限住了 LLM 调用次数，但单次调用可以很慢（超时重试、大上下文），
     * 光靠次数兜不住用户等待时长，所以再加一道墙。默认 3 分钟。</p>
     */
    private long maxAutoContinueMillis = 180_000L;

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

    public int getMaxNoProgressRounds() {
        return maxNoProgressRounds;
    }

    public void setMaxNoProgressRounds(int maxNoProgressRounds) {
        this.maxNoProgressRounds = maxNoProgressRounds;
    }

    public long getMaxAutoContinueMillis() {
        return maxAutoContinueMillis;
    }

    public void setMaxAutoContinueMillis(long maxAutoContinueMillis) {
        this.maxAutoContinueMillis = maxAutoContinueMillis;
    }
}