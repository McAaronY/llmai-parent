package com.yangyun.llmai.ai.skill;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolMeta;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 技能运行时门面：给上层（提示词拼装、工具装配、管理接口）提供统一入口。
 *
 * <p>按官方 Agent Skills 协议的"渐进式披露"（progressive disclosure）分三层：</p>
 * <table border="1">
 *   <caption>三层披露</caption>
 *   <tr><th>层级</th><th>内容</th><th>本项目的落地</th></tr>
 *   <tr><td>1 目录</td><td>name + description（约 100 词/技能）</td>
 *       <td>{@link #systemPromptBlock(String)} 生成 {@code <available_skills>} system 消息</td></tr>
 *   <tr><td>2 正文</td><td>SKILL.md 全文</td>
 *       <td>{@code load_skill} 工具返回值；或 {@code auto-load} 直接注入</td></tr>
 *   <tr><td>3 附属文件</td><td>scripts / references / assets</td>
 *       <td>{@code read_skill_file} 工具按需读取</td></tr>
 * </table>
 *
 * <p>工具装配走 OpenAI function calling 结构（{@code {"type":"function","function":{...}}}），
 * 与 {@code ToolFactory.convertToLlmTools} 输出完全一致，因此对 jdk / okhttp 两种客户端、
 * 以及任何 OpenAI 兼容网关都通用。</p>
 */
@Component
@Slf4j
public class SkillService {

    private final SkillLoader loader;
    private final SkillRegistry registry;
    private final SkillProperties props;
    private final SkillFileReader reader;
    private final ObjectMapper objectMapper;

    public SkillService(SkillLoader loader,
                       SkillRegistry registry,
                       SkillProperties props,
                       SkillFileReader reader,
                       ObjectMapper objectMapper) {
        this.loader = loader;
        this.registry = registry;
        this.props = props;
        this.reader = reader;
        this.objectMapper = objectMapper;
    }

    // ==================== 加载 / 重载 ====================

    /**
     * 重新扫描所有来源并替换注册中心内容（启动引导与 {@code POST /api/admin/skills/reload} 共用）。
     *
     * @return 加载概况（数量、来源、告警、失败明细）
     */
    public synchronized SkillRegistry.LoadSummary reload() {
        if (!props.isEnabled()) {
            registry.reloadAll(List.of());
            registry.recordSummary(new SkillRegistry.LoadSummary(java.time.Instant.now(), 0,
                    List.of(), List.of("llm.skills.enabled=false，技能模块未启用"), List.of()));
            log.warn("⚠️ 技能模块已关闭（llm.skills.enabled=false）");
            return registry.lastSummary();
        }
        SkillLoadReport report = loader.load();
        registry.reloadAll(report.skills());
        SkillRegistry.LoadSummary summary = new SkillRegistry.LoadSummary(
                java.time.Instant.now(), report.skillCount(), report.sources(), report.warnings(), report.errors());
        registry.recordSummary(summary);

        report.warnings().forEach(warning -> log.warn("⚠️ 技能告警: {}", warning));
        report.errors().forEach(error -> log.error("❌ 技能加载失败: {}", error));
        log.info("🧰 技能加载完成: {} 个 {}，来源 {} 个，模式={}",
                report.skillCount(), registry.names(), report.sources().size(), props.getExposeMode());
        return summary;
    }

    public SkillRegistry registry() {
        return registry;
    }

    public SkillProperties properties() {
        return props;
    }

    public Optional<Skill> find(String name) {
        return registry.get(name);
    }

    // ==================== 可用性 ====================

    /** 某个 Agent 是否启用技能模块（受 llm.skills.enabled 与 llm.skills.agents 控制） */
    public boolean enabledFor(String agentKey) {
        if (!props.isEnabled() || registry.isEmpty()) {
            return false;
        }
        return matches(props.getAgents(), agentKey);
    }

    /** 某个 Agent 可见的技能（再叠加技能自身 metadata.agents 绑定） */
    public List<Skill> availableFor(String agentKey) {
        if (!enabledFor(agentKey)) {
            return List.of();
        }
        return registry.list().stream()
                .filter(skill -> matches(skill.agents(), agentKey))
                .toList();
    }

    // ==================== 第 1 层：目录提示词 ====================

    /**
     * 生成注入 system 消息的技能块；无技能可用时返回 null。
     *
     * @param agentKey Agent 名
     */
    public String systemPromptBlock(String agentKey) {
        List<Skill> visible = availableFor(agentKey);
        if (visible.isEmpty()) {
            return null;
        }
        SkillExposeMode mode = props.getExposeMode();
        StringBuilder sb = new StringBuilder();

        sb.append("你可以使用团队沉淀的“技能（Skills）”。技能是遵循官方 Agent Skills 协议的操作手册，"
                + "使用前必须先读取手册正文，再按正文步骤执行。\n\n");

        if (mode != SkillExposeMode.TOOL_PER_SKILL) {
            sb.append("<available_skills>\n");
            visible.forEach(skill -> sb.append(skill.toCatalogXml(props.isIncludeLocation())).append('\n'));
            sb.append("</available_skills>\n\n");
            sb.append("使用规则：\n");
            sb.append("1. 用户请求与某个技能的 description 匹配时，先调用 ").append(SkillTools.LOAD_SKILL)
                    .append("(name) 取回该技能的完整说明，再执行其中的步骤；\n");
            sb.append("2. 正文里引用的文件（references/、scripts/、assets/）用 ")
                    .append(SkillTools.READ_SKILL_FILE).append("(name, path) 按需读取；\n");
            sb.append("3. 一次对话里同一技能只需加载一次，不要重复加载；\n");
            sb.append("4. 没有任何技能匹配时，正常回答即可，不要为了用技能而用技能。\n");
        } else {
            sb.append("可用技能（每个技能已注册成一个同名 function，前缀 ")
                    .append(SkillTools.SKILL_FUNCTION_PREFIX).append("）：\n");
            visible.forEach(skill -> sb.append("- ").append(SkillTools.functionNameOf(skill))
                    .append(": ").append(skill.description()).append('\n'));
            sb.append("\n使用规则：命中某个技能时先调用对应 function 取回操作说明，再按正文步骤执行；"
                    + "正文引用的文件用 ").append(SkillTools.READ_SKILL_FILE).append("(name, path) 读取。\n");
        }

        // auto-load 的技能直接给正文（第 2 层前置），省掉一次工具往返
        List<Skill> autoLoaded = visible.stream().filter(this::isAutoLoad).toList();
        if (!autoLoaded.isEmpty()) {
            sb.append("\n以下技能的操作说明已随本消息一并给出，无需再调用 ").append(SkillTools.LOAD_SKILL).append("：\n");
            for (Skill skill : autoLoaded) {
                sb.append('\n').append(renderSkillBody(skill));
            }
        }

        String block = sb.toString().strip();
        log.debug("🧰 Agent[{}] 技能提示词: skills={} autoLoad={} 长度={}",
                agentKey, visible.size(), autoLoaded.size(), block.length());
        return block;
    }

    /** auto-load 生效来源：llm.skills.auto-load 配置 或 frontmatter metadata.auto-load */
    public boolean isAutoLoad(Skill skill) {
        return props.getAutoLoad().stream().anyMatch(name -> name.equalsIgnoreCase(skill.name()))
                || skill.autoLoad();
    }

    // ==================== 工具装配 ====================

    /**
     * 技能工具的 OpenAI function 定义（不含按 Agent 过滤）。
     * 供 {@code ToolFactory} 注册使用，也供 {@link #enrichAgentTools} 追加。
     */
    public List<ToolMeta> coreToolMetas(List<String> allowedAgents) {
        List<String> agents = allowedAgents == null ? List.of() : allowedAgents;
        List<ToolMeta> metas = new ArrayList<>();
        metas.add(new ToolMeta(SkillTools.LOAD_SKILL, SkillTools.loadSkillDescription(),
                schema(SkillTools.loadSkillSchema()), agents));
        metas.add(new ToolMeta(SkillTools.READ_SKILL_FILE, SkillTools.readSkillFileDescription(),
                schema(SkillTools.readSkillFileSchema()), agents));
        return metas;
    }

    /** 当前配置下应该住到 ToolFactory 里的技能工具（核心两个 + 按模式的每技能 function） */
    public List<ToolMeta> skillToolMetas() {
        List<ToolMeta> metas = new ArrayList<>(coreToolMetas(List.of()));
        if (props.getExposeMode() == SkillExposeMode.TOOL_PER_SKILL
                || props.getExposeMode() == SkillExposeMode.BOTH) {
            registry.list().forEach(skill -> metas.add(new ToolMeta(
                    SkillTools.functionNameOf(skill),
                    SkillTools.perSkillDescription(skill),
                    schema(SkillTools.perSkillSchema()),
                    List.of())));
        }
        return metas;
    }

    /**
     * 按 Agent 精确修正本轮发给大模型的 tools：
     * 先剔掉所有技能工具，再按 {@code llm.skills.agents} / {@code expose-mode} 重新装配，
     * 这样即便 Agent 显式声明了 tools 列表（如 financeAgent）也能拿到技能。
     *
     * @param agentKey  Agent 名
     * @param llmTools  已装配的工具列表（原地修改，必须是可变 List）
     */
    @SuppressWarnings("unchecked")
    public void enrichAgentTools(String agentKey, List<Map<String, Object>> llmTools) {
        if (llmTools == null || !props.isEnabled()) {
            // 技能模块整体关闭时不去动 tools 列表，避免误删业务自己注册的同名工具
            return;
        }
        llmTools.removeIf(tool -> SkillTools.isSkillTool(functionName(tool)));

        List<Skill> visible = availableFor(agentKey);
        if (visible.isEmpty()) {
            return;
        }
        SkillExposeMode mode = props.getExposeMode();
        if (mode == SkillExposeMode.CATALOG || mode == SkillExposeMode.BOTH) {
            coreToolMetas(List.of()).forEach(meta -> llmTools.add(toLlmTool(meta)));
        }
        if (mode == SkillExposeMode.TOOL_PER_SKILL || mode == SkillExposeMode.BOTH) {
            visible.forEach(skill -> llmTools.add(Map.of(
                    "type", "function",
                    "function", Map.of(
                            "name", SkillTools.functionNameOf(skill),
                            "description", SkillTools.perSkillDescription(skill),
                            "parameters", schema(SkillTools.perSkillSchema())))));
        }
        if (props.isEnforceAllowedTools()) {
            applyAllowedTools(agentKey, llmTools);
        }
        log.info("🧰 Agent[{}] 注入技能工具: skills={} tools={}", agentKey, visible.size(),
                llmTools.stream().map(this::functionName).filter(SkillTools::isSkillTool).toList());
    }

    /**
     * 按 auto-load 技能声明的 {@code allowed-tools} 收敛本轮工具集
     * （{@code llm.skills.enforce-allowed-tools=true} 时生效）。
     * 技能工具本身始终保留，否则大模型无法读取技能正文。
     */
    private void applyAllowedTools(String agentKey, List<Map<String, Object>> llmTools) {
        Set<String> allowed = new LinkedHashSet<>();
        availableFor(agentKey).stream()
                .filter(this::isAutoLoad)
                .filter(skill -> !skill.allowedTools().isEmpty())
                .forEach(skill -> allowed.addAll(skill.allowedTools()));
        if (allowed.isEmpty()) {
            return;
        }
        Set<String> keep = new LinkedHashSet<>(allowed);
        keep.addAll(SkillTools.CORE_TOOL_NAMES);
        llmTools.removeIf(tool -> {
            String name = functionName(tool);
            boolean drop = name != null && !keep.contains(name);
            if (drop) {
                log.info("🧰 Agent[{}] 因技能 allowed-tools 限制移除工具: {}", agentKey, name);
            }
            return drop;
        });
    }

    private String functionName(Map<String, Object> tool) {
        Object function = tool == null ? null : tool.get("function");
        if (function instanceof Map<?, ?> map) {
            Object name = map.get("name");
            return name == null ? null : String.valueOf(name);
        }
        return null;
    }

    private Map<String, Object> toLlmTool(ToolMeta meta) {
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", meta.funcName());
        function.put("description", meta.description());
        function.put("parameters", meta.parametersSchema());
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("type", "function");
        tool.put("function", function);
        return tool;
    }

    private Map<String, Object> schema(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            throw new SkillParseException("技能工具 Schema 配置错误: " + e.getMessage(), e);
        }
    }

    // ==================== 第 2 / 3 层：工具执行 ====================

    /**
     * 技能工具的统一执行入口（由 {@code SkillBootstrap} 注册成 ToolFactory 的 handler）。
     *
     * @param toolName load_skill / read_skill_file / skill__xxx
     * @param argsJson 大模型回传的参数 JSON
     * @return 直接塞回大模型的文本（失败时也是可读文本，不抛异常）
     */
    public String invokeTool(String toolName, String argsJson) {
        Map<String, Object> args = readArgs(argsJson);
        String name = stringOf(args.get("name"));
        try {
            return switch (toolName) {
                case SkillTools.LOAD_SKILL -> loadSkill(name);
                case SkillTools.READ_SKILL_FILE -> readSkillFile(name, stringOf(args.get("path")));
                default -> {
                    String fromFunction = SkillTools.skillNameOfFunction(toolName);
                    if (fromFunction == null) {
                        yield "未知的技能工具: " + toolName;
                    }
                    yield loadSkill(fromFunction);
                }
            };
        } catch (IllegalArgumentException | SkillReadException | SkillParseException e) {
            log.warn("⚠️ 技能工具执行失败: tool={} args={} -> {}", toolName, argsJson, e.getMessage());
            return "技能调用失败：" + e.getMessage();
        }
    }

    /** load_skill：返回技能正文 + 元信息头 */
    public String loadSkill(String skillName) {
        Skill skill = registry.require(skillName);
        StringBuilder sb = new StringBuilder();
        sb.append("【技能 ").append(skill.name()).append("】");
        if (notBlank(skill.version())) {
            sb.append("  版本: ").append(skill.version());
        }
        if (notBlank(skill.license())) {
            sb.append("  许可证: ").append(skill.license());
        }
        if (notBlank(skill.compatibility())) {
            sb.append("  环境要求: ").append(skill.compatibility());
        }
        sb.append('\n').append("描述: ").append(skill.description()).append('\n');
        if (!skill.allowedTools().isEmpty()) {
            sb.append("该技能声明的 allowed-tools: ").append(skill.allowedTools()).append('\n');
        }
        sb.append("技能位置: ").append(skill.sourcePath()).append('\n');
        if (skill.resources().isEmpty()) {
            sb.append("该技能没有附属文件。\n");
        } else {
            sb.append("附属文件（用 ").append(SkillTools.READ_SKILL_FILE)
                    .append("(name=\"").append(skill.name()).append("\", path=...) 读取）:\n");
            skill.resources().forEach(path -> sb.append("- ").append(path)
                    .append(reader.allowedExtension(path) ? "" : "  [后缀不可读]").append('\n'));
        }
        sb.append('\n').append(renderSkillBody(skill));
        return sb.toString().strip();
    }

    /** read_skill_file：返回技能目录内某个文件的文本内容 */
    public String readSkillFile(String skillName, String path) {
        Skill skill = registry.require(skillName);
        if (path == null || path.isBlank()) {
            return "缺少 path 参数。技能 " + skill.name() + " 的可用文件:\n"
                    + (skill.resources().isEmpty() ? "(无附属文件)" : String.join("\n", skill.resources()));
        }
        String content = reader.read(skill, path);
        return "【技能 " + skill.name() + " 文件 " + path + "】\n" + content;
    }

    /** 技能正文（按 max-body-chars 截断） */
    private String renderSkillBody(Skill skill) {
        String body = SkillFiles.truncate(skill.instructions(), props.getMaxBodyChars());
        return "<skill_content name=\"" + skill.name() + "\">\n" + body + "\n</skill_content>";
    }

    // ==================== 内部 ====================

    /** 配置/技能声明的名单是否命中该 Agent：空名单 = 全部命中，大小写不敏感 */
    private static boolean matches(List<String> names, String agentKey) {
        if (names == null || names.isEmpty()) {
            return true;
        }
        if (agentKey == null) {
            return false;
        }
        String lower = agentKey.toLowerCase(Locale.ROOT);
        return names.stream().anyMatch(name -> name != null && name.equalsIgnoreCase(lower));
    }

    private Map<String, Object> readArgs(String argsJson) {
        if (argsJson == null || argsJson.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(argsJson, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            log.warn("⚠️ 技能工具参数不是合法 JSON: {}", argsJson);
            return Map.of();
        }
    }

    private static String stringOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
