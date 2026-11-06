package com.yangyun.llmai.ai.skill;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 一个已加载的技能（Skill），对应官方 Agent Skills 协议里的一个技能目录：
 *
 * <pre>
 * my-skill/
 * ├── SKILL.md          # 必需：YAML frontmatter（name/description...） + Markdown 正文
 * ├── scripts/          # 可选：脚本
 * ├── references/       # 可选：参考文档（按需读取）
 * └── assets/           # 可选：模板 / 静态资源
 * </pre>
 *
 * <p>字段与官方 frontmatter 一一对应；{@code metadata} 里额外支持本项目扩展键
 * {@code agents}（绑定到哪些 Agent）与 {@code auto-load}（正文直接注入提示词），
 * 详见 docs/modules/llmai-skills.md。</p>
 *
 * @param name         技能名（官方约束：小写字母/数字/连字符，最长 64，且与目录名一致）
 * @param description  技能描述（官方约束：非空、最长 1024，说明"做什么 + 什么时候用"）
 * @param version      版本号，可为空
 * @param license      许可证名或 LICENSE 文件引用，可为空
 * @param compatibility 运行环境要求（如 {@code python>=3.11}），可为空
 * @param allowedTools frontmatter {@code allowed-tools}：该技能允许使用的工具名，空表示不限制
 * @param metadata     frontmatter {@code metadata}：字符串键值对（含本项目扩展键）
 * @param instructions SKILL.md 去掉 frontmatter 后的 Markdown 正文（渐进式披露的第 2 层）
 * @param basePath     文件系统来源的技能目录；classpath 来源时为 null
 * @param classpathDir classpath 来源的相对目录（如 {@code skills/pdf}）；文件系统来源时为 null
 * @param sourcePath   SKILL.md 的展示路径（日志/接口用）
 * @param resources    技能目录内的附属文件相对路径清单（不含 SKILL.md）
 */
public record Skill(
        String name,
        String description,
        String version,
        String license,
        String compatibility,
        List<String> allowedTools,
        Map<String, String> metadata,
        String instructions,
        Path basePath,
        String classpathDir,
        String sourcePath,
        List<String> resources
) {

    /** frontmatter 扩展键：绑定到哪些 Agent（逗号分隔），空 = 所有 Agent 可用 */
    public static final String META_AGENTS = "agents";
    /** frontmatter 扩展键：true 时正文直接写进 system 提示词，跳过 load_skill 一步 */
    public static final String META_AUTO_LOAD = "auto-load";

    public Skill {
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        instructions = instructions == null ? "" : instructions.strip();
        resources = resources == null ? List.of() : List.copyOf(resources);
        sourcePath = sourcePath == null ? name : sourcePath;
    }

    /** 是否来自文件系统（true 可直接按目录读文件；false 走 classpath 读取） */
    public boolean filesystem() {
        return basePath != null;
    }

    /** 技能正文长度（判断是否被 max-body-chars 截断时有用） */
    public int bodyChars() {
        return instructions.length();
    }

    /** 绑定的 Agent 列表，空 = 所有 Agent 可用 */
    public List<String> agents() {
        return splitList(metadata.get(META_AGENTS));
    }

    /** 是否要求正文直接注入 system 提示词（frontmatter metadata.auto-load: true） */
    public boolean autoLoad() {
        String value = metadata.get(META_AUTO_LOAD);
        return value != null && List.of("true", "yes", "1", "on").contains(value.trim().toLowerCase(Locale.ROOT));
    }

    /** 附属文件是否真实存在（read_skill_file 的前置校验） */
    public boolean hasResource(String relativePath) {
        return resources.contains(relativePath);
    }

    /**
     * 生成渐进式披露第 1 层（metadata 目录）的 XML 片段，风格与 Claude 官方的
     * {@code <available_skills>} 一致。
     *
     * <p>注意：实际注入给大模型的目录由
     * {@link SkillService#systemPromptBlock(String)} 按 {@code max-prompt-chars} 预算渲染
     * （不输出 {@code <version>}，超预算时会去 location / 压描述）；本方法保留“全量字段”版本，
     * 供管理接口展示与自定义拼装使用。</p>
     *
     * @param includeLocation 是否带上技能目录位置（关掉可省 token）
     */
    public String toCatalogXml(boolean includeLocation) {
        StringBuilder sb = new StringBuilder();
        sb.append("<skill>\n");
        sb.append("  <name>").append(name).append("</name>\n");
        sb.append("  <description>").append(oneLine(description)).append("</description>\n");
        if (version != null && !version.isBlank()) {
            sb.append("  <version>").append(oneLine(version)).append("</version>\n");
        }
        if (includeLocation) {
            sb.append("  <location>").append(sourcePath).append("</location>\n");
        }
        sb.append("</skill>");
        return sb.toString();
    }

    /** metadata 只允许字符串值，嵌套结构统一压成一行文本，避免下游取值 NPE */
    static Map<String, String> stringifyMetadata(Map<String, Object> raw) {
        Map<String, String> flat = new LinkedHashMap<>();
        if (raw == null) {
            return flat;
        }
        raw.forEach((key, value) -> {
            if (value == null) {
                return;
            }
            if (value instanceof Map<?, ?> || value instanceof List<?>) {
                flat.put(String.valueOf(key), joinList(toList(value)));
            } else {
                flat.put(String.valueOf(key), oneLine(String.valueOf(value)));
            }
        });
        return flat;
    }

    /** 逗号/分号/空白分隔的字符串 → 去空 trim 后的列表 */
    static List<String> splitList(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (String part : value.split("[,;\\s]+")) {
            if (!part.isBlank()) {
                items.add(part.trim());
            }
        }
        return items;
    }

    private static String joinList(List<String> items) {
        return String.join(",", items);
    }

    /** Map → 单元素列表，List 原样返回，其他 → 空列表 */
    static List<String> toList(Object value) {
        List<String> items = new ArrayList<>();
        if (value instanceof List<?> list) {
            list.forEach(item -> items.add(String.valueOf(item)));
        } else if (value instanceof Map<?, ?> map) {
            map.forEach((k, v) -> items.add(k + "=" + v));
        }
        return items;
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }
}
