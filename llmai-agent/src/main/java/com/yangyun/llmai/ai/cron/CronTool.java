package com.yangyun.llmai.ai.cron;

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
 * Cron 工具：定时任务管理
 */
@Component
public class CronTool implements ToolHandler {

    private static final Logger log = LoggerFactory.getLogger(CronTool.class);

    private final CronScheduler cronScheduler;
    private final ObjectMapper objectMapper;

    public CronTool(CronScheduler cronScheduler, ObjectMapper objectMapper) {
        this.cronScheduler = cronScheduler;
        this.objectMapper = objectMapper;
    }

    @Override
    public Object invoke(String argsJson) throws Exception {
        Map<String, Object> args = parseArgs(argsJson);
        String action = extractRequired(args, "action", "action 不能为空");

        return switch (action) {
            case "schedule" -> handleSchedule(args);
            case "list" -> handleList();
            case "cancel" -> handleCancel(args);
            case "trigger" -> handleTrigger(args);
            default -> ToolOutcome.terminal("未知 action: '" + action + "'，支持: schedule/list/cancel/trigger");
        };
    }

    private ToolOutcome handleSchedule(Map<String, Object> args) {
        String cronExpression = extractRequired(args, "cron_expression", "cron_expression 不能为空");
        String agentName = extractRequired(args, "agent_name", "agent_name 不能为空");
        String prompt = extractRequired(args, "prompt", "prompt 不能为空");

        try {
            String jobId = cronScheduler.schedule(cronExpression, agentName, prompt, "system");
            return ToolOutcome.ok("定时任务已注册: jobId=" + jobId);
        } catch (Exception e) {
            return ToolOutcome.error("注册失败: " + e.getMessage());
        }
    }

    private ToolOutcome handleList() {
        List<CronJob> jobs = cronScheduler.listAll();
        if (jobs.isEmpty()) {
            return ToolOutcome.ok("暂无定时任务");
        }
        return ToolOutcome.ok(jobs.stream()
                .map(CronTool::renderJob)
                .collect(Collectors.joining("\n")));
    }

    private ToolOutcome handleCancel(Map<String, Object> args) {
        String jobId = extractRequired(args, "job_id", "job_id 不能为空");
        boolean cancelled = cronScheduler.cancel(jobId);
        if (!cancelled) {
            return ToolOutcome.error("任务不存在: jobId=" + jobId);
        }
        return ToolOutcome.ok("任务 " + jobId + " 已取消");
    }

    private ToolOutcome handleTrigger(Map<String, Object> args) {
        String jobId = extractRequired(args, "job_id", "job_id 不能为空");
        cronScheduler.triggerImmediately(jobId);
        return ToolOutcome.ok("任务 " + jobId + " 已手动触发");
    }

    private static String renderJob(CronJob job) {
        return """
                [id: %s] %s
                Cron: %s
                规格: %s
                状态: %s | 下次执行: %s
                已执行: %d 次""".formatted(
                job.id(), job.enabled() ? "✅" : "⏸️",
                job.cronExpression(), job.taskSpec(),
                job.enabled() ? "启用" : "禁用",
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date(job.nextRunTime())),
                job.runCount()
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
}
