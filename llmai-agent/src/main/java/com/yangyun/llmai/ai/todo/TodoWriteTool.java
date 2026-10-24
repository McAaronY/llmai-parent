package com.yangyun.llmai.ai.todo;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.ai.tool.ToolHandler;
import com.yangyun.llmai.ai.tool.ToolMeta;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Todo 写入工具处理器
 */
@Component
public class TodoWriteTool implements ToolHandler {

    private static final Logger log = LoggerFactory.getLogger(TodoWriteTool.class);

    private final TodoManager todoManager;
    private final ObjectMapper objectMapper;

    public TodoWriteTool(TodoManager todoManager, ObjectMapper objectMapper) {
        this.todoManager = todoManager;
        this.objectMapper = objectMapper;
    }

    public static ToolMeta meta() {
        return new ToolMeta(
                "todo_write",
                "创建或更新结构化待办列表。复杂任务开始前必须先列出步骤。执行中实时更新状态：in_progress 只能有一个，完成即标 completed。",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "items", Map.of(
                                        "type", "array",
                                        "items", Map.of(
                                                "type", "object",
                                                "properties", Map.of(
                                                        "id", Map.of("type", "string", "description", "唯一标识"),
                                                        "content", Map.of("type", "string", "description", "任务描述"),
                                                        "status", Map.of("type", "string", "enum", List.of("pending", "in_progress", "completed")),
                                                        "activeForm", Map.of("type", "string", "description", "进行时描述，如'正在查询...'")
                                                ),
                                                "required", List.of("id", "content", "status", "activeForm")
                                        )
                                )
                        ),
                        "required", List.of("items")
                ),
                List.of(),
                ToolExecutor.BACKEND
        );
    }

    @Override
    public Object invoke(String argsJson) throws Exception {
        return execute(objectMapper.readValue(argsJson,
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {}), "unknown");
    }

    public ToolOutcome execute(Map<String, Object> args, String agentName) {
        try {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> itemsMap = (List<Map<String, Object>>) args.get("items");
            if (itemsMap == null) return ToolOutcome.error("参数 items 不能为空");

            List<TodoItem> items = new java.util.ArrayList<>();
            for (Map<String, Object> itemMap : itemsMap) {
                String id = String.valueOf(itemMap.get("id"));
                String content = String.valueOf(itemMap.get("content"));
                String statusStr = String.valueOf(itemMap.get("status"));
                String activeForm = String.valueOf(itemMap.get("activeForm"));

                TodoStatus status = switch (statusStr.toLowerCase()) {
                    case "in_progress" -> TodoStatus.IN_PROGRESS;
                    case "completed" -> TodoStatus.COMPLETED;
                    default -> TodoStatus.PENDING;
                };
                items.add(new TodoItem(id, content, status, activeForm));
            }

            String rendered = todoManager.updateTodos(agentName, items);
            return ToolOutcome.ok(rendered);

        } catch (IllegalArgumentException e) {
            log.warn("⚠️ Todo 参数校验失败: {}", e.getMessage());
            return ToolOutcome.error("参数错误: " + e.getMessage());
        } catch (Exception e) {
            log.error("❌ Todo 执行异常", e);
            return ToolOutcome.error("执行失败: " + e.getMessage());
        }
    }
}
