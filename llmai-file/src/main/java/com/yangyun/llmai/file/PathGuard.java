package com.yangyun.llmai.file;

import com.yangyun.llmai.common.config.AppProperties;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 路径穿越防护（对应 Go file.go 的 safeFilePath）。
 * 所有文件接口共用：Clean 去前导 / → 与根拼接 → 结果必须位于根之下。
 */
@Component
public class PathGuard {

    private final AppProperties props;

    public PathGuard(AppProperties props) {
        this.props = props;
    }

    /** 校验并返回绝对路径；越界抛 IllegalArgumentException。 */
    public Path safeFilePath(String input) {
        String clean = input == null ? "" : input.replace('\\', '/');
        while (clean.startsWith("/")) {
            clean = clean.substring(1);
        }
        Path root = props.fileRootPath();
        Path resolved = root.resolve(clean).normalize();
        if (!resolved.equals(root) && !resolved.startsWith(root)) {
            throw new IllegalArgumentException("文件路径越界，禁止访问");
        }
        return resolved;
    }

    public boolean exists(Path p) {
        return Files.exists(p);
    }
}
