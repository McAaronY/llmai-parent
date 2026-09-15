package com.yangyun.llmai.ai.skill;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.fixture.SkillFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 技能运行时门面测试：可见性、目录提示词、工具装配、工具执行返回内容。
 */
class SkillServiceTest {

    private SkillProperties props;
    private SkillRegistry registry;
    private SkillService service;

    private final Skill pdf = SkillFixtures.of("pdf-processing", "合并、拆分、填写 PDF 文件。当用户提到 PDF 时使用。",
            "# PDF 操作\n第一步：确认文件路径。");
    private final Skill invoice = SkillFixtures.of("invoice-audit", "发票合规校验流程",
            "# 校验\n按 checklist 逐项核对。", Map.of("extras", "metadata:\n  agents: financeAgent"));

    @BeforeEach
    void setUp() {
        props = new SkillProperties();
        registry = new SkillRegistry();
        registry.register(pdf);
        registry.register(invoice);
        service = newService(props, registry);
    }

    private static SkillService newService(SkillProperties properties, SkillRegistry skillRegistry) {
        return new SkillService(
                new SkillLoader(new SkillMarkdownParser(), properties),
                skillRegistry, properties, new SkillFileReader(properties), new ObjectMapper());
    }

    // ==================== 可见性 ====================

    @Test
    @DisplayName("默认全部 Agent 可见；metadata.agents 命中的 Agent 才看得到受限技能")
    void filtersSkillsByAgent() {
        // invoice-audit 在 frontmatter 里声明了 metadata.agents: financeAgent，chatAgent 看不到
        assertThat(service.availableFor("chatAgent")).extracting(Skill::name).containsExactly("pdf-processing");
        assertThat(service.availableFor("financeAgent")).extracting(Skill::name)
                .containsExactly("invoice-audit", "pdf-processing");

        props.setAgents(List.of("chatAgent"));
        assertThat(service.enabledFor("chatAgent")).isTrue();
        assertThat(service.enabledFor("systemAgent")).isFalse();
        assertThat(service.availableFor("systemAgent")).isEmpty();
    }

    @Test
    @DisplayName("总开关关闭 / 注册表为空时，任何 Agent 都不启用技能")
    void disabledWhenSwitchOffOrEmpty() {
        props.setEnabled(false);
        assertThat(service.enabledFor("chatAgent")).isFalse();
        assertThat(service.systemPromptBlock("chatAgent")).isNull();

        props.setEnabled(true);
        SkillRegistry empty = new SkillRegistry();
        assertThat(newService(props, empty).enabledFor("chatAgent")).isFalse();
    }

    // ==================== 第 1 层：目录提示词 ====================

    @Test
    @DisplayName("catalog 模式生成 available_skills 目录 + 使用规则")
    void buildsCatalogPrompt() {
        String block = service.systemPromptBlock("chatAgent");

        assertThat(block).isNotNull();
        assertThat(block).contains("<available_skills>")
                .contains("<name>pdf-processing</name>")
                .contains("<description>合并、拆分、填写 PDF 文件")
                .contains("<location>classpath:testskills/pdf-processing/SKILL.md</location>")
                .contains("load_skill")
                .contains("read_skill_file")
                .contains("</available_skills>");
        // 没有声明 auto-load，正文不应出现在目录层
        assertThat(block).doesNotContain("第一步：确认文件路径");
        // invoice-audit 绑定了 financeAgent，chatAgent 不应该看到
        assertThat(block).doesNotContain("<name>invoice-audit</name>");
    }

    @Test
    @DisplayName("include-location=false 时省掉 location 字段（省 token）")
    void canOmitLocation() {
        props.setIncludeLocation(false);

        assertThat(service.systemPromptBlock("chatAgent")).doesNotContain("<location>");
    }

    // ==================== 第 1 层预算（需求：技能提示词不超过 1000 字）====================

    @Test
    @DisplayName("默认预算 1000 字：几十个长描述技能也不会撑爆提示词")
    void catalogBlockStaysWithin1000Chars() {
        for (int i = 0; i < 30; i++) {
            registry.register(SkillFixtures.of("bulk-skill-" + i,
                    "这个技能用来处理批量任务编号" + i + "，" + "详细使用说明".repeat(20), "正文"));
        }

        String block = service.systemPromptBlock("chatAgent");

        assertThat(block).isNotNull();
        assertThat(block.length()).isLessThanOrEqualTo(props.getMaxPromptChars());
        assertThat(block).contains("<available_skills>").contains("load_skill");
    }

    @Test
    @DisplayName("超预算时先丢 location（load_skill 只需要 name），描述仍然保留完整")
    void dropsLocationBeforeDescriptions() {
        for (int i = 0; i < 6; i++) {
            registry.register(SkillFixtures.of("mid-skill-" + i,
                    "中等长度描述，用来触发第一级压缩刚好够用的场景。" + "补充".repeat(20), "正文"));
        }

        String block = service.systemPromptBlock("chatAgent");

        assertThat(block.length()).isLessThanOrEqualTo(props.getMaxPromptChars());
        assertThat(block).doesNotContain("<location>");
    }

