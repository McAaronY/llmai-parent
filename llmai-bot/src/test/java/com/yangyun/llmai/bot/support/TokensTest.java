package com.yangyun.llmai.bot.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tokens 工具测试：哈希稳定性与脱敏规则。
 */
class TokensTest {

    @Test
    @DisplayName("sha256 应输出标准摘要（abc 向量）")
    void sha256KnownVector() {
        assertThat(Tokens.sha256("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    @DisplayName("sha256 相同输入结果一致，不同输入结果不同")
    void sha256Deterministic() {
        String a = Tokens.sha256("123456:AQ-token-alpha");
        assertThat(a).isEqualTo(Tokens.sha256("123456:AQ-token-alpha"));
        assertThat(a).isNotEqualTo(Tokens.sha256("123456:AQ-token-beta"));
    }

    @Test
    @DisplayName("sha256 空值返回空串")
    void sha256Empty() {
        assertThat(Tokens.sha256(null)).isEmpty();
        assertThat(Tokens.sha256("")).isEmpty();
    }

    @Test
    @DisplayName("mask 只保留尾号 6 位")
    void maskKeepsTailOnly() {
        String token = "123456789:AAF-very-long-secret";
        String masked = Tokens.mask(token);
        assertThat(masked).startsWith("***");
        assertThat(masked).endsWith(token.substring(token.length() - 6));
        assertThat(masked).doesNotContain("AAF");
    }

    @Test
    @DisplayName("mask 空值安全")
    void maskEmptySafe() {
        assertThat(Tokens.mask(null)).isEqualTo("(empty)");
        assertThat(Tokens.mask("")).isEqualTo("(empty)");
    }

    @Test
    @DisplayName("tail 截断超长文本并追加省略号")
    void tailTruncates() {
        assertThat(Tokens.tail("hello", 10)).isEqualTo("hello");
        assertThat(Tokens.tail("0123456789ABC", 10))
                .isEqualTo("0123456789…")
                .hasSize(11);
        assertThat(Tokens.tail(null, 5)).isEmpty();
    }
}
