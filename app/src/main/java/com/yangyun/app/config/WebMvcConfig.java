package com.yangyun.app.config;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.Formatter;
import org.springframework.format.FormatterRegistry;
import org.springframework.format.datetime.standard.DateTimeFormatterRegistrar;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置：统一日期时间格式解析，支持 ISO 8601 格式（如 2026-12-03T16:00:00.000Z） 解决 @RequestParam java.util.Date
 * 无法绑定 ISO 8601 字符串的问题
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

  @Override
  public void addFormatters(FormatterRegistry registry) {
    DateTimeFormatterRegistrar registrar = new DateTimeFormatterRegistrar();
    // 使用 ISO_INSTANT 解析器，支持带时区的 ISO 8601 格式（如 2026-12-03T16:00:00.000Z）
    registrar.setUseIsoFormat(true);
    registrar.registerFormatters(registry);

    // 额外注册 java.util.Date 的 ISO 8601 格式支持
    // ISO_INSTANT 对应格式：yyyy-MM-dd'T'HH:mm:ss.SSSXXX
    registry.addFormatterForFieldType(Date.class, new IsoDateFormatter());
  }

  /** ISO 8601 日期格式解析器（支持带时区的格式，如 2026-12-03T16:00:00.000Z） */
  private static class IsoDateFormatter implements Formatter<Date> {

    private static final String ISO_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX";
    private static final String ISO_PATTERN_NO_MILLIS = "yyyy-MM-dd'T'HH:mm:ssXXX";
    private static final String ISO_PATTERN_Z = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'";
    private static final String ISO_PATTERN_Z_NO_MILLIS = "yyyy-MM-dd'T'HH:mm:ss'Z'";

    @Override
    public Date parse(String text, Locale locale) throws ParseException {
      if (text == null || text.isEmpty()) {
        return null;
      }
      // 尝试多种 ISO 8601 变体
      String[] patterns = {
        ISO_PATTERN, ISO_PATTERN_NO_MILLIS, ISO_PATTERN_Z, ISO_PATTERN_Z_NO_MILLIS
      };
      for (String pattern : patterns) {
        try {
          SimpleDateFormat sdf = new SimpleDateFormat(pattern, Locale.getDefault());
          sdf.setLenient(false);
          return sdf.parse(text);
        } catch (ParseException ignored) {
          // 尝试下一个模式
        }
      }
      // 最后尝试用 JDK 内置的 ISO_INSTANT 解析（Java 8+）
      try {
        return Date.from(java.time.Instant.parse(text));
      } catch (Exception e) {
        throw new ParseException("无法解析日期格式: " + text, 0);
      }
    }

    @Override
    public String print(Date object, Locale locale) {
      if (object == null) {
        return "";
      }
      SimpleDateFormat sdf = new SimpleDateFormat(ISO_PATTERN, Locale.getDefault());
      return sdf.format(object);
    }
  }
}
