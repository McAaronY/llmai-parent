package com.yangyun.llmai.ai.fixture;

import com.yangyun.llmai.ai.skill.Skill;
import com.yangyun.llmai.ai.skill.SkillLocation;
import com.yangyun.llmai.ai.skill.SkillMarkdownParser;

import java.util.List;
import java.util.Map;

/**
 * 测试夹具：不依赖真实磁盘目录，直接按官方格式生成 {@link Skill}。
 *
 * <p>内部走一遍 {@link SkillMarkdownParser}，保证测试里的技能与真实加载路径同源
 * （字段校验、allowed-tools 归一化等逻辑不会被子弹时间线绕开）。</p>
 */
public final class SkillFixtures {

    private SkillFixtures() {
    }

    /** 最简技能：只有 name / description 与正文 */
    public static Skill of(String name, String description, String body) {
        return of(name, description, body, Map.of());
    }

    /**
     * @param extras 追加到 frontmatter 的原始行，如 {@code "allowed-tools: Read Write"}
     *               或 {@code "metadata:\n  agents: chatAgent"}
     */
    public static Skill of(String name, String description, String body, Map<String, String> extras) {
        StringBuilder frontmatter = new StringBuilder();
        frontmatter.append("---\n");
        frontmatter.append("name: ").append(name).append('\n');
        frontmatter.append("description: ").append(description).append('\n');
        extras.values().forEach(extra -> frontmatter.append(extra).append('\n'));
        frontmatter.append("---\n");
        frontmatter.append(body).append('\n');

        return new SkillMarkdownParser()
                .parse(frontmatter.toString(), SkillLocation.ofClasspath("testskills/" + name), List.of())
                .skill();
    }

    /** 带附属文件清单的技能（read_skill_file 的可读列表用） */
    public static Skill withResources(String name, String description, List<String> resources, String body) {
        Skill parsed = of(name, description, body);
        return new Skill(parsed.name(), parsed.description(), parsed.version(), parsed.license(),
                parsed.compatibility(), parsed.allowedTools(), parsed.metadata(), parsed.instructions(),
                parsed.basePath(), parsed.classpathDir(), parsed.sourcePath(), resources);
    }
}
