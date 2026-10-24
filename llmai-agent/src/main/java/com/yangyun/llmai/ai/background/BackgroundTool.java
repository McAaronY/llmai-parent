package com.yangyun.llmai.ai.background;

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
 * Background 工具：后台任务提交和状态查询
 */
@Component
public class BackgroundTool implements ToolHandler {

    private static final Logger log = LoggerFactory.getLogger(BackgroundTool.class);

    private final BackgroundTaskService backgroundTaskService;
    private final ObjectMapper objectMapper;

    public BackgroundTool(BackgroundTaskService backgroundTaskService, ObjectMapper objectMapper) {
        this.backgroundTaskService = backgroundTaskService;
        this.objectMapper = objectMapper;
    }

    @Override
    public Object invoke(String argsJson) throws Exception {
        Map<String, Object> args = parseArgs(argsJson);
        String action = extractRequired(args, "action", "action 不能为空");

        return switch (action) {
            case "run" -> handleRun(args);
            case "check" -> handleCheck(args);
            case "list" -> handleList();
            default -> ToolOutcome.terminal("未知 action: '" + action + "'，支持: run/check/list");
        };
    }

    private ToolOutcome handleRun(Map<String, Object> args) {
        String command = extractRequired(args, "command", "command 不能为空");
        int timeout = extractInt(args, "timeout_seconds", 300);

        try {
            String taskId = backgroundTaskService.runAsync(command, timeout);
            return ToolOutcome.ok("后台任务已启动: taskId=" + taskId);
        } catch (IllegalStateException e) {
            return ToolOutcome.error(e.getMessage());
        }
    }

    private ToolOutcome handleCheck(Map<String, Object> args) {
        String taskId = extractRequired(args, "task_id", "task_id 不能为空");
        BackgroundTask task = backgroundTaskService.check(taskId);
        if (task == null) {
            return ToolOutcome.error("任务不存在: taskId=" + taskId);
        }
        return ToolOutcome.ok(renderTask(task));
    }

    private ToolOutcome handleList() {
        List<BackgroundTask> tasks = backgroundTaskService.listAll();
        if (tasks.isEmpty()) {
            return ToolOutcome.ok("暂无后台任务");
        }
        return ToolOutcome.ok(tasks.stream()
                .map(BackgroundTool::renderTask)
                .collect(Collectors.joining("\n")));
    }

    private static String renderTask(BackgroundTask task) {
        return """
                [taskId: %s] %s
                状态: %s
                命令: %s
                耗时: %d 秒
                结果预览: %s""".formatted(
                task.taskId(), task.command(), task.status(),
                trunc(task.command(), 60),
                (task.finishedAt() - task.startedAt()) / 1000,
                task.result() != null ? trunc(task.result(), 200) : "运行中..."
        );
    }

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

    private int extractInt(Map<String, Object> args, String key, int defaultVal) {
        Object val = args.get(key);
        if (val == null) return defaultVal;
        try {
            return Integer.parseInt(val.toString());
        } catch (NumberFormatException e) {
            return defaultVal;
        }
    }

    private static String trunc(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}
