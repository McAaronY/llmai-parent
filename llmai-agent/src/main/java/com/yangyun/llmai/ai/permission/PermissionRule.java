package com.yangyun.llmai.ai.permission;

import java.util.Map;

/**
 * 权限规则接口
 * <p>
 * 实现类需为无状态、线程安全。
 * 规则按优先级排序：优先级越高（数值越大）越先匹配。
 * 任一规则返回非 {@link PermissionDecision#ALLOW} 时立即短路返回。
 */
public interface PermissionRule {

    /**
     * 评估权限
     *
     * @param agentName 调用 Agent 名称
     * @param toolName  工具名称
     * @param args      工具参数
     * @return 权限决策
     */
    PermissionDecision evaluate(String agentName, String toolName, Map<String, Object> args);

    /**
     * 规则优先级，数值越大越优先
     *
     * @return 优先级，默认 0
     */
    default int getPriority() {
        return 0;
    }

    /**
     * 规则名称，用于日志和调试
     *
     * @return 规则名称
     */
    String getName();
}