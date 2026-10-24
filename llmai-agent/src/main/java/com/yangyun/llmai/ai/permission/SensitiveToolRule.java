package com.yangyun.llmai.ai.permission;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 敏感工具需用户确认规则
 * <p>
 * 配置的敏感工具调用时返回 {@link PermissionDecision#ASK_USER}，需前端弹窗确认后再执行。
 * 支持运行时动态增删敏感工具名单。
 */
@Component
public class SensitiveToolRule implements PermissionRule {

    private static final Logger log = LoggerFactory.getLogger(SensitiveToolRule.class);

    /** 敏感工具名集合，线程安全 */
    private final Set<String> sensitiveTools = ConcurrentHashMap.newKeySet();

    public SensitiveToolRule() {
        // 默认敏感工具（可通过配置或运行时 API 调整）
        sensitiveTools.addAll(List.of(
                "deleteUser",
                "transferMoney",
                "sendEmail",
                "deleteFile",
                "dropDatabase",
                "shutdownSystem"
        ));
    }

    @Override
    public PermissionDecision evaluate(String agentName, String toolName, Map<String, Object> args) {
        if (sensitiveTools.contains(toolName)) {
            log.info("🔐 敏感工具需确认: agent={}, tool={}", agentName, toolName);
            return PermissionDecision.ASK_USER;
        }
        return PermissionDecision.ALLOW;
    }

    @Override
    public int getPriority() {
        return 100; // 次高优先级
    }

    @Override
    public String getName() {
        return "sensitive-tool";
    }

    // ===== 运行时管理 API =====

    /** 添加敏感工具 */
    public void addSensitiveTool(String toolName) {
        if (toolName != null && !toolName.isBlank()) {
            sensitiveTools.add(toolName.trim());
            log.info("➕ 添加敏感工具: {}", toolName);
        }
    }

    /** 移除敏感工具 */
    public void removeSensitiveTool(String toolName) {
        if (toolName != null && !toolName.isBlank()) {
            sensitiveTools.remove(toolName.trim());
            log.info("➖ 移除敏感工具: {}", toolName);
        }
    }

    /** 获取当前敏感工具列表 */
    public Set<String> getSensitiveTools() {
        return Set.copyOf(sensitiveTools);
    }

    /** 批量设置敏感工具 */
    public void setSensitiveTools(Set<String> tools) {
        sensitiveTools.clear();
        if (tools != null) {
            sensitiveTools.addAll(tools);
        }
        log.info("🔄 重置敏感工具列表: {}", sensitiveTools);
    }
}