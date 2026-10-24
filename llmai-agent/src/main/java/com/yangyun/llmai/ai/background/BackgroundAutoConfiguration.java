package com.yangyun.llmai.ai.background;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Background Tasks 模块自动配置
 */
@Configuration
public class BackgroundAutoConfiguration {

    @Bean
    public BackgroundTool backgroundTool(BackgroundTaskService backgroundTaskService, ObjectMapper objectMapper) {
        return new BackgroundTool(backgroundTaskService, objectMapper);
    }

    @Bean
    public ToolDefinition backgroundToolDefinition(BackgroundTool backgroundTool) {
        return ToolDefinition.builder("background_run", "后台任务管理：异步执行长时间命令")
                .sync(true)
                .executor(ToolExecutor.BACKEND)
                .handler(backgroundTool)
                .build();
    }
}
