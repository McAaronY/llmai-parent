package com.yangyun.llmai.ai.skill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** SKILL.md 解析测试：覆盖官方 Agent Skills 协议的字段与校验规则。 */
class SkillMarkdownParserTest {

  private SkillMarkdownParser parser;
  private SkillLocation location;

  @BeforeEach
  void setUp() {
    parser = new SkillMarkdownParser();
    location = SkillLocation.ofDirectory(Path.of("/tmp/skills/pdf-processing"));
  }

  private SkillParseResult parse(String content) {
    return parser.parse(content, location, List.of("references/a.md"));
  }

  @Test
  @DisplayName("标准 frontmatter：全部字段按官方命名解析")
  void parsesFullOfficialFrontmatter() {
    SkillParseResult result =
        parse(
            """
                ---
                name: pdf-processing
                description: 合并与拆分 PDF 的操作指南。当用户处理 PDF 文件时使用。
                license: Apache-2.0
                version: 1.2.0
                compatibility: python>=3.11
                allowed-tools: Read Write
                metadata:
                  author: yy
                  agents: chatAgent,financeAgent
                  auto-load: "true"
                ---

                # 步骤
                1. 先读 references/a.md
                """);

    Skill skill = result.skill();
    assertThat(skill.name()).isEqualTo("pdf-processing");
    assertThat(skill.description()).startsWith("合并与拆分 PDF");
    assertThat(skill.license()).isEqualTo("Apache-2.0");
    assertThat(skill.version()).isEqualTo("1.2.0");
    assertThat(skill.compatibility()).isEqualTo("python>=3.11");
    assertThat(skill.allowedTools()).containsExactly("Read", "Write");
    assertThat(skill.metadata()).containsEntry("author", "yy");
    assertThat(skill.agents()).containsExactly("chatAgent", "financeAgent");
    assertThat(skill.autoLoad()).isTrue();
    assertThat(skill.instructions()).startsWith("# 步骤").contains("1. 先读 references/a.md");
    assertThat(skill.sourcePath()).endsWith("pdf-processing/SKILL.md");
    assertThat(skill.resources()).containsExactly("references/a.md");
    assertThat(result.warnings()).isEmpty();
  }

  @Test
  @DisplayName("allowed-tools 支持 YAML 列表写法")
  void allowsToolListStyle() {
    SkillParseResult result =
        parse(
            """
                ---
                name: pdf-processing
                description: do pdf
                allowed-tools:
                  - Read
                  - Write
                ---
                body
                """);

    assertThat(result.skill().allowedTools()).containsExactly("Read", "Write");
  }

