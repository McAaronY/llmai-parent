package com.yangyun.llmai.ai.skill;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 技能文件读取器：统一处理"文件系统技能"和"classpath 技能"的文件读取。
 *
 * <p>安全约束（大模型可以传任意 path，必须严格校验）：</p>
 * <ol>
 *   <li>只允许技能目录内的相对路径，绝对路径与 {@code ..} 直接拒绝</li>
 *   <li>文件系统来源再走一次 {@code toRealPath()} 校验，防符号链接跳出目录</li>
 *   <li>后缀必须在 {@code llm.skills.resource-extensions} 白名单内（只放开文本文件）</li>
 *   <li>单次最多读取 {@code max-read-bytes} 字节，超出部分截断</li>
 * </ol>
 */
@Component
@Slf4j
public class SkillFileReader {

    /** 单次读取的原始字节上限，防止把大文件灌进提示词 */
    private static final int MAX_READ_BYTES = 512 * 1024;

    private final SkillProperties props;

    public SkillFileReader(SkillProperties props) {
        this.props = props;
    }

    /**
     * 读取技能目录内的文件。
     *
     * @param skill         目标技能
     * @param relativePath  技能目录内的相对路径，如 {@code references/form.md}；
     *                      传空表示读 SKILL.md 正文
     * @return 文本内容（已按 max-resource-chars 截断）
     * @throws SkillReadException 路径非法 / 文件不存在 / 后缀不允许
     */
    public String read(Skill skill, String relativePath) {
        String relative = normalize(relativePath);
        if (relative.isEmpty()) {
            return SkillFiles.truncate(skill.instructions(), props.getMaxResourceChars());
        }
        checkExtension(relative);
        String content = skill.filesystem() ? readFromDirectory(skill, relative) : readFromClasspath(skill, relative);
        return SkillFiles.truncate(content, props.getMaxResourceChars());
    }

    /** 判断后缀是否在白名单内（供上层在列目录时标注可读性） */
    public boolean allowedExtension(String relativePath) {
        String lower = relativePath.toLowerCase(Locale.ROOT);
        return props.getResourceExtensions().stream().anyMatch(lower::endsWith);
    }

    // ==================== 内部 ====================

    /** 去掉首尾斜杠、拒绝绝对路径与上跳 */
    private String normalize(String raw) {
        String value = raw == null ? "" : raw.trim().replace('\\', '/').replaceAll("^/+", "");
        if (value.contains("../") || value.equals("..") || value.contains("/../")) {
            throw new SkillReadException("非法路径（不允许 .. 上跳）: " + raw);
        }
        return value.replaceAll("/+$", "");
    }

    private void checkExtension(String relative) {
        if (props.getResourceExtensions().isEmpty()) {
            return;
        }
        boolean allowed = props.getResourceExtensions().stream()
                .anyMatch(suffix -> relative.toLowerCase(Locale.ROOT).endsWith(suffix.toLowerCase(Locale.ROOT)));
        if (!allowed) {
            throw new SkillReadException("该后缀的文件不能读取: " + relative
                    + "，可读后缀: " + props.getResourceExtensions());
        }
    }

    private String readFromDirectory(Skill skill, String relative) {
        Path base = skill.basePath();
        Path target = base.resolve(relative).normalize();
        if (!target.startsWith(base)) {
            throw new SkillReadException("非法路径（超出技能目录范围）: " + relative);
        }
        if (!Files.isRegularFile(target)) {
            throw new SkillReadException("技能文件不存在: " + relative + "（技能目录: " + base + "）");
        }
        try {
            // 符号链接场景要落到真实路径再比一次，避免 base/link/../etc/passwd 绕过
            if (!target.toRealPath().startsWith(base.toRealPath())) {
                throw new SkillReadException("非法路径（符号链接指向技能目录之外）: " + relative);
            }
            return readBytes(Files.readAllBytes(target));
        } catch (IOException e) {
            throw new SkillReadException("读取技能文件失败: " + relative + " -> " + e.getMessage());
        }
    }

    private String readFromClasspath(Skill skill, String relative) {
        String resource = skill.classpathDir() + "/" + relative;
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        try (InputStream in = loader == null
                ? SkillFileReader.class.getClassLoader().getResourceAsStream(resource)
                : loader.getResourceAsStream(resource)) {
            if (in == null) {
                throw new SkillReadException("classpath 中找不到技能文件: " + resource);
            }
            return readBytes(in.readAllBytes());
        } catch (IOException e) {
            throw new SkillReadException("读取 classpath 技能文件失败: " + resource + " -> " + e.getMessage());
        }
    }

    private static String readBytes(byte[] bytes) {
        int limit = Math.min(bytes.length, MAX_READ_BYTES);
        return new String(bytes, 0, limit, StandardCharsets.UTF_8);
    }
}
