package com.yangyun.llmai.ai.todo;

import com.yangyun.llmai.ai.tool.ToolExecutor;
import com.yangyun.llmai.ai.tool.ToolMeta;
import com.yangyun.llmai.ai.tool.ToolFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.util.List;

/**
 * Todo 模块自动配置
 */
@Configuration
@ConditionalOnProperty(prefix = "llm.todo", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TodoAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TodoAutoConfiguration.class);

    private final ToolFactory toolFactory;
    @Autowired
    @Lazy
    private TodoWriteTool todoWriteTool;

    @Autowired
    public TodoAutoConfiguration(@Lazy ToolFactory toolFactory) {
        this.toolFactory = toolFactory;
    }

    @Bean
    public TodoManager todoManager() {
        return new TodoManager();
    }

    @Bean
    public TodoWriteTool todoWriteTool(TodoManager todoManager, com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
        return new TodoWriteTool(todoManager, objectMapper);
    }

    @PostConstruct
    public void registerTodoTool() {
        ToolMeta meta = todoWriteTool.meta();
        String schemaJson;
        try {
            schemaJson = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(meta.parametersSchema());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new RuntimeException("todo_write 工具注册失败: 参数schema序列化异常", e);
        }
        toolFactory.registerDynamic(
                "todo_write",
                meta.description(),
                schemaJson,
                List.of(),
                false,
                meta.executor(),
                todoWriteTool
        );
        log.info("✅ 注册工具: todo_write");
    }
}