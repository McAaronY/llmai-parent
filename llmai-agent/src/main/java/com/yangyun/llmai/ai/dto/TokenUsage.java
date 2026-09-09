package com.yangyun.llmai.ai.dto;

import java.util.List;

/**
 * 一次 LLM 调用的 token 用量（可跨多轮工具调用累计）。
 *
 * <p>各字段允许为 {@code null}（供应商未返回对应字段时不参与累计），仅对非 null 值做累加。</p>
 *
 * <p>典型计算方式：
 * <pre>
 *   billable = promptTokens - cachedTokens + completionTokens
 * </pre>
 * </p>
 */
public record TokenUsage(
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        Integer cachedTokens
) {
    public static final TokenUsage EMPTY = new TokenUsage(null, null, null, null);

    /** 累加：仅在对方非 null 时纳入，返回新对象（不可变）。 */
    public TokenUsage add(TokenUsage other) {
        if (other == null || other.equals(EMPTY)) {
            return this;
        }
        return new TokenUsage(
                addOrNull(promptTokens, other.promptTokens),
                addOrNull(completionTokens, other.completionTokens),
                addOrNull(totalTokens, other.totalTokens),
                addOrNull(cachedTokens, other.cachedTokens)
        );
    }

    private static Integer addOrNull(Integer a, Integer b) {
        if (a == null) return b;
        if (b == null) return a;
        return a + b;
    }

    /** 累加多条 Usage（OpenAI 标准 Usage record），跳过 null 项。 */
    public static TokenUsage sum(List<TokenUsage> list) {
        TokenUsage acc = EMPTY;
        for (TokenUsage u : list) {
            acc = acc.add(u);
        }
        return acc;
    }

    @Override
    public String toString() {
        return "TokenUsage{prompt=" + promptTokens
                + ", completion=" + completionTokens
                + ", total=" + totalTokens
                + ", cached=" + cachedTokens + "}";
    }
}