    @Test
    @DisplayName("技能少时不压缩：保留 location 与完整描述")
    void noCompressionWhenWithinBudget() {
        String block = service.systemPromptBlock("chatAgent");

        assertThat(block).contains("<location>").doesNotContain("…");
    }

    @Test
    @DisplayName("max-prompt-chars<=0 时不限制（完全交给使用者）")
    void budgetCanBeDisabled() {
        props.setMaxPromptChars(0);
        for (int i = 0; i < 10; i++) {
            registry.register(SkillFixtures.of("huge-skill-" + i, "描述".repeat(200), "正文"));
        }

        assertThat(service.systemPromptBlock("chatAgent").length()).isGreaterThan(1000);
    }

    @Test
    @DisplayName("auto-load 技能正文直接进提示词（第 2 层前置）")
    void autoLoadsSkillBody() {
        props.setAutoLoad(List.of("pdf-processing"));

        String block = service.systemPromptBlock("chatAgent");

        assertThat(block).contains("<skill_content name=\"pdf-processing\">")
                .contains("第一步：确认文件路径");
    }

    @Test
    @DisplayName("frontmatter metadata.auto-load 同样生效")
    void autoLoadFromFrontmatter() {
        Skill auto = SkillFixtures.of("auto-skill", "自动加载", "正文内容",
                Map.of("e1", "metadata:\n  auto-load: \"true\""));
        registry.register(auto);

        assertThat(service.systemPromptBlock("chatAgent")).contains("正文内容");
    }

    @Test
    @DisplayName("tool-per-skill 模式：不出目录，改为列出同名 function")
    void toolPerSkillPrompt() {
        props.setExposeMode(SkillExposeMode.TOOL_PER_SKILL);

        String block = service.systemPromptBlock("chatAgent");

        assertThat(block).doesNotContain("<available_skills>");
        assertThat(block).contains("skill__pdf_processing").doesNotContain("skill__invoice_audit");
        assertThat(service.systemPromptBlock("financeAgent")).contains("skill__invoice_audit");
    }

    // ==================== 工具装配 ====================

    @Test
    @DisplayName("enrichAgentTools：追加 load_skill / read_skill_file，并保留业务工具")
    void appendsSkillTools() {
        List<Map<String, Object>> tools = new ArrayList<>(List.of(
                Map.of("type", "function", "function", Map.of("name", "queryWeather", "description", "d"))));

        service.enrichAgentTools("chatAgent", tools);

        assertThat(names(tools)).contains("queryWeather", SkillTools.LOAD_SKILL, SkillTools.READ_SKILL_FILE);
        assertThat(find(tools, SkillTools.LOAD_SKILL).toString()).contains("name").contains("required");
    }

    @Test
    @DisplayName("enrichAgentTools：不重复追加，且能刷掉别的 Agent 的技能 function")
    void enrichIsIdempotentAndExact() {
        props.setExposeMode(SkillExposeMode.BOTH);
        List<Map<String, Object>> tools = new ArrayList<>();
        service.enrichAgentTools("chatAgent", tools);
        int first = tools.size();
        service.enrichAgentTools("chatAgent", tools);

        assertThat(tools).hasSize(first);
        assertThat(names(tools)).contains("skill__pdf_processing");

        // financeAgent 看不到 invoice-audit 之外的技能？反过来：只允许 chatAgent 时，别的 Agent 应被清空
        props.setAgents(List.of("chatAgent"));
        List<Map<String, Object>> other = new ArrayList<>(tools);
        service.enrichAgentTools("systemAgent", other);
        assertThat(names(other)).doesNotContain(SkillTools.LOAD_SKILL, "skill__pdf_processing");
    }

    @Test
    @DisplayName("技能模块关闭时不动 tools 列表（不误删业务同名工具）")
    void disabledLeavesToolsUntouched() {
        props.setEnabled(false);
        List<Map<String, Object>> tools = new ArrayList<>(List.of(
                Map.of("type", "function", "function", Map.of("name", SkillTools.LOAD_SKILL, "description", "业务自己的工具"))));

        service.enrichAgentTools("chatAgent", tools);

        assertThat(names(tools)).containsExactly(SkillTools.LOAD_SKILL);
    }

    @Test
    @DisplayName("tool-per-skill 模式下每个可见技能各一个 function")
    void oneFunctionPerSkill() {
        props.setExposeMode(SkillExposeMode.TOOL_PER_SKILL);
        List<Map<String, Object>> tools = new ArrayList<>();

        service.enrichAgentTools("chatAgent", tools);

        assertThat(names(tools)).contains("skill__pdf_processing");
        assertThat(names(tools)).doesNotContain(SkillTools.LOAD_SKILL);
        assertThat(find(tools, "skill__invoice_audit")).isNull();   // 绑定 financeAgent，chatAgent 不可见
        assertThat(enrichForFinance()).contains("skill__invoice_audit");
    }

