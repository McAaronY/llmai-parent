package com.yangyun.llmai.ai.skill;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 技能（Skills）配置，前缀 {@code llm.skills}：
 *
 * <pre>
 * llm:
 *   skills:
 *     enabled: true
 *     roots:                         # 文件系统技能目录（会向下扫描 SKILL.md）
 *       - ./skills
 *     classpath-location: skills     # classpath 技能目录（打 jar 也能扫）；留空关闭
 *     agents: []                     # 空 = 全部 Agent 启用；否则只有列出的 Agent 注入技能
 *     exclude-skills: []             # 全局黑名单（技能名）
 *     auto-load: []                  # 正文直接注入 system 提示词的技能名
 *     expose-mode: catalog           # catalog / tool-per-skill / both
 *     include-location: true
 *     max-scan-depth: 3
 *     max-skills: 200
 *     max-body-chars: 20000          # SKILL.md 正文注入上限，防提示词被撑爆
 *     max-resource-chars: 10000      # read_skill_file 单次返回上限
 *     enforce-allowed-tools: false   # true = 按 auto-load 技能的 allowed-tools 收敛工具集
 * </pre>
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "llm.skills")
public class SkillProperties {

    /** 总开关，false 时不扫描目录、不注入提示词、不注册技能工具 */
    private boolean enabled = true;

    /** 文件系统技能根目录（绝对路径，或相对进程工作目录） */
    private List<String> roots = new ArrayList<>();

    /** classpath 扫描位置（如 {@code skills}）；留空表示不扫描 classpath */
    private String classpathLocation = "skills";

    /** 哪些 Agent 启用技能；空 = 全部 Agent */
    private List<String> agents = new ArrayList<>();

    /** 技能名黑名单，命中即不加载 */
    private List<String> excludeSkills = new ArrayList<>();

    /** 正文直接注入提示词的技能名（不配则由大模型自行 load_skill） */
    private List<String> autoLoad = new ArrayList<>();

    /** 暴露方式：目录（load_skill 工具）/ 每技能一个 function / 两者都要 */
    private SkillExposeMode exposeMode = SkillExposeMode.CATALOG;

    /** 目录里是否输出 <location>（技能文件路径） */
    private boolean includeLocation = true;

    /**
     * 扫描深度：SKILL.md 相对根目录的最大路径深度。
     * {@code root/skill/SKILL.md} 深度为 2，{@code root/group/skill/SKILL.md} 为 3。
     */
    private int maxScanDepth = 3;

    /** 最多加载多少个技能（防止误配大目录） */
    private int maxSkills = 200;

    /** SKILL.md 正文注入上限（字符） */
    private int maxBodyChars = 20000;

    /** read_skill_file 单次返回上限（字符） */
    private int maxResourceChars = 10000;

    /**
     * 允许被 read_skill_file 读取的附属文件后缀（小写，含点）。
     * 只放开文本类文件，二进制资源不回传给大模型。
     */
    private List<String> resourceExtensions = new ArrayList<>(List.of(
            ".md", ".txt", ".json", ".yaml", ".yml", ".csv", ".toml", ".ini",
            ".xml", ".html", ".sql", ".py", ".js", ".ts", ".sh", ".java", ".go"));

    /**
     * 是否按 auto-load 技能声明的 {@code allowed-tools} 收敛该 Agent 本轮可用工具。
     * 默认关闭：该开关会把 Agent 的其他工具一起裁掉，只在技能专属 Agent 上开启。
     */
    private boolean enforceAllowedTools = false;
}
