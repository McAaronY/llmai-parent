package com.yangyun.llmai.ai.skill;

import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 技能加载器：按 {@link SkillProperties} 把所有来源（文件系统 + classpath）扫一遍，
 * 解析、去重、过滤后产出 {@link SkillLoadReport}。
 *
 * <p>去重规则：同名技能先加载者优先（roots 配置顺序在前者优先，其次是 classpath），
 * 后来的只记一条告警，方便"项目内置技能被本地目录覆盖"这类场景排查。</p>
 */
@Component
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class SkillLoader {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SkillLoader.class);

    private final SkillMarkdownParser parser;
    private final SkillProperties props;

    public SkillLoader(SkillMarkdownParser parser, SkillProperties props) {
        this.parser = parser;
        this.props = props;
    }

    /** 扫描全部来源 */
    public SkillLoadReport load() {
        List<Skill> skills = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        List<String> locations = new ArrayList<>();
        Map<String, Skill> byName = new LinkedHashMap<>();

        for (SkillSource source : buildSources(warnings)) {
            locations.add(source.location());
            try {
                SkillLoadReport report = source.load();
                report.warnings().forEach(warning -> warnings.add(source.location() + " -> " + warning));
                errors.addAll(report.errors());
                report.skills().forEach(skill -> keepIfAllowed(skill, byName, skills, warnings));
            } catch (Exception e) {
                errors.add(source.location() + " -> 扫描失败: " + e.getMessage());
                log.error("❌ 技能来源扫描失败: {}", source.location(), e);
            }
        }
        List<Skill> kept = skills;
        if (kept.size() > props.getMaxSkills()) {
            warnings.add("技能数量 " + kept.size() + " 超过 max-skills=" + props.getMaxSkills()
                    + "，只保留前 " + props.getMaxSkills() + " 个");
            kept = new ArrayList<>(kept.subList(0, props.getMaxSkills()));
        }
        return new SkillLoadReport(kept, warnings, errors, locations);
    }

    /** roots（文件系统）+ classpathLocation（classpath）→ 来源列表 */
    private List<SkillSource> buildSources(List<String> warnings) {
        List<SkillSource> sources = new ArrayList<>();
        for (String root : props.getRoots()) {
            Path path = expandHome(root);
            if (!Files.isDirectory(path)) {
                warnings.add("配置的 llm.skills.roots 目录不存在，已跳过: " + path);
                continue;
            }
            sources.add(new DirectorySkillSource(path, parser, props.getMaxScanDepth()));
        }
        String classpathLocation = props.getClasspathLocation();
        if (classpathLocation != null && !classpathLocation.isBlank()) {
            sources.add(new ClasspathSkillSource(classpathLocation, parser));
        }
        return sources;
    }

    /** 黑名单过滤 + 同名去重 */
    private void keepIfAllowed(Skill skill, Map<String, Skill> byName, List<Skill> kept, List<String> warnings) {
        if (props.getExcludeSkills().stream().anyMatch(ex -> ex.equalsIgnoreCase(skill.name()))) {
            warnings.add("技能 " + skill.name() + " 命中 llm.skills.exclude-skills，已跳过");
            return;
        }
        Skill exists = byName.get(skill.name());
        if (exists != null) {
            warnings.add("技能 " + skill.name() + " 重复，保留 " + exists.sourcePath()
                    + "，忽略 " + skill.sourcePath());
            return;
        }
        byName.put(skill.name(), skill);
        kept.add(skill);
    }

    /** 支持 {@code ~/skills} 写法 */
    private static Path expandHome(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.startsWith("~")) {
            value = System.getProperty("user.home") + value.substring(1);
        }
        return Path.of(value).toAbsolutePath().normalize();
    }
}
