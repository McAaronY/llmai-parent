package com.yangyun.llmai.ai.cron;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cron Scheduler 模块自动配置
 */
@Configuration
public class CronAutoConfiguration {

    @Bean
    public CronTool cronTool(CronScheduler cronScheduler, ObjectMapper objectMapper) {
        return new CronTool(cronScheduler, objectMapper);
    }

    @Bean
    public ToolDefinition cronToolDefinition(CronTool cronTool) {
        return ToolDefinition.builder("cron_schedule", "定时任务管理：Cron 表达式调度")
                .sync(true)
                .executor(ToolExecutor.BACKEND)
                .handler(cronTool)
                .build();
    }
}
