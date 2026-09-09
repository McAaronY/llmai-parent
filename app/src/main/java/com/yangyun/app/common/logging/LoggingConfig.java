package com.yangyun.app.common.logging;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 访问日志 Filter 注册（不作为 Bean 暴露，避免被 Spring Security 重复挂载）。
 */
@Configuration
public class LoggingConfig {

    @Bean
    public FilterRegistrationBean<AccessLogFilter> accessLogFilterRegistration() {
        FilterRegistrationBean<AccessLogFilter> registration =
                new FilterRegistrationBean<>(new AccessLogFilter());
        registration.addUrlPatterns("/*");
        registration.setOrder(Integer.MIN_VALUE + 100);
        registration.setName("accessLogFilter");
        return registration;
    }
}
