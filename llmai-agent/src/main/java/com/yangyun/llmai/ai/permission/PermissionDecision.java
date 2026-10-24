package com.yangyun.llmai.ai.permission;

/**
 * 权限决策结果
 */
public enum PermissionDecision {
    /** 允许直接执行 */
    ALLOW,
    /** 明确拒绝，不执行，返回错误信息给模型 */
    DENY,
    /** 需要用户确认，暂停执行等待前端回调 */
    ASK_USER
}