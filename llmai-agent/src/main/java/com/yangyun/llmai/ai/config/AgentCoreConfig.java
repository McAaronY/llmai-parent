package com.yangyun.llmai.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import com.yangyun.llmai.ai.tool.ToolFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 模块核心 Bean 装配：函数工厂 + 记忆相关配置绑定。
 */
@Configuration
@EnableConfigurationProperties(SemanticMemoryProperties.class)
public class AgentCoreConfig {

    /** 函数（工具）工厂：注解扫描 + HTTP 动态注册统一收口 */
    @Bean
    public ToolFactory toolFactory(ObjectMapper objectMapper) {
        return new ToolFactory(objectMapper);
    }
}
