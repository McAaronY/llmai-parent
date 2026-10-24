package com.yangyun.llmai.ai.task;

import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import com.yangyun.llmai.ai.tool.ToolMeta;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Task System 模块自动配置
 */
@Configuration
public class TaskAutoConfiguration {

    @Bean
    public TaskTool taskTool(TaskService taskService, com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new TaskTool(taskService, objectMapper);
    }

    @Bean
    public ToolDefinition taskToolDefinition(TaskTool taskTool) {
        return ToolDefinition.builder("task", "任务管理工具：创建、查询、认领、更新、删除任务")
                .sync(true)
                .executor(com.yangyun.llmai.ai.tool.ToolExecutor.BACKEND)
                .handler(taskTool)
                .build();
    }
}
