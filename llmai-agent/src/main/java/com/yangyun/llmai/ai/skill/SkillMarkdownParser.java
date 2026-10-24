package com.yangyun.llmai.ai.skill;

import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SKILL.md 解析器 —— 官方 Agent Skills（Claude Skills）文件格式。
 *
 * <p>文件结构：</p>
 * <pre>
 * ---
 * name: pdf-processing
 * description: 编辑 PDF 的操作指南。当用户要合并/拆分/填写 PDF 时使用。
 * license: Apache-2.0
 * allowed-tools: Read Write
 * metadata:
 *   version: 1.0.0
 *   agents: financeAgent            # 本项目扩展键：只给这些 Agent 用
 *   auto-load: "false"              # 本项目扩展键：true = 正文直接进提示词
 * ---
 *
 * # 正文（Markdown 指令，渐进式披露第 2 层）
 * </pre>
 *
 * <p>校验规则按官方 spec：</p>
 * <ul>
 *   <li>{@code name}：必填（缺省取目录名），≤{@value #MAX_NAME} 字符，
 *       只允许小写字母/数字/连字符，不能以连字符开头结尾、不能有连续连字符，且应与目录名一致</li>
 *   <li>{@code description}：必填，≤{@value #MAX_DESCRIPTION} 字符，说明"做什么 + 何时用"</li>
 *   <li>{@code allowed-tools}：字符串（空格/逗号分隔）或 YAML 列表都接受</li>
 *   <li>未知字段：只告警不失败（协议允许实现方忽略扩展字段）</li>
 * </ul>
 */
@Component
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class SkillMarkdownParser {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SkillMarkdownParser.class);

    static final int MAX_NAME = 64;
    static final int MAX_DESCRIPTION = 1024;
    /** 官方建议正文控制在 5000 词以内，超出只告警 */
    static final int RECOMMENDED_BODY_WORDS = 5000;
    static final String SKILL_FILE_NAME = "SKILL.md";

    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");
    /** frontmatter 必须从文件第一行开始 */
    private static final Pattern FENCE = Pattern.compile("^\\s*(---|\\.\\.\\.)\\s*$");
    /** 官方字段 + 常见实现方字段，其余只告警 */
    private static final Set<String> KNOWN_KEYS = new LinkedHashSet<>(List.of(
            "name", "description", "license", "allowed-tools", "metadata", "version", "compatibility",
            "model", "context", "agent", "user-invocable", "disable-model-invocation", "when-to-use"));

    /**
     * 解析一份 SKILL.md。
     *
     * @param content   文件全文
     * @param location  技能所在位置（提供目录名与展示路径）
     * @param resources 该技能目录内的附属文件相对路径（可为空列表）
     * @return 技能实体 + 告警列表
     * @throws SkillParseException 缺少 frontmatter / 缺 description / name 非法等硬错误
     */
    public SkillParseResult parse(String content, SkillLocation location, List<String> resources) {
        List<String> warnings = new ArrayList<>();
        String text = stripBom(content == null ? "" : content).replace("\r\n", "\n");

        FrontmatterSplit split = splitFrontmatter(text, location);
        Map<String, Object> fields = loadYaml(split.frontmatter(), location);

        String name = resolveName(fields, location, warnings);
        String description = requireDescription(fields, location);
        String license = stringOf(fields.get("license"));
        String version = stringOf(fields.get("version"));
        String compatibility = stringOf(fields.get("compatibility"));
        List<String> allowedTools = Skill.splitList(stringOf(fields.get("allowed-tools")));
        Map<String, String> metadata = Skill.stringifyMetadata(mapOf(fields.get("metadata")));

        // metadata 里允许覆盖 version（官方 metadata 是自由键值表）
        if (version == null) {
            version = metadata.get("version");
        }
        // metadata 里可以声明 agents 白名单（本项目扩展），也支持顶层写 allowed-tools
        fields.keySet().stream()
                .filter(key -> !KNOWN_KEYS.contains(key))
                .forEach(key -> warnings.add("忽略未知 frontmatter 字段: " + key));

        String body = split.body().strip();
        if (body.isEmpty()) {
            warnings.add("SKILL.md 正文为空，技能只有描述可用");
        } else if (countWords(body) > RECOMMENDED_BODY_WORDS) {
            warnings.add("正文超过官方建议的 " + RECOMMENDED_BODY_WORDS + " 词，建议把细节下沉到 references/ 文件");
        }
        if (allowedTools.isEmpty() && !metadata.getOrDefault("allowed-tools", "").isBlank()) {
            allowedTools = Skill.splitList(metadata.get("allowed-tools"));
        }

        Skill skill = new Skill(name, description, version, license, compatibility, allowedTools,
                metadata, body, location.basePath(), location.classpathDir(),
                location.skillMdDisplay(), resources == null ? List.of() : resources);
        return new SkillParseResult(skill, warnings);
    }

    // ==================== frontmatter 切分 ====================

    /** YAML 头部 + Markdown 正文 */
    record FrontmatterSplit(String frontmatter, String body) {
    }

    /** 切出首尾 {@code ---} 之间的 frontmatter；缺失直接报错 */
    private FrontmatterSplit splitFrontmatter(String text, SkillLocation location) {
        List<String> lines = List.of(text.split("\n", -1));
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            if (i > 0 || !FENCE.matcher(line).matches()) {
                throw new SkillParseException("SKILL.md 必须以 YAML frontmatter (---) 开头: "
                        + location.skillMdDisplay());
            }
            start = i;
            break;
        }
        if (start < 0) {
            throw new SkillParseException("SKILL.md 内容为空: " + location.skillMdDisplay());
        }
        int end = -1;
        for (int i = start + 1; i < lines.size(); i++) {
            if (FENCE.matcher(lines.get(i)).matches()) {
                end = i;
                break;
            }
        }
        if (end < 0) {
            throw new SkillParseException("SKILL.md 的 frontmatter 没有闭合的 ---: " + location.skillMdDisplay());
        }
        String frontmatter = String.join("\n", lines.subList(start + 1, end));
        String body = String.join("\n", lines.subList(end + 1, lines.size()));
        return new FrontmatterSplit(frontmatter, body);
    }

    /** 只解析普通标量/列表/字典，SafeConstructor 禁止任意类构造，避免反序列化风险 */
    private Map<String, Object> loadYaml(String frontmatter, SkillLocation location) {
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(256 * 1024);
        try {
            Object loaded = new Yaml(new SafeConstructor(options)).load(frontmatter);
            if (loaded == null) {
                return Map.of();
            }
            if (!(loaded instanceof Map<?, ?>)) {
                throw new SkillParseException("frontmatter 必须是 key: value 结构: " + location.skillMdDisplay());
            }
            Map<String, Object> result = new java.util.LinkedHashMap<>();
            ((Map<?, ?>) loaded).forEach((key, value) -> result.put(String.valueOf(key), value));
            return result;
        } catch (SkillParseException e) {
            throw e;
        } catch (Exception e) {
            throw new SkillParseException("frontmatter YAML 解析失败: " + location.skillMdDisplay()
                    + " -> " + e.getMessage(), e);
        }
    }

    // ==================== 字段校验 ====================

    private String resolveName(Map<String, Object> fields, SkillLocation location, List<String> warnings) {
        String name = stringOf(fields.get("name"));
        if (name == null) {
            // 官方允许实现方以目录名兜底
            name = location.dirName();
            warnings.add("frontmatter 未声明 name，按目录名取: " + name);
        }
        String rawName = name.trim();
        name = rawName.toLowerCase(Locale.ROOT);
        if (!rawName.equals(name)) {
            warnings.add("技能 name 按官方约定应为小写，已自动转换: " + rawName + " -> " + name);
        }
        if (name.length() > MAX_NAME) {
            throw new SkillParseException("技能 name 超过 " + MAX_NAME + " 字符: " + name
                    + " (" + location.skillMdDisplay() + ")");
        }
        if (!NAME_PATTERN.matcher(name).matches()) {
            throw new SkillParseException("技能 name 不合法（只允许小写字母/数字/单个连字符，且不能以连字符开头结尾）: "
                    + name + " (" + location.skillMdDisplay() + ")");
        }
        if (!name.equals(location.dirName().toLowerCase(Locale.ROOT))) {
            warnings.add("技能 name=" + name + " 与目录名=" + location.dirName() + " 不一致，建议保持一致");
        }
        return name;
    }

    private String requireDescription(Map<String, Object> fields, SkillLocation location) {
        String description = stringOf(fields.get("description"));
        if (description == null) {
            throw new SkillParseException("缺少必填字段 description: " + location.skillMdDisplay());
        }
        if (description.length() > MAX_DESCRIPTION) {
            throw new SkillParseException("description 超过 " + MAX_DESCRIPTION + " 字符（当前 "
                    + description.length() + "）: " + location.skillMdDisplay());
        }
        return description;
    }

    /** 标量转字符串；列表压成逗号分隔（官方 allowed-tools 两种写法都支持） */
    private String stringOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> || value instanceof Map<?, ?>) {
            List<String> items = Skill.toList(value);
            return items.isEmpty() ? null : String.join(",", items);
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> mapOf(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        if (value instanceof List<?> list) {
            // 支持 metadata: [{key: a, value: b}] 这种写法
            Map<String, Object> result = new java.util.LinkedHashMap<>();
            list.forEach(item -> {
                if (item instanceof Map<?, ?> one) {
                    Object key = one.get("key");
                    result.put(String.valueOf(key == null ? one.keySet().iterator().next() : key),
                            key == null ? one : one.get("value"));
                }
            });
            return result;
        }
        return Map.of();
    }

    private static String stripBom(String text) {
        return text.startsWith("﻿") ? text.substring(1) : text;
    }

    /** 粗略统计词数（中英文混排按空白 + 字符数折算，只用于告警） */
    private static int countWords(String body) {
        int bySpace = body.isBlank() ? 0 : body.split("\\s+").length;
        int cjk = (int) body.codePoints()
                .filter(cp -> cp >= 0x4E00 && cp <= 0x9FFF)
                .count() / 2;
        return bySpace + cjk;
    }
}
