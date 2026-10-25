package com.yangyun.llmai.ai.team;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Agent Teams 配置属性
 */
@Component
@ConfigurationProperties(prefix = "llm.team")
public class TeamProperties {

    /**
     * 是否启用团队功能
     */
    private boolean enabled = true;

    /**
     * 团队根目录
     */
    private String teamDir = ".team";

    /**
     * 收件箱目录
     */
    private String inboxDir = ".team/inbox";

    /**
     * Worktree 基础目录
     */
    private String worktreeBase = ".worktrees";

    /**
     * 空闲超时（秒），超过此时间未收到任务自动 SHUTDOWN
     */
    private int idleTimeout = 60;

    /**
     * 轮询间隔（秒）
     */
    private int pollInterval = 5;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getTeamDir() {
        return teamDir;
    }

    public void setTeamDir(String teamDir) {
        this.teamDir = teamDir;
    }

    public String getInboxDir() {
        return inboxDir;
    }

    public void setInboxDir(String inboxDir) {
        this.inboxDir = inboxDir;
    }

    public String getWorktreeBase() {
        return worktreeBase;
    }

    public void setWorktreeBase(String worktreeBase) {
        this.worktreeBase = worktreeBase;
    }

    public int getIdleTimeout() {
        return idleTimeout;
    }

    public void setIdleTimeout(int idleTimeout) {
        this.idleTimeout = idleTimeout;
    }

    public int getPollInterval() {
        return pollInterval;
    }

    public void setPollInterval(int pollInterval) {
        this.pollInterval = pollInterval;
    }
}