package com.yangyun.llmai.ai.cron;

/**
 * Cron 定时任务记录
 *
 * @param id              任务 ID
 * @param cronExpression  Cron 表达式（标准 Quartz 格式）
 * @param taskSpec        任务规格：Agent 名 + 提示词
 * @param enabled         是否启用
 * @param nextRunTime     下次执行时间戳
 * @param lastRunTime     上次执行时间戳
 * @param runCount        已执行次数
 * @param createdBy       创建者
 */
public record CronJob(
        String id,
        String cronExpression,
        String taskSpec,
        boolean enabled,
        long nextRunTime,
        long lastRunTime,
        int runCount,
        String createdBy
) {
    public CronJob withNextRunTime(long nextRunTime) {
        return new CronJob(id, cronExpression, taskSpec, enabled, nextRunTime, lastRunTime, runCount, createdBy);
    }

    public CronJob afterRun() {
        return new CronJob(id, cronExpression, taskSpec, enabled, nextRunTime, System.currentTimeMillis(), runCount + 1, createdBy);
    }
}
