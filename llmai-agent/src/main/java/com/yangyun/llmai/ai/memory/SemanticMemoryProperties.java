package com.yangyun.llmai.ai.memory;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 语义记忆配置。
 *
 * <pre>
 * llm:
 *   semantic-memory:
 *     enabled: true            # 关闭后完全退化成「滑动窗口记忆」
 *     async-enabled: true      # 模型当轮没总结时，是否异步再问一次整理语义记忆
 *     max-facts: 8             # 单轮回带的 关键事实 / 待办 各最多几条
 *     max-chars: 400           # 单个字段最多多少字
 *     max-summary-chars: 2000  # 累计总结（整场对话）最多多少字
 *     max-turns: 20            # 逐轮问答要点最多累计几轮（超出的丢最旧）
 *     max-history-facts: 30    # 累计关键事实最多保留几条
 *     max-history-chars: 4000  # 提交给大模型的那条历史语义消息最多多少字
 *     async-config-key: ""     # 异步总结用的模型配置键；留空 = 用 Agent 自己的模型配置
 * </pre>
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "llm.semantic-memory")
public class SemanticMemoryProperties {

    /** 是否启用语义记忆 */
    private boolean enabled = true;

    /** 模型当轮没回带语义记忆时，是否异步补写 */
    private boolean asyncEnabled = true;

    /** 单轮回带的关键事实 / 下一步 各最多保留几条 */
    private int maxFacts = 8;

    /** 单字段最大字符数 */
    private int maxChars = 400;

    /** 累计总结（整场对话的语义）最大字符数 */
    private int maxSummaryChars = 2000;

    /** 逐轮问答要点最多累计多少轮（超出的丢最旧，靠累计总结兜住早期信息） */
    private int maxTurns = 20;

    /** 累计关键事实最多保留几条 */
    private int maxHistoryFacts = 30;

    /** 提交给大模型的历史语义消息最多多少字 */
    private int maxHistoryChars = 4000;

    /** 异步总结使用的模型配置键（llm.agents.&lt;key&gt;）；留空则沿用本轮 Agent 的模型配置 */
    private String asyncConfigKey = "";

    /**
     * 异步总结这一次请求最多允许模型输出多少 token。
     *
     * <p>原来写死 512，2026-09-16 现场日志里 {@code finish_reason=length}：
     * 模型正在写 facts 数组就被截断，整段语义记忆 JSON 解析失败 → 本轮上下文丢失。
     * 总结块要装累计 summary + 最多 8 条 facts，1500 才够；<=0 表示不改模型配置的原值。</p>
     */
    private int summarizerMaxTokens = 1500;

    /** 生成长度预算，交给 {@link SemanticMemory#applyBudget} 与累计合并使用 */
    public SemanticMemoryBudget budget() {
        return new SemanticMemoryBudget(maxFacts, maxChars, maxSummaryChars,
                maxTurns, maxHistoryFacts, maxHistoryChars);
    }
}
