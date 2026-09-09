package com.yangyun.llmai.ai.skill;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * 技能加载共用的小工具：路径过滤 + UTF-8 读取。
 */
final class SkillFiles {

    /** 扫描时需要跳过的目录名（构建产物 / 依赖目录 / 版本控制） */
    private static final List<String> IGNORED_SEGMENTS = List.of(
            ".git", ".idea", ".svn", ".claude", "node_modules", "target", "build", "dist", "__pycache__");

    private SkillFiles() {
    }

    /** 路径里出现隐藏文件（以 . 开头）或构建目录时不参与技能扫描 */
    static boolean ignored(Path path) {
        for (Path segment : path) {
            String name = segment.toString();
            if (name.startsWith(".") || IGNORED_SEGMENTS.contains(name.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** 同上，但入参是相对路径字符串（classpath 来源用） */
    static boolean ignored(String relativePath) {
        return ignored(Path.of(relativePath));
    }

    static String readUtf8(Path path) throws java.io.IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    static boolean isSkillFile(Path path) {
        return Files.isRegularFile(path)
                && SkillMarkdownParser.SKILL_FILE_NAME.equalsIgnoreCase(path.getFileName().toString());
    }

    /** 超长文本截断，保证回传给大模型的内容可控 */
    static String truncate(String text, int maxChars) {
        if (text == null || maxChars <= 0 || text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "\n\n...(内容已截断，原文 " + text.length() + " 字符)";
    }
}
