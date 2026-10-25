package com.yangyun.llmai.ai.team;

/**
 * 队友状态枚举
 * <p>
 * 对应 learn-claude-code s13: Agent Teams
 * WORK: 正在执行任务
 * IDLE: 空闲等待任务/消息
 * SHUTDOWN: 已关闭，清理资源
 */
public enum TeammateStatus {
    WORK,
    IDLE,
    SHUTDOWN
}