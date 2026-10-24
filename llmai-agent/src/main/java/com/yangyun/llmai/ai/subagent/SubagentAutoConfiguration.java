package com.yangyun.llmai.ai.subagent;

import com.yangyun.llmai.ai.tool.ToolDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Subagent 模块自动配置
 */
@Configuration
public class SubagentAutoConfiguration {

    @Bean
    public SubagentTool subagentTool(SubagentExecutor subagentExecutor, com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new SubagentTool(subagentExecutor, objectMapper);
    }

    @Bean
    public ToolDefinition subagentToolDefinition(SubagentTool subagentTool) {
        return ToolDefinition.builder("task", "派出子 Agent 执行独立子任务")
                .sync(true)
                .executor(com.yangyun.llmai.ai.tool.ToolExecutor.BACKEND)
                .handler(subagentTool)
                .build();
    }
}
