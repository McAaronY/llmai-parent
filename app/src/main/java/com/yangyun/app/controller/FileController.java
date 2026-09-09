package com.yangyun.app.controller;

import com.yangyun.llmai.file.PathGuard;
import com.yangyun.llmai.file.TextDetector;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 文件服务（对应 Go file.go + sendFile/walkdir）。
 *
 * <p>所有响应统一为 {@link Result} 结构，文件内容、目录列表等业务字段都放在
 * {@code data} 下，前端解析路径稳定。</p>
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@Tag(name = "文件服务", description = "文本查看保存、上传解压、目录遍历")
public class FileController {

    private final PathGuard pathGuard;
    private final TextDetector textDetector;

    public record SaveRequest(@NotBlank(message = "content 必填") String content,
                              @NotBlank(message = "filename 必填") String filename) {
    }

    // ==================== GET /api/file/view ====================

    @GetMapping("/api/file/view")
    @Operation(summary = "查看文本文件")
    public Result<Map<String, Object>> view(@RequestParam(value = "filename", required = false) String filename) {
        if (filename == null || filename.isBlank()) {
            return Resp.err(400, "filename is required");
        }
        Path path;
        try {
            path = pathGuard.safeFilePath(filename);
        } catch (IllegalArgumentException e) {
            return Resp.err(400, e.getMessage());
        }
        if (!Files.exists(path) || Files.isDirectory(path)) {
            return Resp.err(404, "文件不存在");
        }
        if (!textDetector.isTextFile(path)) {
            return Resp.err(400, "文件为二进制文件或不可读文本，无法查看");
        }
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            return Resp.ok(Map.of(
                    "filename", path.toAbsolutePath().toString(),
                    "content", content));
        } catch (IOException e) {
            log.error("读取文件失败: {}", filename, e);
            return Resp.err(500, "读取文件失败");
        }
    }

    // ==================== POST /api/file/save ====================

    @PostMapping("/api/file/save")
    @Operation(summary = "保存文本文件")
    public Result<Map<String, Object>> save(@Valid @RequestBody SaveRequest req) {
        Path path;
        try {
            path = pathGuard.safeFilePath(req.filename());
        } catch (IllegalArgumentException e) {
            return Resp.err(400, e.getMessage());
        }
        boolean exists = Files.exists(path);
        if (exists && !textDetector.isTextFile(path)) {
            return Resp.err(400, "文件为二进制文件，禁止覆盖保存");
        }
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent()); // 自动创建父目录
            }
            Files.writeString(path, req.content(), StandardCharsets.UTF_8);
            String msg = exists ? "文件更新保存成功" : "文件创建并保存成功";
            return Resp.ok(Map.of("filename", path.toAbsolutePath().toString(), "info", msg));
        } catch (IOException e) {
            log.error("保存文件失败: {}", req.filename(), e);
            return Resp.err(500, "保存文件失败");
        }
    }

    // ==================== POST /api/sendFile ====================

    @PostMapping("/api/sendFile")
    @Operation(summary = "上传文件（zip 自动解压）")
    public Result<Map<String, Object>> upload(@RequestParam("file") MultipartFile file,
                                              @RequestParam("targetDir") String targetDir) throws IOException {
        if (file == null || file.isEmpty()) {
            return Resp.err(400, "file is required");
        }
        if (targetDir == null || targetDir.isBlank()) {
            return Resp.err(400, "targetDir is required");
        }
        Path dir;
        try {
            dir = pathGuard.safeFilePath(targetDir);
        } catch (IllegalArgumentException e) {
            return Resp.err(400, e.getMessage());
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            return Resp.err(500, "创建目录失败");
        }
        // basename 清洗防穿越（迁移规格 15.8）
        String baseName = java.nio.file.Paths.get(
                        file.getOriginalFilename() == null ? "upload.bin" : file.getOriginalFilename())
                .getFileName().toString();
        Path dest = dir.resolve(baseName);
        file.transferTo(dest.toAbsolutePath());

        // zip 自动解压：unzip -o <dest> -d <dir>
        String lower = baseName.toLowerCase();
        if (lower.endsWith(".zip")) {
            try {
                Process p = new ProcessBuilder("unzip", "-o",
                        dest.toAbsolutePath().toString(), "-d", dir.toAbsolutePath().toString())
                        .redirectErrorStream(true)
                        .start();
                String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                int code = p.waitFor();
                if (code != 0) {
                    return Resp.err(400, "file unzip failed: " + output);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Resp.err(400, "file unzip failed");
            } catch (IOException e) {
                return Resp.err(400, "file unzip failed: " + e.getMessage());
            }
        }
        return Resp.ok(Map.of("filename", dest.toAbsolutePath().toString()));
    }

    // ==================== GET /api/system-walkdir ====================

    @GetMapping("/api/system-walkdir")
    @Operation(summary = "递归遍历目录收集文件路径")
    public Result<Map<String, Object>> walkdir(@RequestParam(value = "dir", defaultValue = ".") String dir) {
        Path root;
        try {
            root = pathGuard.safeFilePath(dir);
        } catch (IllegalArgumentException e) {
            return Resp.err(400, e.getMessage());
        }
        if (!Files.exists(root)) {
            return Resp.err(400, "目录不存在");
        }
        List<String> files = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path f, BasicFileAttributes attrs) {
                    files.add(f.toAbsolutePath().toString()); // 只收集文件
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.TERMINATE; // 权限错误终止
                }
            });
        } catch (IOException e) {
            return Resp.err(500, "遍历目录失败");
        }
        return Resp.ok(Map.of("files", files, "count", files.size()));
    }
}
