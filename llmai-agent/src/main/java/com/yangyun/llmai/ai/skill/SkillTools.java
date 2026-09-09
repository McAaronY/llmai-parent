package com.yangyun.llmai.ai.skill;

import java.util.List;
import java.util.Set;

/**
 * 技能相关工具的常量与入参 Schema（OpenAI function calling 格式）。
 *
 * <p>三个工具名：</p>
 * <ul>
 *   <li>{@link #LOAD_SKILL} —— 官方渐进式披露第 2 层：按技能名取 SKILL.md 正文</li>
 *   <li>{@link #READ_SKILL_FILE} —— 第 3 层：读技能目录内的 scripts/references/assets 文件</li>
 *   <li>{@link #SKILL_FUNCTION_PREFIX} —— {@code TOOL_PER_SKILL} 模式下每个技能一个 function，
 *       名字为 {@code skill__<技能名>}</li>
 * </ul>
 */
public final class SkillTools {

    public static final String LOAD_SKILL = "load_skill";
    public static final String READ_SKILL_FILE = "read_skill_file";
    public static final String SKILL_FUNCTION_PREFIX = "skill__";

    /** 核心工具（不含每技能一个 function 的动态名字） */
    public static final Set<String> CORE_TOOL_NAMES = Set.of(LOAD_SKILL, READ_SKILL_FILE);

    private static final String LOAD_SKILL_DESCRIPTION =
            "加载某个技能（Skill）的完整操作说明。当用户请求与 <available_skills> 中某个技能的描述匹配时，"
                    + "必须先调用本工具取回该技能 SKILL.md 的正文，再严格按照正文里的步骤执行；"
                    + "禁止在没有取回正文的情况下凭描述猜测做法。";

    private static final String LOAD_SKILL_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "name": {
                  "type": "string",
                  "description": "技能名称，取自 <available_skills> 里的 <name>，例如 pdf-processing"
                }
              },
              "required": ["name"]
            }
            """;

    private static final String READ_SKILL_FILE_DESCRIPTION =
            "读取技能目录内的附属文件（references/ 参考文档、scripts/ 脚本、assets/ 模板等）。"
                    + "只有当 load_skill 返回的说明里引用了某个文件时才需要调用，path 为技能目录内的相对路径。";

    private static final String READ_SKILL_FILE_SCHEMA = """
            {
              "type": "object",
              "properties": {
                "name": {
                  "type": "string",
                  "description": "技能名称"
                },
                "path": {
                  "type": "string",
                  "description": "技能目录内的相对路径，例如 references/checklist.md"
                }
              },
              "required": ["name", "path"]
            }
            """;

    private static final String EMPTY_OBJECT_SCHEMA = """
            {"type": "object", "properties": {}}
            """;

    private SkillTools() {
    }

    public static String loadSkillDescription() {
        return LOAD_SKILL_DESCRIPTION;
    }

    public static String loadSkillSchema() {
        return LOAD_SKILL_SCHEMA;
    }

    public static String readSkillFileDescription() {
        return READ_SKILL_FILE_DESCRIPTION;
    }

    public static String readSkillFileSchema() {
        return READ_SKILL_FILE_SCHEMA;
    }

    /** TOOL_PER_SKILL 模式下的 function 名 */
    public static String functionNameOf(Skill skill) {
        return SKILL_FUNCTION_PREFIX + skill.name().replace('-', '_');
    }

    /** 由 function 名反推技能名（不是技能 function 时返回 null） */
    public static String skillNameOfFunction(String functionName) {
        if (functionName == null || !functionName.startsWith(SKILL_FUNCTION_PREFIX)) {
            return null;
        }
        return functionName.substring(SKILL_FUNCTION_PREFIX.length()).replace('_', '-');
    }

    public static String perSkillDescription(Skill skill) {
        return "调用技能「" + skill.name() + "」获取其完整操作说明。"
                + "技能用途：" + skill.description();
    }

    public static String perSkillSchema() {
        return EMPTY_OBJECT_SCHEMA;
    }

    /** 是否技能体系注册出来的工具（核心两个 + 每技能 function） */
    public static boolean isSkillTool(String toolName) {
        return toolName != null
                && (CORE_TOOL_NAMES.contains(toolName) || toolName.startsWith(SKILL_FUNCTION_PREFIX));
    }

    /** 技能工具的展示顺序（列目录时保持稳定） */
    public static List<String> coreOrder() {
        return List.of(LOAD_SKILL, READ_SKILL_FILE);
    }
}
