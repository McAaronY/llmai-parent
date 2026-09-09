package com.yangyun.llmai.ai.skill;

import java.util.List;

/**
 * 一份 SKILL.md 的解析结果。
 *
 * @param skill    解析出的技能
 * @param warnings 不阻塞加载的告警（name 与目录名不一致、未知字段、正文过长等）
 */
public record SkillParseResult(Skill skill, List<String> warnings) {

    public SkillParseResult {
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }
}
