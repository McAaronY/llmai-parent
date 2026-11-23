package com.yangyun.llmai.ai.skill;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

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
 *     max-prompt-chars: 1000         # 第 1 层技能目录提示词上限（超出自动压缩）
 *     catalog-desc-max-chars: 120    # 目录里每条描述最多多少字
 *     max-resource-chars: 10000      # read_skill_file 单次返回上限
 *     enforce-allowed-tools: false   # true = 按 auto-load 技能的 allowed-tools 收敛工具集
 * </pre>
 */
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
   * 扫描深度：SKILL.md 相对根目录的最大路径深度。 {@code root/skill/SKILL.md} 深度为 2，{@code root/group/skill/SKILL.md}
   * 为 3。
   */
  private int maxScanDepth = 3;

  /** 最多加载多少个技能（防止误配大目录） */
  private int maxSkills = 200;

  /** SKILL.md 正文注入上限（字符） */
  private int maxBodyChars = 20000;

  /**
   * 技能目录提示词（注入 system 的第 1 层：说明 + 技能清单/使用规则）最大字符数。
   *
   * <p>默认 1000：目录层只负责“告诉模型有哪些技能、什么时候用”，写长了会挤占 Agent 自身提示词。超出上限时按「去 location → 压描述 → 少列技能」逐级压缩。
   *
   * <p>不包含 {@code auto-load} 技能的正文：那是第 2 层内容，由 {@code max-body-chars} 管。
   */
  private int maxPromptChars = 1000;

  /** 目录里每条技能描述最多保留多少字符（压缩时的第一档，<=0 表示不截断） */
  private int catalogDescMaxChars = 120;

  /** read_skill_file 单次返回上限（字符） */
  private int maxResourceChars = 10000;

  /** 允许被 read_skill_file 读取的附属文件后缀（小写，含点）。 只放开文本类文件，二进制资源不回传给大模型。 */
  private List<String> resourceExtensions =
      new ArrayList<>(
          List.of(
              ".md", ".txt", ".json", ".yaml", ".yml", ".csv", ".toml", ".ini", ".xml", ".html",
              ".sql", ".py", ".js", ".ts", ".sh", ".java", ".go"));

  /**
   * 是否按 auto-load 技能声明的 {@code allowed-tools} 收敛该 Agent 本轮可用工具。 默认关闭：该开关会把 Agent 的其他工具一起裁掉，只在技能专属
   * Agent 上开启。
   */
  private boolean enforceAllowedTools = false;

  /** 技能缓存开关 */
  private boolean cacheEnabled = true;

  /** 缓存 TTL（分钟） */
  private int cacheTtlMinutes = 60;

  /** 缓存最大条目数 */
  private int cacheMaxEntries = 500;

  // ==================== 手动 getter/setter（替代 Lombok @Getter/@Setter） ====================

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public SkillExposeMode getExposeMode() {
    return exposeMode;
  }

  public void setExposeMode(SkillExposeMode exposeMode) {
    this.exposeMode = exposeMode;
  }

  public List<String> getAgents() {
    return agents;
  }

  public void setAgents(List<String> agents) {
    this.agents = agents;
  }

  public int getMaxPromptChars() {
    return maxPromptChars;
  }

  public void setMaxPromptChars(int maxPromptChars) {
    this.maxPromptChars = maxPromptChars;
  }

  public int getMaxBodyChars() {
    return maxBodyChars;
  }

  public void setMaxBodyChars(int maxBodyChars) {
    this.maxBodyChars = maxBodyChars;
  }

  public boolean isIncludeLocation() {
    return includeLocation;
  }

  public void setIncludeLocation(boolean includeLocation) {
    this.includeLocation = includeLocation;
  }

  public int getCatalogDescMaxChars() {
    return catalogDescMaxChars;
  }

  public void setCatalogDescMaxChars(int catalogDescMaxChars) {
    this.catalogDescMaxChars = catalogDescMaxChars;
  }

  public boolean isAutoLoad() {
    return autoLoad != null && !autoLoad.isEmpty();
  }

  public void setAutoLoad(List<String> autoLoad) {
    this.autoLoad = autoLoad;
  }

  public List<String> getAutoLoad() {
    return autoLoad;
  }

  public int getMaxSkills() {
    return maxSkills;
  }

  public void setMaxSkills(int maxSkills) {
    this.maxSkills = maxSkills;
  }

  public List<String> getRoots() {
    return roots;
  }

  public void setRoots(List<String> roots) {
    this.roots = roots;
  }

  public int getMaxScanDepth() {
    return maxScanDepth;
  }

  public void setMaxScanDepth(int maxScanDepth) {
    this.maxScanDepth = maxScanDepth;
  }

  public String getClasspathLocation() {
    return classpathLocation;
  }

  public void setClasspathLocation(String classpathLocation) {
    this.classpathLocation = classpathLocation;
  }

  public List<String> getExcludeSkills() {
    return excludeSkills;
  }

  public void setExcludeSkills(List<String> excludeSkills) {
    this.excludeSkills = excludeSkills;
  }

  public boolean isCacheEnabled() {
    return cacheEnabled;
  }

  public void setCacheEnabled(boolean cacheEnabled) {
    this.cacheEnabled = cacheEnabled;
  }

  public int getCacheTtlMinutes() {
    return cacheTtlMinutes;
  }

  public void setCacheTtlMinutes(int cacheTtlMinutes) {
    this.cacheTtlMinutes = cacheTtlMinutes;
  }

  public int getCacheMaxEntries() {
    return cacheMaxEntries;
  }

  public void setCacheMaxEntries(int cacheMaxEntries) {
    this.cacheMaxEntries = cacheMaxEntries;
  }

  public boolean isEnforceAllowedTools() {
    return enforceAllowedTools;
  }

  public void setEnforceAllowedTools(boolean enforceAllowedTools) {
    this.enforceAllowedTools = enforceAllowedTools;
  }

  public int getMaxResourceChars() {
    return maxResourceChars;
  }

  public void setMaxResourceChars(int maxResourceChars) {
    this.maxResourceChars = maxResourceChars;
  }

  public List<String> getResourceExtensions() {
    return resourceExtensions;
  }

  public void setResourceExtensions(List<String> resourceExtensions) {
    this.resourceExtensions = resourceExtensions;
  }
}
