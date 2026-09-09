package com.yangyun.llmai.ai.skill;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 技能启动引导测试：技能工具是否正确进入 {@code ToolFactory}，
 * 以及 reload 时工具注册是否会跟随 expose-mode / 技能增删同步收敛。
 */
class SkillBootstrapTest {

    private ObjectMapper objectMapper;
    private ToolFactory toolFactory;
    private SkillProperties props;
    private SkillRegistry registry;
    private SkillService service;
    private SkillBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        toolFactory = new ToolFactory(objectMapper);
        props = new SkillProperties();
        props.setClasspathLocation("testskills");
        registry = new SkillRegistry();
        service = new SkillService(new SkillLoader(new SkillMarkdownParser(), props), registry, props,
                new SkillFileReader(props), objectMapper);
        bootstrap = new SkillBootstrap(service, toolFactory);
        bootstrap.bootstrap();
    }

    @Test
    @DisplayName("启动即加载技能并注册 load_skill / read_skill_file 工具")
    void registersSkillToolsOnStartup() {
        assertThat(registry.names()).containsExactly("echo-reader");
        assertThat(toolFactory.get(SkillTools.LOAD_SKILL)).isNotNull();
        assertThat(toolFactory.get(SkillTools.READ_SKILL_FILE)).isNotNull();
        // 技能工具只是本地读文件，必须同步执行
        assertThat(toolFactory.get(SkillTools.LOAD_SKILL).isSync()).isTrue();
        assertThat(toolFactory.get(SkillTools.LOAD_SKILL).meta().allowedAgents()).isEmpty();
    }

    @Test
    @DisplayName("走 ToolFactory 的完整执行链路（与普通 functionCall 同一条路）")
    void invokesThroughToolFactory() {
        String loaded = toolFactory.invoke(SkillTools.LOAD_SKILL, "{\"name\":\"echo-reader\"}");

        assertThat(loaded).contains("【技能 echo-reader】").contains("使用步骤");

        String file = toolFactory.invoke(SkillTools.READ_SKILL_FILE,
                "{\"name\":\"echo-reader\",\"path\":\"references/guide.md\"}");
        assertThat(file).contains("classpath 里的参考文档内容");
    }

    @Test
    @DisplayName("未注册工具不会污染 Agent 工具清单：技能工具是全局工具")
    void skillToolsAreGlobal() {
        List<String> chatTools = toolFactory.getToolsForAgent("chatAgent", java.util.Set.of())
                .stream().map(meta -> meta.funcName()).toList();

        assertThat(chatTools).contains(SkillTools.LOAD_SKILL, SkillTools.READ_SKILL_FILE);
    }

    @Test
    @DisplayName("expose-mode 改为 tool-per-skill 后 reload：新增技能 function，切回 catalog 后收回")
    void reloadSyncsToolRegistration() {
        props.setExposeMode(SkillExposeMode.TOOL_PER_SKILL);
        bootstrap.reload();

        assertThat(toolFactory.get("skill__echo_reader")).isNotNull();

        props.setExposeMode(SkillExposeMode.CATALOG);
        bootstrap.reload();

        assertThat(toolFactory.get("skill__echo_reader")).isNull();
        assertThat(toolFactory.get(SkillTools.LOAD_SKILL)).isNotNull();
    }

    @Test
    @DisplayName("配置的 roots 目录不存在：只记录错误，不抛异常")
    void toleratesMissingRoots() {
        props.setRoots(List.of("/tmp/definitely-not-a-skill-dir-" + System.nanoTime()));

        SkillRegistry.LoadSummary summary = bootstrap.reload();

        assertThat(summary.loaded()).isEqualTo(1);   // classpath 里的技能仍然加载成功
        assertThat(summary.warnings()).anyMatch(warning -> warning.contains("目录不存在"));
    }

    @Test
    @DisplayName("总开关关闭：注册表清空且不再注册新技能工具")
    void disabledClearsEverything() {
        props.setEnabled(false);
        bootstrap.reload();

        assertThat(registry.isEmpty()).isTrue();
        assertThat(service.systemPromptBlock("chatAgent")).isNull();
    }
}
