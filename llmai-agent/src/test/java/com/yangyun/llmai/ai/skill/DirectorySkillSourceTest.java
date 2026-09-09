package com.yangyun.llmai.ai.skill;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 文件系统技能来源测试：目录布局、附属文件清单、脏数据隔离。
 */
class DirectorySkillSourceTest {

    @TempDir
    Path root;

    private DirectorySkillSource source;

    private static final String SKILL_MD = """
            ---
            name: %s
            description: %s
            ---
            # 怎么做
            按 references 里的清单执行。
            """;

    @BeforeEach
    void setUp() {
        source = new DirectorySkillSource(root, new SkillMarkdownParser(), 3);
    }

    private Path writeSkill(String dirName, String name, String description) throws IOException {
        Path dir = root.resolve(dirName);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"), SKILL_MD.formatted(name, description));
        return dir;
    }

    @Test
    @DisplayName("一个子目录一个技能，附属文件按相对路径登记")
    void loadsSiblingSkillDirectories() throws IOException {
        Path pdf = writeSkill("pdf-processing", "pdf-processing", "处理 PDF");
        Files.createDirectories(pdf.resolve("references"));
        Files.writeString(pdf.resolve("references/checklist.md"), "清单");
        Files.createDirectories(pdf.resolve("scripts"));
        Files.writeString(pdf.resolve("scripts/pack.py"), "print(1)");
        Files.createDirectories(pdf.resolve("assets"));
        Files.write(pdf.resolve("assets/logo.png"), new byte[]{1, 2, 3});
        Files.writeString(pdf.resolve(".DS_Store"), "junk");

        Path news = writeSkill("news-digest", "news-digest", "新闻摘要");
        Files.writeString(news.resolve("SKILL.md"), SKILL_MD.formatted("news-digest", "新闻摘要"));

        SkillLoadReport report = source.load();

        assertThat(report.errors()).isEmpty();
        assertThat(report.skills()).extracting(Skill::name).containsExactly("news-digest", "pdf-processing");

        Skill pdfSkill = report.skills().stream()
                .filter(skill -> skill.name().equals("pdf-processing")).findFirst().orElseThrow();
        assertThat(pdfSkill.filesystem()).isTrue();
        assertThat(pdfSkill.basePath()).isEqualTo(pdf.toAbsolutePath().normalize());
        assertThat(pdfSkill.resources()).containsExactly("assets/logo.png", "references/checklist.md", "scripts/pack.py");
        assertThat(pdfSkill.sourcePath()).endsWith("pdf-processing/SKILL.md");
    }

    @Test
    @DisplayName("嵌套目录（分组存放）也能扫到")
    void loadsNestedSkill() throws IOException {
        Path dir = root.resolve("team-a").resolve("invoice");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"), SKILL_MD.formatted("invoice", "发票处理"));

        SkillLoadReport report = source.load();

        assertThat(report.skills()).extracting(Skill::name).containsExactly("invoice");
    }

    @Test
    @DisplayName("根目录自身就是一个技能目录")
    void loadsRootAsSingleSkill() throws IOException {
        Files.writeString(root.resolve("SKILL.md"), SKILL_MD.formatted("standalone", "独立技能"));

        SkillLoadReport report = source.load();

        assertThat(report.skills()).extracting(Skill::name).containsExactly("standalone");
    }

    @Test
    @DisplayName("构建产物与隐藏目录不参与扫描")
    void skipsBuildAndHiddenDirectories() throws IOException {
        writeSkill("good", "good", "ok");
        Files.createDirectories(root.resolve("node_modules").resolve("dep"));
        Files.writeString(root.resolve("node_modules").resolve("dep").resolve("SKILL.md"),
                SKILL_MD.formatted("dep", "依赖里的技能"));
        Files.createDirectories(root.resolve(".git").resolve("skills"));
        Files.writeString(root.resolve(".git").resolve("skills").resolve("SKILL.md"),
                SKILL_MD.formatted("git-skill", "版本库里的技能"));

        assertThat(source.load().skills()).extracting(Skill::name).containsExactly("good");
    }

    @Test
    @DisplayName("非法技能只记 errors，不影响同目录其他技能")
    void isolatesBrokenSkill() throws IOException {
        writeSkill("good", "good", "ok");
        Path bad = root.resolve("bad-skill");
        Files.createDirectories(bad);
        Files.writeString(bad.resolve("SKILL.md"), "---\nname: bad-skill\n---\n正文\n");

        SkillLoadReport report = source.load();

        assertThat(report.skills()).extracting(Skill::name).containsExactly("good");
        assertThat(report.errors()).hasSize(1);
        assertThat(report.errors().getFirst()).contains("bad-skill").contains("缺少必填字段 description");
    }

    @Test
    @DisplayName("目录不存在时返回空结果而不是异常")
    void missingRootIsEmpty() throws IOException {
        DirectorySkillSource absent = new DirectorySkillSource(root.resolve("nope"),
                new SkillMarkdownParser(), 3);

        assertThat(absent.load().skills()).isEmpty();
    }

    @Test
    @DisplayName("maxScanDepth 限制扫描深度（SKILL.md 相对根目录的路径深度）")
    void respectsMaxScanDepth() throws IOException {
        Path deep = root.resolve("a").resolve("b").resolve("c");
        Files.createDirectories(deep);
        Files.writeString(deep.resolve("SKILL.md"), SKILL_MD.formatted("deep", "太深了"));

        // root/a/b/c/SKILL.md 的深度为 4，默认 maxScanDepth=3 扫不到
        assertThat(new DirectorySkillSource(root, new SkillMarkdownParser(), 3).load().skills()).isEmpty();
        assertThat(new DirectorySkillSource(root, new SkillMarkdownParser(), 4).load().skills())
                .extracting(Skill::name).containsExactly("deep");
    }

    @Test
    @DisplayName("空文件：计入 errors 而不是抛异常")
    void emptyFileIsReportedAsError() throws IOException {
        Path dir = Files.createDirectories(root.resolve("empty-skill"));
        Files.writeString(dir.resolve("SKILL.md"), "");
        writeSkill("good", "good", "ok");

        SkillLoadReport report = source.load();

        assertThat(report.skills()).extracting(Skill::name).containsExactly("good");
        assertThat(report.errors()).hasSize(1);
        assertThat(report.errors().getFirst()).contains("empty-skill");
    }

    @Test
    @DisplayName("来源标识便于日志定位")
    void locationIsReadable() {
        assertThat(source.location()).startsWith("filesystem:").endsWith(root.toString());
        assertThat(List.of(source.location())).hasSize(1);
    }
}
