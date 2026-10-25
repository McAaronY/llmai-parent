package com.yangyun.llmai.ai.goal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * 测试类 - 检查配置是否被扫描
 */
@Configuration
public class TestConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TestConfiguration.class);

    @Bean
    public TestBean testBean() {
        log.info("🎉 ✅ TestConfiguration 已加载 - TestBean 创建");
        return new TestBean();
    }
}

class TestBean {
}