    @Test
    @DisplayName("enforce-allowed-tools：auto-load 技能的 allowed-tools 收敛工具集")
    void enforcesAllowedTools() {
        Skill restricted = SkillFixtures.of("restricted", "只准读文件", "正文",
                Map.of("tools", "allowed-tools: read_skill_file",
                        "meta", "metadata:\n  auto-load: \"true\""));
        registry.register(restricted);
        props.setEnforceAllowedTools(true);
        List<Map<String, Object>> tools = new ArrayList<>(List.of(
                Map.of("type", "function", "function", Map.of("name", "queryWeather", "description", "d")),
                Map.of("type", "function", "function", Map.of("name", "read_skill_file", "description", "d"))));

        service.enrichAgentTools("chatAgent", tools);

        assertThat(names(tools)).doesNotContain("queryWeather")
                .contains(SkillTools.READ_SKILL_FILE, SkillTools.LOAD_SKILL);
    }

    // ==================== 第 2 / 3 层：工具执行 ====================

    @Test
    @DisplayName("load_skill 返回元信息头 + 正文")
    void loadSkillReturnsBody() {
        Skill withFiles = SkillFixtures.withResources("pdf-processing", pdf.description(),
                List.of("references/guide.md", "assets/logo.bin"), "# PDF 操作\n第一步：确认文件路径。");
        registry.register(withFiles);

        String result = service.invokeTool(SkillTools.LOAD_SKILL, "{\"name\":\"pdf-processing\"}");

        assertThat(result).contains("【技能 pdf-processing】")
                .contains("描述: " + pdf.description().substring(0, 10))
                .contains("references/guide.md")
                .contains("assets/logo.bin  [后缀不可读]")
                .contains("<skill_content name=\"pdf-processing\">")
                .contains("第一步：确认文件路径");
    }

    @Test
    @DisplayName("load_skill 技能不存在：回可读错误而不是抛异常")
    void loadUnknownSkill() {
        String result = service.invokeTool(SkillTools.LOAD_SKILL, "{\"name\":\"nope\"}");

        assertThat(result).contains("技能调用失败").contains("未找到技能: nope");
    }

    @Test
    @DisplayName("参数缺失/非法 JSON 都能兜住")
    void toleratesBadArguments() {
        assertThat(service.invokeTool(SkillTools.LOAD_SKILL, "")).contains("未找到技能");
        assertThat(service.invokeTool(SkillTools.LOAD_SKILL, "不是JSON")).contains("未找到技能");
        assertThat(service.invokeTool(SkillTools.READ_SKILL_FILE, "{\"name\":\"pdf-processing\"}"))
                .contains("缺少 path 参数");
        assertThat(service.invokeTool("skill_unknown", "{}")).contains("未知的技能工具");
    }

    @Test
    @DisplayName("skill__xxx function 调用等价于 load_skill")
    void perSkillFunctionDispatches() {
        String result = service.invokeTool(SkillTools.functionNameOf(pdf), "{}");

        assertThat(result).contains("【技能 pdf-processing】").contains("第一步：确认文件路径");
    }

    @Test
    @DisplayName("read_skill_file 越权路径被拒绝")
    void readSkillFileRejectsTraversal() {
        String result = service.invokeTool(SkillTools.READ_SKILL_FILE,
                "{\"name\":\"pdf-processing\",\"path\":\"../../../../etc/passwd\"}");

        assertThat(result).contains("技能调用失败").contains("上跳");
    }

    // ==================== 重载 ====================

    @Test
    @DisplayName("reload 会重扫来源并替换注册表")
    void reloadReplacesRegistry() {
        props.setClasspathLocation("testskills");

        SkillRegistry.LoadSummary summary = service.reload();

        assertThat(summary.loaded()).isEqualTo(1);
        assertThat(registry.names()).containsExactly("echo-reader");
        assertThat(summary.sources()).containsExactly("classpath:testskills");
    }

    @Test
    @DisplayName("reload 在总开关关闭时清空注册表并记录原因")
    void reloadWhenDisabled() {
        props.setEnabled(false);

        SkillRegistry.LoadSummary summary = service.reload();

        assertThat(summary.loaded()).isZero();
        assertThat(registry.isEmpty()).isTrue();
        assertThat(summary.warnings()).anyMatch(warning -> warning.contains("未启用"));
    }

    // ==================== 内部 ====================

    private List<String> enrichForFinance() {
        List<Map<String, Object>> tools = new ArrayList<>();
        service.enrichAgentTools("financeAgent", tools);
        return names(tools);
    }

    private static List<String> names(List<Map<String, Object>> tools) {
        return tools.stream().map(tool -> String.valueOf(function(tool).get("name"))).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> function(Map<String, Object> tool) {
        return (Map<String, Object>) tool.get("function");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> find(List<Map<String, Object>> tools, String name) {
        return tools.stream()
                .filter(tool -> name.equals(function(tool).get("name")))
                .findFirst()
                .map(tool -> (Map<String, Object>) function(tool).get("parameters"))
                .orElse(null);
    }
}
