package com.yangyun.llmai.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.log.LogPayloadConfigurer;
import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import com.yangyun.llmai.ai.tool.ToolFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 模块核心 Bean 装配：函数工厂 + 记忆/工具缓存配置绑定 + 日志截断开关。
 */
@Configuration
@Slf4j
@EnableConfigurationProperties({SemanticMemoryProperties.class, ToolCacheProperties.class, HttpToolProperties.class})
public class AgentCoreConfig {

    /**
     * 函数（工具）工厂：注解扫描 + HTTP 动态注册统一收口，并带上 functionCall 结果缓存配置。
     */
    @Bean
    public ToolFactory toolFactory(ObjectMapper objectMapper, ToolCacheProperties toolCacheProperties,
                                   AgentConfigProperties agentProperties) {
        return new ToolFactory(objectMapper, toolCacheProperties, agentProperties.getTool());
    }

    /**
     * 把 {@code llm.log.max-payload-chars} 应用到日志工具上。
     *
     * <p>dev 配 0（不截断，prompt/响应全量落日志），prod 建议 2000。</p>
     */
    @Bean
    public LogPayloadConfigurer logPayloadConfigurer(AgentConfigProperties props) {
        return new LogPayloadConfigurer(props.getLog().getMaxPayloadChars());
    }
}
