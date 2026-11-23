package com.yangyun.llmai.ai.skill;

import java.nio.file.Path;

/**
 * 技能文件所在的位置，屏蔽"文件系统"和"classpath（含 jar 内）"两种来源的差异。
 *
 * @param dirName 技能目录名（官方要求 name 与其一致，用于校验）
 * @param basePath 文件系统绝对目录；classpath 来源为 null
 * @param classpathDir classpath 相对目录（如 {@code skills/pdf}）；文件系统来源为 null
 */
public record SkillLocation(String dirName, Path basePath, String classpathDir) {

  /** 文件系统来源：{@code <root>/pdf} */
  public static SkillLocation ofDirectory(Path dir) {
    return new SkillLocation(dir.getFileName().toString(), dir.toAbsolutePath().normalize(), null);
  }

  /** classpath 来源：{@code skills/pdf} */
  public static SkillLocation ofClasspath(String relativeDir) {
    String normalized =
        relativeDir.endsWith("/")
            ? relativeDir.substring(0, relativeDir.length() - 1)
            : relativeDir;
    String dirName =
        normalized.contains("/")
            ? normalized.substring(normalized.lastIndexOf('/') + 1)
            : normalized;
    return new SkillLocation(dirName, null, normalized);
  }

  /** SKILL.md 的展示路径（写进日志与提示词的 <location>） */
  public String skillMdDisplay() {
    return basePath != null
        ? basePath.resolve("SKILL.md").toString()
        : "classpath:" + classpathDir + "/SKILL.md";
  }
}
