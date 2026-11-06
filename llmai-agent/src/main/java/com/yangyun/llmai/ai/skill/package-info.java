/**
 * 技能（Skills）加载模块 —— 落地官方 Agent Skills 协议（Claude Skills）+ OpenAI function calling 暴露方式。
 *
 * <h2>一个技能长什么样</h2>
 * <pre>
 * skills/
 *   pdf-processing/
 *     SKILL.md            # 必需：YAML frontmatter(name/description/...) + Markdown 正文
 *     references/*.md     # 可选：按需读取的参考文档（第 3 层）
 *     scripts/*.py        # 可选：脚本
 *     assets/*            # 可选：模板/静态资源
 * </pre>
 *
 * <h2>渐进式披露（三层）</h2>
 * <ol>
 *   <li><b>目录</b>：{@link com.yangyun.llmai.ai.skill.Skill#toCatalogXml(boolean)} 生成
 *       {@code <available_skills>}，由 {@link com.yangyun.llmai.ai.skill.SkillService#systemPromptBlock(String)}
 *       作为 system 消息注入（{@code LlmChatClient.buildMessageList}）</li>
 *   <li><b>正文</b>：大模型调用 {@code load_skill(name)} 取回 SKILL.md 正文；
 *       也可以在 frontmatter 写 {@code metadata.auto-load: true} 或配
 *       {@code llm.skills.auto-load} 让正文随目录一起注入</li>
 *   <li><b>附属文件</b>：{@code read_skill_file(name, path)} 按白名单后缀 + 目录内路径读取</li>
 * </ol>
 *
 * <h2>与既有链路的关系</h2>
 * <pre>
 *  SkillBootstrap(@PostConstruct)
 *    ├─ SkillLoader → DirectorySkillSource / ClasspathSkillSource → SkillMarkdownParser
 *    │        └─→ SkillRegistry（技能名 -&gt; Skill）
 *    └─ SkillService.skillToolMetas() → ToolFactory.register(load_skill / read_skill_file / skill__x)
 *
 *  LlmChatClient.runWithToolsResult(agent, ...)
 *    ├─ buildMessageList: system(agentPrompt) + system(技能目录) + 记忆 ...
 *    └─ tools: ToolFactory 现有工具 + SkillService.enrichAgentTools(按 Agent 精确装配)
 * </pre>
 *
 * <p>技能工具的执行完全复用 {@code ToolFactory.invokeAll}，因此日志、异常文案、
 * FRONTEND/BACKEND 语义都与普通 functionCall 保持一致。</p>
 *
 * <h2>配置</h2>
 * <p>见 {@link com.yangyun.llmai.ai.skill.SkillProperties}（{@code llm.skills.*}），
 * 管理接口在 app 模块的 {@code SkillAdminController}（{@code /api/admin/skills/**}）。
 * 设计与排查文档：{@code docs/modules/llmai-skills.md}。</p>
 */
package com.yangyun.llmai.ai.skill;
