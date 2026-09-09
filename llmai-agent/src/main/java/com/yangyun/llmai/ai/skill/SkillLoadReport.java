package com.yangyun.llmai.ai.skill;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次技能扫描的结果汇总。
 *
 * @param skills   成功加载的技能
 * @param warnings 只提示不影响使用的告警
 * @param errors   被跳过的技能（格式不合法等），格式为 {@code 路径 -> 原因}
 * @param sources  本次参与扫描的来源标识（如 {@code filesystem:/data/skills}）
 */
public record SkillLoadReport(List<Skill> skills, List<String> warnings, List<String> errors,
                              List<String> sources) {

    public SkillLoadReport {
        skills = skills == null ? List.of() : List.copyOf(skills);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
        errors = errors == null ? List.of() : List.copyOf(errors);
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    public static SkillLoadReport empty() {
        return new SkillLoadReport(List.of(), List.of(), List.of(), List.of());
    }

    /** 合并多个来源的结果（文件系统 + classpath） */
    public SkillLoadReport merge(SkillLoadReport other) {
        if (other == null) {
            return this;
        }
        List<Skill> mergedSkills = new ArrayList<>(skills);
        mergedSkills.addAll(other.skills);
        List<String> mergedWarnings = new ArrayList<>(warnings);
        mergedWarnings.addAll(other.warnings);
        List<String> mergedErrors = new ArrayList<>(errors);
        mergedErrors.addAll(other.errors);
        List<String> mergedSources = new ArrayList<>(sources);
        mergedSources.addAll(other.sources);
        return new SkillLoadReport(mergedSkills, mergedWarnings, mergedErrors, mergedSources);
    }

    public int skillCount() {
        return skills.size();
    }

    public boolean hasErrors() {
        return !errors.isEmpty();
    }
}
