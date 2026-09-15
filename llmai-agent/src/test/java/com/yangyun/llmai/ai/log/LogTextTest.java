package com.yangyun.llmai.ai.log;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 日志截断开关测试：dev（=0）必须全量，prod（>0）统一上限，-1 退回调用点默认。
 */
class LogTextTest {

    private static final String LONG_TEXT = "字".repeat(500);

    @AfterEach
    void restoreDevDefault() {
        LogText.configure(0);
    }

    @Test
    @DisplayName("默认（llm.log.max-payload-chars=0）不截断：日志里就是原文")
    void fullPayloadByDefault() {
        LogText.configure(0);

        assertThat(LogText.isFullPayload()).isTrue();
        assertThat(LogText.cut(LONG_TEXT, 2000)).isEqualTo(LONG_TEXT);
        assertThat(LogText.cut(LONG_TEXT)).isEqualTo(LONG_TEXT);
        assertThat(LogText.cut(null)).isEmpty();
    }

    @Test
    @DisplayName("配置 >0 时所有调用点统一按该上限截断，并写明原文长度")
    void globalCapOverridesCallSiteDefault() {
        LogText.configure(100);

        String cut = LogText.cut(LONG_TEXT, 2000);

        assertThat(cut).startsWith("字".repeat(100));
        assertThat(cut).contains("原文 500 字符").contains("llm.log.max-payload-chars");
        assertThat(LogText.isFullPayload()).isFalse();
    }

    @Test
    @DisplayName("配置 -1 时退回各调用点自己的默认上限")
    void minusOneUsesCallSiteDefault() {
        LogText.configure(-1);

        assertThat(LogText.cut(LONG_TEXT, 200))
                .startsWith("字".repeat(200))
                .contains("原文 500 字符");
        // 调用点没给默认值 → 不截断
        assertThat(LogText.cut(LONG_TEXT)).isEqualTo(LONG_TEXT);
    }

    @Test
    @DisplayName("未超上限的文本原样返回，不加任何后缀")
    void shortTextUntouched() {
        LogText.configure(1000);

        assertThat(LogText.cut("短文本", 200)).isEqualTo("短文本");
    }
}
