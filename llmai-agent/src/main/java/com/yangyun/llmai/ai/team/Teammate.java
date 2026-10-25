package com.yangyun.llmai.ai.team;

/**
 * 队友记录
 * <p>
 * 对应 learn-claude-code s13: Agent Teams
 * 每个队友有独立的工作目录，避免并发冲突
 */
public record Teammate(
        String name,
        String role,
        TeammateStatus status,
        String worktreePath,
        long createdAt,
        long lastActiveAt
) {
    public static Teammate create(String name, String role, String worktreePath) {
        long now = System.currentTimeMillis();
        return new Teammate(name, role, TeammateStatus.IDLE, worktreePath, now, now);
    }

    public Teammate withStatus(TeammateStatus newStatus) {
        return new Teammate(name, role, newStatus, worktreePath, createdAt, System.currentTimeMillis());
    }

    public Teammate touch() {
        return new Teammate(name, role, status, worktreePath, createdAt, System.currentTimeMillis());
    }
}