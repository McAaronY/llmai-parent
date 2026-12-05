package com.yangyun.app.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.springframework.format.support.DefaultFormattingConversionService;

/** 验证 WebMvcConfig 注册的 ISO 8601 日期格式解析器 */
class WebMvcConfigTest {

  @Test
  void shouldParseIso8601DateStrings() {
    // 创建转换服务并注册我们的配置
    DefaultFormattingConversionService conversionService = new DefaultFormattingConversionService();
    WebMvcConfig config = new WebMvcConfig();
    config.addFormatters(conversionService);

    // 测试各种 ISO 8601 格式
    String[] isoFormats = {
      "2026-12-03T16:00:00.000Z", // 标准 ISO_INSTANT 带毫秒 Z
      "2026-12-03T16:00:00Z", // 标准 ISO_INSTANT 无毫秒 Z
      "2026-12-03T16:00:00.000+00:00", // 带时区偏移
      "2026-12-03T16:00:00+00:00", // 带时区偏移无毫秒
      "2026-12-03T24:00:00.000+08:00" // 东八区
    };

    for (String isoFormat : isoFormats) {
      Date parsed = conversionService.convert(isoFormat, Date.class);
      assertThat(parsed).as("解析格式: %s", isoFormat).isNotNull();
      System.out.printf("输入: %s -> 解析: %s (Instant: %s)%n", isoFormat, parsed, parsed.toInstant());
    }
  }

  @Test
  void shouldPrintDateAsIso8601() {
    DefaultFormattingConversionService conversionService = new DefaultFormattingConversionService();
    WebMvcConfig config = new WebMvcConfig();
    config.addFormatters(conversionService);

    Date date = Date.from(Instant.parse("2026-12-03T16:00:00.000Z"));
    String formatted = conversionService.convert(date, String.class);
    assertThat(formatted).isNotEmpty();
    System.out.println("格式化输出: " + formatted);
  }

  @Test
  void shouldHandleNullAndEmpty() {
    DefaultFormattingConversionService conversionService = new DefaultFormattingConversionService();
    WebMvcConfig config = new WebMvcConfig();
    config.addFormatters(conversionService);

    assertThat(conversionService.convert((String) null, Date.class)).isNull();
    assertThat(conversionService.convert("", Date.class)).isNull();
  }
}
