package com.yangyun.llmai.ai.background;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 后台任务服务：异步执行长时间运行的命令
 * <p>
 * 使用虚拟线程池（Java 21+）执行任务，支持结果查询和通知消费。
 */
@Component
public class BackgroundTaskService {

    private static final Logger log = LoggerFactory.getLogger(BackgroundTaskService.class);
    private static final int MAX_TASKS = 50;
    private static final long TIMEOUT_SECONDS = 300; // 5 分钟超时

    private final Map<String, BackgroundTask> tasks = new ConcurrentHashMap<>();
    private final Queue<String> completedTaskIds = new ConcurrentLinkedQueue<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * 异步执行命令
     *
     * @param command          要执行的命令
     * @param timeoutSeconds   超时秒数（0 表示不超时）
     * @return 任务 ID
     */
    public String runAsync(String command, int timeoutSeconds) {
        if (tasks.size() >= MAX_TASKS) {
            throw new IllegalStateException("后台任务数量已达上限 (" + MAX_TASKS + ")");
        }

        String taskId = UUID.randomUUID().toString().substring(0, 8);
        BackgroundTask task = new BackgroundTask(taskId, command, BackgroundTaskStatus.RUNNING, null,
                System.currentTimeMillis(), 0);
        tasks.put(taskId, task);
        completedTaskIds.offer(taskId);

        log.info("🚀 启动后台任务: taskId={}, command={}", taskId, truncate(command, 50));

        int timeout = timeoutSeconds > 0 ? timeoutSeconds : (int) TIMEOUT_SECONDS;
        executor.submit(() -> executeTask(taskId, command, timeout));

        return taskId;
    }

    /**
     * 查询任务状态
     *
     * @param taskId 任务 ID
     * @return 任务记录，不存在返回 null
     */
    public BackgroundTask check(String taskId) {
        return tasks.get(taskId);
    }

    /**
     * 消费已完成任务的通知
     *
     * @return 已完成的任务 ID 列表
     */
    public List<String> drainNotifications() {
        List<String> notifications = List.copyOf(completedTaskIds);
        completedTaskIds.clear();
        return notifications;
    }

    /**
     * 列出所有任务
     */
    public List<BackgroundTask> listAll() {
        return List.copyOf(tasks.values());
    }

    // ===== 内部方法 =====

    private void executeTask(String taskId, String command, long timeoutSeconds) {
        try {
            log.debug("▶️ 执行后台任务: taskId={}", taskId);
            ProcessBuilder pb = new ProcessBuilder("bash", "-c", command);
            pb.redirectErrorStream(true);
            Process process = pb.start();

            String result;
            if (timeoutSeconds > 0) {
                boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
                if (!finished) {
                    process.destroyForcibly();
                    result = "⏱️ 任务超时（" + timeoutSeconds + "秒）";
                    tasks.computeIfPresent(taskId, (k, v) -> v.withStatus(BackgroundTaskStatus.ERROR).withResult(result));
                    return;
                }
            } else {
                process.waitFor();
            }

            byte[] resultBytes = process.getInputStream().readAllBytes();
            String finalOutput = new String(resultBytes);
            if (finalOutput == null || finalOutput.isBlank()) {
                finalOutput = "(无输出)";
            }

            final String outputResult = finalOutput;
            tasks.computeIfPresent(taskId, (k, v) -> v.withResult(outputResult).withStatus(BackgroundTaskStatus.COMPLETED));
            log.info("✅ 后台任务完成: taskId={}, 耗时={}ms", taskId, System.currentTimeMillis() - tasks.get(taskId).startedAt());

        } catch (Exception e) {
            String error = "❌ 执行失败: " + e.getMessage();
            tasks.computeIfPresent(taskId, (k, v) -> v.withStatus(BackgroundTaskStatus.ERROR).withResult(error));
            log.error("❌ 后台任务异常: taskId={}, error={}", taskId, e.getMessage(), e);
        }
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}
