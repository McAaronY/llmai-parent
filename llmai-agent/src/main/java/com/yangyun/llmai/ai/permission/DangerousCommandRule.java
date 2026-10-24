package com.yangyun.llmai.ai.permission;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 危险 Bash 命令拦截规则
 * <p>
 * 拦截包含危险模式的 bash 命令，如 rm -rf /、sudo、shutdown 等。
 * 该规则优先级最高，优先于其它规则执行。
 */
@Component
public class DangerousCommandRule implements PermissionRule {

    private static final Logger log = LoggerFactory.getLogger(DangerousCommandRule.class);

    private static final List<String> DANGEROUS_PATTERNS = List.of(
            "rm -rf /",
            "rm -rf /*",
            "sudo ",
            "shutdown",
            "reboot",
            "> /dev/",
            "dd if=",
            "mkfs",
            "fdisk",
            "parted",
            ":(){ :|:& };:",  // Fork bomb
            "chmod -R 777 /",
            "chown -R root:root /"
    );

    @Override
    public PermissionDecision evaluate(String agentName, String toolName, Map<String, Object> args) {
        if (!"bash".equals(toolName)) {
            return PermissionDecision.ALLOW;
        }
        String command = String.valueOf(args.getOrDefault("command", "")).trim();
        for (String pattern : DANGEROUS_PATTERNS) {
            if (command.contains(pattern)) {
                log.warn("🚫 危险命令拦截: agent={}, command={}, matched={}", agentName, command, pattern);
                return PermissionDecision.DENY;
            }
        }
        return PermissionDecision.ALLOW;
    }

    @Override
    public int getPriority() {
        return 1000; // 最高优先级
    }

    @Override
    public String getName() {
        return "dangerous-command";
    }
}