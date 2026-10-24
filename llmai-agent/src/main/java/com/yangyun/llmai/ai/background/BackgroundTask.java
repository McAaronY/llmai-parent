package com.yangyun.llmai.ai.background;

/**
 * 后台任务记录
 *
 * @param taskId     任务 ID
 * @param command    执行的命令
 * @param status     当前状态
 * @param result     执行结果
 * @param startedAt  开始时间戳
 * @param finishedAt 结束时间戳
 */
public record BackgroundTask(
        String taskId,
        String command,
        BackgroundTaskStatus status,
        String result,
        long startedAt,
        long finishedAt
) {
    public BackgroundTask withResult(String result) {
        return new BackgroundTask(taskId, command, status, result, startedAt, System.currentTimeMillis());
    }

    public BackgroundTask withStatus(BackgroundTaskStatus status) {
        return new BackgroundTask(taskId, command, status, result, startedAt, finishedAt);
    }
}
