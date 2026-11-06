package com.yangyun.llmai.ai.tool.builtin;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link OkHttpImageGateway#maskForLog} 的回归测试。
 *
 * <p>背景：第一版用正则 {@code "((?:[^"\\]|\\.){160,})"} 抓长字符串，
 * 结果请求体里带 1MB+ 的 base64 参考图时，JDK 正则的无界量词按字符递归，
 * 真连图生图测试直接 StackOverflowError。改成线性扫描后，用这两个用例把它钉住。</p>
 */
@DisplayName("出图请求日志脱敏：长字符串压成长度占位，巨量输入也不崩")
class OkHttpImageGatewayTest {

    @Test
    @DisplayName("短 JSON 原样保留（阈值内的字段不误伤）")
    void shortJsonUntouched() {
        String json = "{\"model\":\"agnes-image-2.5-flash\",\"prompt\":\"一只柴犬\",\"n\":1}";
        assertThat(OkHttpImageGateway.maskForLog(json)).isEqualTo(json);
    }

    @Test
    @DisplayName("超长字符串字段（base64 典型形态）换成长度占位，密钥/正文都不外泄")
    void longStringValueIsMasked() {
        String json = "{\"prompt\":\"正常描述\",\"image\":\"" + "A".repeat(2000) + "\"}";

        String masked = OkHttpImageGateway.maskForLog(json);

        assertThat(masked).contains("\"<len=2000 字符已省略>\"").doesNotContain("AAAA");
        assertThat(masked.length()).isLessThan(2500);
    }

    @Test
    @DisplayName("几 MB 的 base64：只走一遍扫描，不递归、不栈溢出")
    void megabyteStringDoesNotOverflow() {
        String huge = "{\"image\":\"" + "B".repeat(2_000_000) + "\"}";

        String masked = OkHttpImageGateway.maskForLog(huge);

        // 能走到这行就说明没崩；结果应是长度占位 + 整体截断，绝不可能把 2MB 原样带出来
        assertThat(masked).contains("\"<len=2000000 字符已省略>\"");
        assertThat(masked.length()).isLessThan(2100);
        assertThat(masked).doesNotContain("BBBBBB");
    }
}