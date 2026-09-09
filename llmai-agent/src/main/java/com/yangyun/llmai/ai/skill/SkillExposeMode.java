package com.yangyun.llmai.ai.skill;

import java.util.Locale;

/**
 * 技能暴露给大模型的方式。
 *
 * <ul>
 *   <li>{@link #CATALOG}（默认，Claude Agent Skills 官方做法）——
 *       system 提示词里只放 {@code <available_skills>} 目录（name + description），
 *       大模型命中后调用 {@code load_skill} 工具取正文，正文再引用 {@code read_skill_file}。
 *       这就是官方"渐进式披露"三层结构</li>
 *   <li>{@link #TOOL_PER_SKILL}（OpenAI function calling 风格）——
 *       每个技能注册成一个独立 function {@code skill__<name>}，
 *       description 直接用技能描述，调用即返回正文。省一次推理，但技能多时 tools 数组会很大</li>
 *   <li>{@link #BOTH} —— 两种都要（目录 + 每技能 function）</li>
 * </ul>
 *
 * <p>解析大小写不敏感，无法识别时退回默认 {@link #CATALOG}。</p>
 */
public enum SkillExposeMode {
    CATALOG,
    TOOL_PER_SKILL,
    BOTH;

    /** 支持 catalog / tool-per-skill / toolPerSkill / both 等写法 */
    public static SkillExposeMode from(String value) {
        if (value == null || value.isBlank()) {
            return CATALOG;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        return switch (normalized) {
            case "TOOL_PER_SKILL", "TOOLPERSKILL", "TOOL" -> TOOL_PER_SKILL;
            case "BOTH", "ALL" -> BOTH;
            default -> CATALOG;
        };
    }
}