  @Test
  @DisplayName("缺 name 时按目录名兜底并给出告警")
  void fallsBackToDirectoryName() {
    SkillParseResult result =
        parse(
            """
                ---
                description: 只有一个描述
                ---
                body
                """);

    assertThat(result.skill().name()).isEqualTo("pdf-processing");
    assertThat(result.warnings()).anyMatch(warning -> warning.contains("未声明 name"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"pdf_processing", "-pdf", "pdf--processing", "pdf/", "pdf-"})
  @DisplayName("name 必须是小写字母/数字/单连字符，且不以连字符开头结尾")
  void rejectsInvalidName(String name) {
    assertThatThrownBy(
            () ->
                parse(
                        """
                ---
                name: %s
                description: x
                ---
                body
                """
                        .formatted(name)))
        .isInstanceOf(SkillParseException.class)
        .hasMessageContaining("name");
  }

  @Test
  @DisplayName("大写 name 不报错：自动转小写并告警")
  void normalizesUppercaseName() {
    SkillParseResult result =
        parse(
            """
                ---
                name: PDF-Processing
                description: x
                ---
                body
                """);

    assertThat(result.skill().name()).isEqualTo("pdf-processing");
    assertThat(result.warnings()).anyMatch(warning -> warning.contains("已自动转换"));
  }

  @Test
  @DisplayName("name 超过 64 字符直接失败")
  void rejectsTooLongName() {
    String name = "a".repeat(65);
    assertThatThrownBy(
            () ->
                parse(
                        """
                ---
                name: %s
                description: x
                ---
                body
                """
                        .formatted(name)))
        .isInstanceOf(SkillParseException.class)
        .hasMessageContaining("超过 64");
  }

  @Test
  @DisplayName("description 必填（官方唯一强制字段之一）")
  void requiresDescription() {
    assertThatThrownBy(
            () ->
                parse(
                    """
                ---
                name: pdf-processing
                ---
                body
                """))
        .isInstanceOf(SkillParseException.class)
        .hasMessageContaining("缺少必填字段 description");
  }

  @Test
  @DisplayName("description 超过 1024 字符直接失败")
  void rejectsTooLongDescription() {
    assertThatThrownBy(
            () ->
                parse(
                        """
                ---
                name: pdf-processing
                description: %s
                ---
                body
                """
                        .formatted("长".repeat(1025))))
        .isInstanceOf(SkillParseException.class)
        .hasMessageContaining("超过 1024");
  }

  @Test
  @DisplayName("name 与目录名不一致只告警，不阻塞加载")
  void warnsOnNameDirectoryMismatch() {
    SkillParseResult result =
        parse(
            """
                ---
                name: other-name
                description: x
                ---
                body
                """);

    assertThat(result.skill().name()).isEqualTo("other-name");
    assertThat(result.warnings()).anyMatch(warning -> warning.contains("与目录名"));
  }

  @Test
  @DisplayName("未知字段忽略并告警（协议允许实现方扩展）")
  void warnsOnUnknownField() {
    SkillParseResult result =
        parse(
            """
                ---
                name: pdf-processing
                description: x
                owner-team: infra
                ---
                body
                """);

    assertThat(result.warnings()).anyMatch(warning -> warning.contains("owner-team"));
  }

  @Test
  @DisplayName("没有 frontmatter / 未闭合 / 空文件：报清晰错误")
  void reportsFrontmatterStructureErrors() {
    assertThatThrownBy(() -> parse("# 直接就是正文\n"))
        .isInstanceOf(SkillParseException.class)
        .hasMessageContaining("必须以 YAML frontmatter");

    assertThatThrownBy(() -> parse("---\nname: pdf-processing\n"))
        .isInstanceOf(SkillParseException.class)
        .hasMessageContaining("没有闭合");

    assertThatThrownBy(() -> parse("   \n"))
        .isInstanceOf(SkillParseException.class)
        .hasMessageContaining("内容为空");
  }

  @Test
  @DisplayName("frontmatter YAML 语法错误转成可读异常")
  void reportsBrokenYaml() {
    assertThatThrownBy(
            () ->
                parse(
                    """
                ---
                name: pdf-processing
                 description: 缩进错了
                ---
                body
                """))
        .isInstanceOf(SkillParseException.class)
        .hasMessageContaining("frontmatter YAML 解析失败");
  }

  @Test
  @DisplayName("CRLF + BOM + 正文为空：能解析，正文空只告警")
  void toleratesCrlfAndBom() {
    SkillParseResult result = parse("﻿---\r\nname: pdf-processing\r\ndescription: x\r\n---\r\n");

    assertThat(result.skill().name()).isEqualTo("pdf-processing");
    assertThat(result.skill().instructions()).isEmpty();
    assertThat(result.warnings()).anyMatch(warning -> warning.contains("正文为空"));
  }

  @Test
  @DisplayName("正文超过建议词数时告警")
  void warnsOnLongBody() {
    String body = "word ".repeat(SkillMarkdownParser.RECOMMENDED_BODY_WORDS + 10);
    SkillParseResult result =
        parse(
                """
                ---
                name: pdf-processing
                description: x
                ---
                """
                + body);

    assertThat(result.warnings()).anyMatch(warning -> warning.contains("建议的"));
  }
}
