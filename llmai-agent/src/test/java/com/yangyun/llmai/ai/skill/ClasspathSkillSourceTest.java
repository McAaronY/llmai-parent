package com.yangyun.llmai.ai.skill;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * classpath 技能来源测试（技能文件放在 {@code src/test/resources/testskills} 下，
 * 打成 jar 后走的是同一套 URL 解析逻辑）。
 */
class ClasspathSkillSourceTest {

    private SkillLoadReport load() throws IOException {
        return new ClasspathSkillSource("/testskills/", new SkillMarkdownParser()).load();
    }

    @Test
    @DisplayName("从 classpath 扫描 SKILL.md 并登记附属文件")
    void loadsSkillFromClasspath() throws IOException {
        SkillLoadReport report = load();

        assertThat(report.errors()).isEmpty();
        assertThat(report.skills()).extracting(Skill::name).containsExactly("echo-reader");
        assertThat(report.sources()).containsExactly("classpath:testskills");

        Skill skill = report.skills().getFirst();
        assertThat(skill.filesystem()).isFalse();
        assertThat(skill.classpathDir()).isEqualTo("testskills/echo-reader");
        assertThat(skill.sourcePath()).isEqualTo("classpath:testskills/echo-reader/SKILL.md");
        assertThat(skill.version()).isEqualTo("0.1.0");
        assertThat(skill.license()).isEqualTo("Apache-2.0");
        assertThat(skill.allowedTools()).containsExactly("load_skill", "read_skill_file");
        assertThat(skill.agents()).containsExactly("chatAgent");
        assertThat(skill.resources()).containsExactly("references/guide.md", "scripts/run.sh");
        assertThat(skill.instructions()).contains("使用步骤");
    }

    @Test
    @DisplayName("classpath 技能也能读取附属文件")
    void readsClasspathResource() throws IOException {
        Skill skill = load().skills().getFirst();
        SkillFileReader reader = new SkillFileReader(new SkillProperties());

        assertThat(reader.read(skill, "references/guide.md")).contains("classpath 里的参考文档内容");
        assertThat(reader.read(skill, "scripts/run.sh")).contains("echo hello-skill");
        assertThat(reader.read(skill, "")).contains("使用步骤");
    }

    @Test
    @DisplayName("路径不存在 / 后缀不允许：给出可读错误")
    void rejectsBadPaths() throws IOException {
        Skill skill = load().skills().getFirst();
        SkillProperties props = new SkillProperties();
        SkillFileReader reader = new SkillFileReader(props);

        assertThatThrownBy(() -> reader.read(skill, "references/nope.md"))
                .isInstanceOf(SkillReadException.class)
                .hasMessageContaining("找不到技能文件");

        assertThatThrownBy(() -> reader.read(skill, "../secret.txt"))
                .isInstanceOf(SkillReadException.class)
                .hasMessageContaining("不允许 .. 上跳");

        assertThatThrownBy(() -> reader.read(skill, "assets/model.bin"))
                .isInstanceOf(SkillReadException.class)
                .hasMessageContaining("后缀的文件不能读取");
    }

    @Test
    @DisplayName("扫不到位置时返回空结果")
    void missingLocationIsEmpty() throws IOException {
        SkillLoadReport report = new ClasspathSkillSource("no-such-skills", new SkillMarkdownParser()).load();

        assertThat(report.skills()).isEmpty();
        assertThat(report.errors()).isEmpty();
        assertThat(List.of(report.sources())).hasSize(1);
    }

    @Test
    @DisplayName("classpath 里的空 SKILL.md 只记录错误，不影响同目录其他技能")
    void emptySkillFileIsReportedAsError() throws IOException {
        // src/test/resources/testskills-dirty/ 下只有一个空 SKILL.md
        SkillLoadReport report = new ClasspathSkillSource("testskills-dirty", new SkillMarkdownParser()).load();

        assertThat(report.skills()).isEmpty();
        assertThat(report.errors()).anyMatch(error -> error.contains("broken") && error.contains("内容为空"));
    }
}
