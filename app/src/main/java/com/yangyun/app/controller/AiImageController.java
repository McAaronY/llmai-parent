package com.yangyun.app.controller;

import com.yangyun.llmai.ai.config.ImageToolProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 大模型生成图片的访问入口。
 *
 * <p>图片由 {@code generateImage} / {@code generateImageFromImage} 落在 {@code llm.image.save-dir}，
 * 工具回喂给模型的文案里带的是这里的访问地址（相对路径，前端直接 {@code <img src>} 或原样渲染 Markdown）。</p>
 *
 * <p><b>返回二进制，不套 {@code Result} 三段式</b>：按项目规范 6.6，
 * 文件下载 / 二进制流不走统一响应包装，由 {@code produces} 决定。</p>
 *
 * <p>路径挂在 {@code /api/**} 下，{@code SecurityConfig} 已要求携带 JWT——
 * 生成的图属于用户内容，不能免鉴权公开。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/ai/images")
@Tag(name = "AI 图片", description = "大模型生成的图片访问（二进制流，需登录）")
@SecurityRequirement(name = "bearerAuth")
public class AiImageController {

    /**
     * 文件名的硬白名单：只允许 {@code img_<时间戳>_<随机>.png|jpg|jpeg|webp} 这一种由工具生成的名字。
     *
     * <p>这么紧是因为路径段来自 URL：只要允许一个「.」或「/」，就给了路径穿越的机会
     * （{@code ../../etc/passwd}）。文件名格式是固定的，没必要放开。</p>
     */
    private static final Pattern SAFE_FILE_NAME =
            Pattern.compile("^img_[0-9]{8}_[0-9]{9}_[0-9a-f]{1,4}\\.(png|jpg|jpeg|webp)$");

    private final ImageToolProperties props;

    public AiImageController(ImageToolProperties props) {
        this.props = props;
    }

    @GetMapping("/{fileName}")
    @Operation(summary = "读取生成的图片",
               description = "返回图片二进制内容（image/png 等，不套 code/message/data 三段式）。"
                           + "文件名由出图工具生成，只接受 img_时间戳_随机.png|jpg|jpeg|webp 这一种格式；"
                           + "越界或格式不对按 404 处理。")
    public ResponseEntity<Resource> image(
            @Parameter(description = "图片文件名（来自 /ai/chat 响应里的 Markdown 链接）")
            @PathVariable String fileName) {
        if (fileName == null || !SAFE_FILE_NAME.matcher(fileName).matches()) {
            log.warn("🚫 拒绝非法图片文件名: {}", sanitize(fileName));
            return ResponseEntity.notFound().build();
        }
        Path dir = Paths.get(props.getSaveDir()).toAbsolutePath().normalize();
        Path file = dir.resolve(fileName).normalize();
        // resolve 之后再过一次根目录：白名单已经够严，这里是第二道闸（防符号链接/规则被放宽后失控）
        if (!file.startsWith(dir) || !Files.isRegularFile(file)) {
            log.warn("🚫 图片不存在或不在出图目录内: {}", file.getFileName());
            return ResponseEntity.notFound().build();
        }
        long bytes;
        try {
            bytes = Files.size(file);
        } catch (Exception e) {
            log.error("读取图片大小失败: {}", file, e);
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(mediaTypeOf(fileName))
                .contentLength(bytes)
                // 文件名带时间戳且内容不可变，可以放心让浏览器缓存一天
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate())
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + fileName + "\"")
                .body(new FileSystemResource(file));
    }

    private static MediaType mediaTypeOf(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return MediaType.IMAGE_JPEG;
        }
        if (lower.endsWith(".webp")) {
            return MediaType.parseMediaType("image/webp");
        }
        return MediaType.IMAGE_PNG;
    }

    /** 报错日志里不把可疑输入原样刷出来（可能被用来伪造日志行） */
    private static String sanitize(String raw) {
        if (raw == null) {
            return "null";
        }
        String oneLine = raw.replaceAll("[\\r\\n\\t]", "_");
        return oneLine.length() <= 80 ? oneLine : oneLine.substring(0, 80) + "…";
    }
}
