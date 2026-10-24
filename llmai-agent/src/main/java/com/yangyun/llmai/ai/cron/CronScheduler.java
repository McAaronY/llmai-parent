package com.yangyun.llmai.ai.cron;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.*;

/**
 * Cron 定时调度器
 * <p>
 * 使用单线程调度器检查并触发 Cron 任务。
 * 任务规格格式："agentName|prompt"
 */
@Component
public class CronScheduler {

    private static final Logger log = LoggerFactory.getLogger(CronScheduler.class);
    private static final long CHECK_INTERVAL_MS = 10_000; // 10 秒检查一次
    private static final int MAX_JOBS = 20;

    private final Map<String, CronJob> jobs = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "cron-scheduler");
        t.setDaemon(true);
        return t;
    });

    public CronScheduler() {
        scheduler.scheduleAtFixedRate(this::checkAndTrigger, 0, CHECK_INTERVAL_MS, TimeUnit.MILLISECONDS);
        log.info("⏰ CronScheduler 启动: 检查间隔={}ms", CHECK_INTERVAL_MS);
    }

    /**
     * 注册定时任务
     *
     * @param cronExpression Cron 表达式（格式：秒 分 时 日 月 周）
     * @param agentName      Agent 名称
     * @param prompt         任务提示词
     * @param createdBy      创建者
     * @return 任务 ID
     */
    public String schedule(String cronExpression, String agentName, String prompt, String createdBy) {
        if (jobs.size() >= MAX_JOBS) {
            throw new IllegalStateException("定时任务数量已达上限 (" + MAX_JOBS + ")");
        }

        // 解析 Cron 表达式计算下次执行时间
        long nextRunTime = calculateNextRunTime(cronExpression);
        if (nextRunTime <= 0) {
            throw new IllegalArgumentException("无效的 Cron 表达式: " + cronExpression);
        }

        String jobId = UUID.randomUUID().toString().substring(0, 8);
        CronJob job = new CronJob(jobId, cronExpression, agentName + "|" + prompt, true,
                nextRunTime, 0, 0, createdBy);
        jobs.put(jobId, job);

        log.info("⏰ 注册定时任务: jobId={}, cron={}, nextRun={}", jobId, cronExpression, nextRunTime);
        return jobId;
    }

    /**
     * 取消定时任务
     */
    public boolean cancel(String jobId) {
        CronJob job = jobs.remove(jobId);
        if (job != null) {
            log.info("🗑️ 取消定时任务: jobId={}", jobId);
            return true;
        }
        return false;
    }

    /**
     * 启用/禁用任务
     */
    public CronJob toggle(String jobId, boolean enabled) {
        CronJob job = jobs.get(jobId);
        if (job == null) return null;
        CronJob updated = new CronJob(job.id(), job.cronExpression(), job.taskSpec(),
                enabled, job.nextRunTime(), job.lastRunTime(), job.runCount(), job.createdBy());
        jobs.put(jobId, updated);
        log.info("🔧 切换任务状态: jobId={}, enabled={}", jobId, enabled);
        return updated;
    }

    /**
     * 列出所有任务
     */
    public List<CronJob> listAll() {
        return List.copyOf(jobs.values()).stream()
                .sorted(Comparator.comparingLong(CronJob::nextRunTime))
                .toList();
    }

    /**
     * 立即触发任务
     */
    public void triggerImmediately(String jobId) {
        CronJob job = jobs.get(jobId);
        if (job == null || !job.enabled()) {
            return;
        }
        executeJob(job);
    }

    // ===== 内部方法 =====

    private void checkAndTrigger() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, CronJob> entry : jobs.entrySet()) {
            CronJob job = entry.getValue();
            if (job.enabled() && job.nextRunTime() <= now) {
                executeJob(job);
                // 更新下次执行时间
                long nextRun = calculateNextRunTime(job.cronExpression());
                if (nextRun > 0) {
                    jobs.put(entry.getKey(), job.withNextRunTime(nextRun).afterRun());
                }
            }
        }
    }

    private void executeJob(CronJob job) {
        log.info("▶️ 触发定时任务: jobId={}, spec={}", job.id(), job.taskSpec());
        try {
            String[] parts = job.taskSpec().split("\\|", 2);
            if (parts.length != 2) {
                log.error("❌ 任务规格格式错误: {}", job.taskSpec());
                return;
            }
            String agentName = parts[0];
            String prompt = parts[1];
            // TODO: 调用 AiConversationService.ask(agentName, prompt)
            log.info("✅ 定时任务已触发（需接入 AiConversationService）: agent={}, prompt={}", agentName, truncate(prompt, 50));
        } catch (Exception e) {
            log.error("❌ 定时任务执行失败: jobId={}, error={}", job.id(), e.getMessage(), e);
        }
    }

    /**
     * 简化的 Cron 解析：只支持标准表达式
     */
    private long calculateNextRunTime(String cronExpression) {
        try {
            String[] parts = cronExpression.trim().split("\\s+");
            if (parts.length != 6) return -1;

            // 简单解析：秒 分 时 日 月 周
            int second = parseCronField(parts[0], 0, 59);
            int minute = parseCronField(parts[1], 0, 59);
            int hour = parseCronField(parts[2], 0, 23);
            int dayOfMonth = parseCronField(parts[3], 1, 31);
            int month = parseCronField(parts[4], 1, 12);
            int dayOfWeek = parseCronField(parts[5], 0, 7);

            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.SECOND, second);
            cal.set(Calendar.MINUTE, minute);
            cal.set(Calendar.HOUR_OF_DAY, hour);
            cal.set(Calendar.DAY_OF_MONTH, dayOfMonth);
            cal.set(Calendar.MONTH, month - 1);
            cal.set(Calendar.DAY_OF_WEEK, dayOfWeek == 7 ? Calendar.SUNDAY : dayOfWeek);

            long nextRun = cal.getTimeInMillis();
            if (nextRun <= System.currentTimeMillis()) {
                cal.add(Calendar.DAY_OF_MONTH, 1);
                nextRun = cal.getTimeInMillis();
            }
            return nextRun;
        } catch (Exception e) {
            log.warn("⚠️ Cron 表达式解析失败: {}, error={}", cronExpression, e.getMessage());
            return -1;
        }
    }

    private int parseCronField(String field, int min, int max) {
        if ("*".equals(field)) return min;
        try {
            int val = Integer.parseInt(field);
            return Math.max(min, Math.min(max, val));
        } catch (NumberFormatException e) {
            return min;
        }
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}
