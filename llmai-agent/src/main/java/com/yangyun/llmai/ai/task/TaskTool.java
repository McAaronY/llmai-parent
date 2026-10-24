package com.yangyun.llmai.ai.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolHandler;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Task 工具：任务创建、查询、认领、更新
 */
@Component
public class TaskTool implements ToolHandler {

    private static final Logger log = LoggerFactory.getLogger(TaskTool.class);

    private final TaskService taskService;
    private final ObjectMapper objectMapper;

    public TaskTool(TaskService taskService, ObjectMapper objectMapper) {
        this.taskService = taskService;
        this.objectMapper = objectMapper;
    }

    @Override
    public Object invoke(String argsJson) throws Exception {
        Map<String, Object> args = parseArgs(argsJson);
        String action = extractRequired(args, "action", "action 不能为空");

        return switch (action) {
            case "create" -> handleCreate(args);
            case "get" -> handleGet(args);
            case "update" -> handleUpdate(args);
            case "list" -> handleList(args);
            case "claim" -> handleClaim(args);
            case "delete" -> handleDelete(args);
            default -> ToolOutcome.terminal("未知 action: '" + action + "'，支持: create/get/update/list/claim/delete");
        };
    }

    private ToolOutcome handleCreate(Map<String, Object> args) {
        String subject = extractRequired(args, "subject", "subject 不能为空");
        String description = (String) args.get("description");
        String createdBy = (String) args.get("createdBy");

        TaskRecord record = taskService.create(subject, description, createdBy);
        return ToolOutcome.ok(renderTask(record));
    }

    private ToolOutcome handleGet(Map<String, Object> args) {
        int id = extractRequiredInt(args, "id", "id 不能为空");
        TaskRecord record = taskService.get(id);
        if (record == null) {
            return ToolOutcome.error("任务不存在: id=" + id);
        }
        return ToolOutcome.ok(renderTask(record));
    }

    private ToolOutcome handleUpdate(Map<String, Object> args) {
        int id = extractRequiredInt(args, "id", "id 不能为空");
        String statusStr = (String) args.get("status");
        TaskStatus status = statusStr == null ? null : TaskStatus.valueOf(statusStr.toUpperCase());

        @SuppressWarnings("unchecked")
        List<Integer> addBlocked = (List<Integer>) args.get("add_blocked_by");
        @SuppressWarnings("unchecked")
        List<Integer> removeBlocked = (List<Integer>) args.get("remove_blocked_by");

        TaskRecord updated = taskService.update(id, status, addBlocked, removeBlocked);
        if (updated == null) {
            return ToolOutcome.error("任务不存在: id=" + id);
        }
        return ToolOutcome.ok("任务 " + id + " 已更新为 " + updated.status());
    }

    private ToolOutcome handleList(Map<String, Object> args) {
        String statusFilter = (String) args.get("status");
        List<TaskRecord> tasks;
        if (statusFilter != null) {
            tasks = taskService.listByStatus(TaskStatus.valueOf(statusFilter.toUpperCase()));
        } else {
            tasks = taskService.listAll();
        }
        return ToolOutcome.ok(tasks.isEmpty() ? "暂无任务" : tasks.stream()
                .map(TaskTool::renderTask)
                .collect(Collectors.joining("\n")));
    }

    private ToolOutcome handleClaim(Map<String, Object> args) {
        int id = extractRequiredInt(args, "id", "id 不能为空");
        String agentName = (String) args.get("agentName");
        TaskRecord claimed = taskService.claim(id, agentName);
        if (claimed == null) {
            return ToolOutcome.error("任务 " + id + " 不可认领（不存在或已被认领）");
        }
        return ToolOutcome.ok("已认领任务 " + id + ": " + claimed.subject());
    }

    private ToolOutcome handleDelete(Map<String, Object> args) {
        int id = extractRequiredInt(args, "id", "id 不能为空");
        boolean deleted = taskService.delete(id);
        if (!deleted) {
            return ToolOutcome.error("任务不存在: id=" + id);
        }
        return ToolOutcome.ok("任务 " + id + " 已删除");
    }

    private static String renderTask(TaskRecord task) {
        return """
                [#%d] %s
                状态: %s | 负责人: %s
                依赖: %s
                描述: %s
                创建: %s""".formatted(
                task.id(), task.subject(), task.status(),
                task.owner() != null ? task.owner() : "未分配",
                task.blockedBy().isEmpty() ? "无" : task.blockedBy().toString(),
                task.description() != null ? task.description() : "",
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date(task.createdAt()))
        );
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseArgs(String argsJson) throws Exception {
        if (argsJson == null || argsJson.isBlank()) {
            return new LinkedHashMap<>();
        }
        JsonNode node = objectMapper.readTree(argsJson);
        Map<String, Object> map = new LinkedHashMap<>();
        node.fields().forEachRemaining(e -> map.put(e.getKey(), e.getValue()));
        return map;
    }

    private String extractRequired(Map<String, Object> args, String key, String errorMsg) {
        Object val = args.get(key);
        if (val == null || (val instanceof String s && s.isBlank())) {
            throw new IllegalArgumentException(errorMsg);
        }
        return val.toString();
    }

    private int extractRequiredInt(Map<String, Object> args, String key, String errorMsg) {
        Object val = args.get(key);
        if (val == null) throw new IllegalArgumentException(errorMsg);
        try {
            return Integer.parseInt(val.toString());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(errorMsg);
        }
    }
}
