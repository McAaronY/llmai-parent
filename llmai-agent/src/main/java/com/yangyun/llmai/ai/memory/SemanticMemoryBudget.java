package com.yangyun.llmai.ai.memory;

/**
 * 语义记忆的长度预算：限制「累计总结」能长到什么程度，防止 prompt 被越写越长。
 *
 * <p>由 {@link SemanticMemoryProperties#budget()} 从配置生成，
 * 调用 {@link SemanticMemory#applyBudget} / {@link SemanticMemory#accumulateFrom} 时传进去。</p>
 *
 * @param maxItems        单轮回带的 关键事实/待办 各最多几条
 * @param maxChars        单个文本字段最多多少字
 * @param maxSummaryChars 「累计总结」最多多少字（整场对话的语义都浓缩在这里）
 * @param maxTurns        逐轮问答要点最多保留几轮（超出的丢最旧）
 * @param maxHistoryFacts 累计关键事实最多保留几条
 * @param maxHistoryChars 提交给大模型的那条历史语义消息最多多少字
 */
public record SemanticMemoryBudget(int maxItems,
                                   int maxChars,
                                   int maxSummaryChars,
                                   int maxTurns,
                                   int maxHistoryFacts,
                                   int maxHistoryChars) {

    /** 累计类字段的下限保护：配置写小了也不会退化成「只剩本轮」 */
    public SemanticMemoryBudget {
        maxItems = atLeast(maxItems, 1);
        maxChars = atLeast(maxChars, 80);
        maxSummaryChars = atLeast(maxSummaryChars, maxChars);
        maxTurns = atLeast(maxTurns, 2);
        maxHistoryFacts = atLeast(maxHistoryFacts, maxItems);
        maxHistoryChars = atLeast(maxHistoryChars, maxSummaryChars + 200);
    }

    private static int atLeast(int value, int min) {
        return value < min ? min : value;
    }
}
