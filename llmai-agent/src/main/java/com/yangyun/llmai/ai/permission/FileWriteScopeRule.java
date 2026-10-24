package com.yangyun.llmai.ai.permission;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

/**
 * 文件写入路径越界拦截规则
 * <p>
 * 防止 write_file、edit_file 等工具写入工作目录之外的路径（路径遍历攻击）。
 */
@Component
public class FileWriteScopeRule implements PermissionRule {

    private static final Logger log = LoggerFactory.getLogger(FileWriteScopeRule.class);

    private final Path workspaceRoot;

    public FileWriteScopeRule(@Value("${user.dir:.}") String workspaceDir) {
        try {
            this.workspaceRoot = Paths.get(workspaceDir).toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("无法解析工作目录: " + workspaceDir, e);
        }
    }

    @Override
    public PermissionDecision evaluate(String agentName, String toolName, Map<String, Object> args) {
        if (!"write_file".equals(toolName) && !"edit_file".equals(toolName)) {
            return PermissionDecision.ALLOW;
        }

        String pathStr = String.valueOf(args.getOrDefault("path", "")).trim();
        if (pathStr.isEmpty()) {
            return PermissionDecision.ALLOW; // 让工具自身校验报错
        }

        try {
            Path targetPath = Paths.get(pathStr);
            // 相对路径按工作目录解析
            if (!targetPath.isAbsolute()) {
                targetPath = workspaceRoot.resolve(targetPath);
            }
            Path realPath = targetPath.toRealPath();

            if (!realPath.startsWith(workspaceRoot)) {
                log.warn("🚫 文件写入越界拦截: agent={}, tool={}, path={}, workspace={}",
                        agentName, toolName, pathStr, workspaceRoot);
                return PermissionDecision.DENY;
            }
        } catch (IOException e) {
            // 路径解析失败，交给工具自身处理
            log.debug("路径解析失败，跳过越界检查: {}", e.getMessage());
        }

        return PermissionDecision.ALLOW;
    }

    @Override
    public int getPriority() {
        return 500; // 高于敏感工具，低于危险命令
    }

    @Override
    public String getName() {
        return "file-write-scope";
    }
}