# Skills（技能）模块设计与使用说明

> 模块位置：`llmai-agent/src/main/java/com/yangyun/llmai/ai/skill/`
> 配置前缀：`llm.skills.*`　管理接口：`/api/admin/skills/**`（需 ADMIN）
> 参考协议：Anthropic **Agent Skills**（`SKILL.md` + YAML frontmatter + 渐进式披露）
> 与 **OpenAI function calling**（`tools` 数组的 `{"type":"function","function":{...}}` 结构）

---

## 1. 为什么需要这个模块

`llmai-agent` 里已有的能力都是"代码/HTTP 注册的工具"（`@AgentTool`、MCP、FRONTEND 工具），
解决的是"**让模型能调用一个动作**"。

技能解决的是另一半问题："**把人的操作规程喂给模型**"——
一份 Markdown 手册（可以带参考文档、脚本、模板），模型在需要时自己读、自己按步骤执行。

两者的区别：

| | functionCall 工具 | MCP 工具 | Skill 技能 |
|---|---|---|---|
| 形态 | 一个可执行函数 | 远端 server 暴露的函数 | 一个目录（SKILL.md + 资源文件） |
| 给模型的是 | 入参 Schema + 调用能力 | 同左 | 操作说明（文本） |
| 谁执行 | 后端 Java | MCP server | **模型按说明自己推理**（可选再调工具） |
| 变更成本 | 改代码/发接口 | 改 server | 改一个 Markdown 文件 |

---

## 2. 官方协议落地：三层渐进式披露

一个技能就是一个目录：

```
skills/
  pdf-processing/
    SKILL.md              # 必需
    references/*.md       # 可选：按需读取的参考文档
    scripts/*             # 可选：脚本
    assets/*              # 可选：模板/静态资源
```

`SKILL.md` 采用官方格式：YAML frontmatter（`---` 包裹）+ Markdown 正文。

| 层级 | 内容 | 什么时候进上下文 | 本项目的实现 |
|---|---|---|---|
| 1 目录 | `name` + `description`（+可选 location） | 每次对话都在 | `SkillService#systemPromptBlock` → `LlmChatClient.buildMessageList` 追加到 system 消息 |
| 2 正文 | SKILL.md 全文 | 模型判定命中该技能时 | 模型调用工具 `load_skill(name)`；或在 frontmatter 写 `metadata.auto-load: true`（配 `llm.skills.auto-load`）让正文直接进提示词 |
| 3 附件 | scripts / references / assets | 正文里引用到具体文件时 | 模型调用工具 `read_skill_file(name, path)` |

注入给模型的目录长这样（仍是 `<available_skills>` 同构，但**不再输出 `<version>`**，
固定文案也压成了一段；整个第 1 层受 `max-prompt-chars` 硬上限约束，默认 1000 字）：

```xml
可使用团队沉淀的“技能（Skills）”，每个技能是一份操作手册。命中某个技能时，先调 load_skill(name) 取回手册再按手册步骤做；手册引用的附属文件用 read_skill_file(name, path) 按需读。同一技能一次对话只加载一次；没有匹配的技能就正常回答，不要为了用技能而用技能。

<available_skills>
<skill>
  <name>pdf-processing</name>
  <description>合并、拆分、填写 PDF 文件。当用户提到 PDF 时使用。</description>
  <location>classpath:skills/pdf-processing/SKILL.md</location>
</skill>
</available_skills>
```

#### 第 1 层提示词预算（`llm.skills.max-prompt-chars`，默认 1000 字）

一个技能都不能漏掉、但提示词不能被技能表撑爆，所以超出预算时按下面顺序自动压缩，
并在日志里打出压缩结果（`INFO`）与最终兜底（`WARN`）：

| 顺序 | 压缩动作 | 为什么先丢它 |
|---|---|---|
| 1 | 去掉 `<location>` | `load_skill` 只需要 `name`，路径对路由没用 |
| 2 | 每条描述压到 `catalog-desc-max-chars`（120），再压到一半，再压到 10 | 描述是“够用即可”的线索 |
| 3 | 从尾部少列技能，并追加“另有 N 个技能未列出，需要时直接 load_skill(name)” | 模型仍然知道可以按名字加载 |

> `auto-load` 技能正文属于第 2 层，不计入该预算（由 `max-body-chars` 管）；
> 若整块仍超预算，会打 WARN 提醒把该技能改回按需加载。
> 预算设成 `0` 表示不限制。

### 两种暴露模式（`llm.skills.expose-mode`）

| 模式 | 说明 |
|---|---|
| `catalog`（默认） | 官方做法：只给目录 + `load_skill` 工具，token 最省 |
| `tool-per-skill` | OpenAI function calling 风格：每个技能注册成一个 function `skill__<name>`，描述即技能描述，调用即返回正文。省一次推理往返，但技能多时 `tools` 数组膨胀 |
| `both` | 目录 + 每技能 function 都发 |

---

## 3. frontmatter 字段

| 字段 | 必需 | 规则 | 落地位置 |
|---|---|---|---|
| `name` | ✅（缺省取目录名） | ≤64 字符；小写字母/数字/单连字符；不以 `-` 开头结尾；与目录名一致（不一致只告警） | `Skill#name` |
| `description` | ✅ | 非空、≤1024 字符，写清"做什么 + 何时用" | 目录第 1 层 |
| `license` | — | 许可证名或 LICENSE 文件引用 | `load_skill` 返回头 |
| `version` | — | 版本号；也可写在 `metadata.version` | `load_skill` 返回头（第 1 层目录不再输出，省 token） |
| `compatibility` | — | 运行环境要求，如 `python>=3.11` | 返回头 |
| `allowed-tools` | — | 空格或逗号分隔字符串、YAML 列表都支持 | 返回头提示；`enforce-allowed-tools: true` 时用于收敛工具集 |
| `metadata` | — | 自由键值表（值统一压成一行字符串） | `Skill#metadata` |
| 未知字段 | — | 忽略 + 告警（协议允许实现方扩展） | 日志 |

**本项目扩展键**（写在 `metadata` 下，官方实现会忽略，不影响互通）：

```yaml
metadata:
  agents: chatAgent,financeAgent   # 只对这些 Agent 可见；空 = 所有 Agent
  auto-load: "true"                # 正文直接进 system 提示词，省掉一次 load_skill
```

---

## 4. 配置

```yaml
llm:
  skills:
    enabled: true                    # 总开关；false 时不扫目录、不注入提示词
    roots:                           # 文件系统技能目录（绝对路径 / ~/xxx）
      - ./skills
    classpath-location: skills       # classpath 扫描位置（打 jar 也能扫）；留空关闭
    agents: []                       # 哪些 Agent 启用技能，空 = 全部
    exclude-skills: []               # 技能名黑名单
    auto-load: []                    # 正文直接注入的技能名（与 frontmatter 的 auto-load 取并集）
    expose-mode: catalog             # catalog / tool-per-skill / both
    include-location: true           # 目录里是否带 <location>
    max-scan-depth: 3                # SKILL.md 相对根目录的最大路径深度
    max-skills: 200
    max-body-chars: 20000            # 正文注入上限
    max-prompt-chars: 1000           # 第 1 层目录提示词上限（0=不限制），见上表
    catalog-desc-max-chars: 120      # 压缩第一档：每条描述最多多少字
    max-resource-chars: 10000        # 附件单次返回上限
    resource-extensions: [".md", ".txt", ...]   # 可读后缀白名单（只放开文本）
    enforce-allowed-tools: false     # 见下文「权限边界」
```

相对路径按进程工作目录解析（本地跑是项目根，部署跑是 `deploy/bin`）。

---

## 5. 运行期接入点（只改了 3 处）

```
LlmChatClient.buildMessageList()
  system(Agent 人设) → system(技能目录/正文) → system(语义记忆) → 历史 → 用户提问

LlmChatClient.runWithToolsResult() / continueToolLoop()
  tools = ToolFactory 既有工具 + SkillService.enrichAgentTools(按 Agent 精确装配)

ToolFactory.invokeAll()
  load_skill / read_skill_file / skill__xxx 都是 sync=true 的 BACKEND 工具，
  handler 直接转调 SkillService.invokeTool(...)  → 完全复用既有工具执行链路与日志
```

`enrichAgentTools` 会**先剔除**所有技能工具再按当前配置追加，因此：
- Agent 显式声明了 `tools`（如 `financeAgent` 只绑 fuyao 工具）也能拿到技能；
- `llm.skills.agents` 没列出的 Agent 一定拿不到技能工具；
- 整个模块关闭时不会动 `tools` 列表（不会误删业务自己注册的同名工具）。

---

## 6. 权限边界（重要）

1. **可见性 = 配置控制**：`llm.skills.agents` 决定哪些 Agent 的提示词里出现技能目录；
   `metadata.agents` 决定单个技能对哪些 Agent 可见。
2. **`allowed-tools` 默认只是提示**：遵循官方协议，它是给模型看的约束。
   把 `enforce-allowed-tools` 打开后，后端会按 **auto-load 技能**声明的 `allowed-tools`
   真正裁掉本轮 `tools`（技能工具自身始终保留）。
   ⚠️ 这会连带裁掉 Agent 的其他业务工具，只建议在"技能专属 Agent"上开启。
3. **文件读取有硬约束**：`read_skill_file` 只接受技能目录内的相对路径，
   绝对路径 / `..` 上跳 / 符号链接跳出目录 / 非白名单后缀一律拒绝，单次最多 512KB。
4. **技能不是沙箱**：技能正文里如果引用了 `ProcessSystem` 这类可执行工具，
   权限仍由该工具自身的 `allowedAgents` 与业务校验决定。给不可信来源的 SKILL.md 请谨慎。
5. **绑定不做跨 Agent 硬隔离**：工具执行层（`ToolFactory`）没有 Agent 上下文，
   因此某个 Agent 若凭猜测调用 `load_skill(别的Agent的技能)`，会拿到正文而不是被拒。
   这是官方协议的既有语义（协议本身无 Agent 概念），按需在网关/提示词层加约束。

---

## 7. 管理接口

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | `/api/admin/skills` | 第 1 层清单（`?agent=chatAgent` 可只看某 Agent 可见的） |
| GET | `/api/admin/skills/{name}` | 详情 + SKILL.md 正文 |
| GET | `/api/admin/skills/{name}/file?path=references/a.md` | 第 3 层附件内容 |
| GET | `/api/admin/skills/prompt?agent=chatAgent` | 预览实际注入的 system 文本 |
| GET | `/api/admin/skills/status` | 来源/数量/告警/失败明细 |
| POST | `/api/admin/skills/reload` | 改完 SKILL.md 热加载（同步工具注册，无需重启） |

响应均为 `{code, message, data}` 三段式。

---

## 8. 新增一个技能（3 步）

1. 在 `app/src/main/resources/skills/`（或 `llm.skills.roots` 指向的目录）下建目录 `<skill-name>/SKILL.md`：

```markdown
---
name: stock-brief
description: 生成 A 股个股一页纸简报。当用户要"某只股票的简报/速览/基本面"时使用。
license: Apache-2.0
metadata:
  version: 1.0.0
  agents: financeAgent
allowed-tools: read_skill_file
---

# 步骤
1. 调用行情工具拿到最新价、涨跌幅、成交额；
2. 按 `references/template.md` 的小节顺序组织内容；
3. 缺数据的字段写"暂无数据"，禁止编造。
```

2. 需要模板就放在同目录 `references/` 下（正文里用相对路径引用）。
3. `POST /api/admin/skills/reload`（或重启），再用 `GET /api/admin/skills/status` 确认加载成功。

---

## 9. 类清单

| 类 | 职责 |
|---|---|
| `Skill` | 技能实体（record），含 frontmatter 字段 + 正文 + 附属文件清单 + 目录 XML 生成 |
| `SkillProperties` | `llm.skills.*` 配置绑定 |
| `SkillExposeMode` | catalog / tool-per-skill / both |
| `SkillMarkdownParser` | SKILL.md 解析 + 官方规则校验（SafeConstructor 解析 YAML） |
| `SkillParseResult` / `SkillLoadReport` | 解析/扫描结果（含告警、失败明细、来源） |
| `SkillLocation` | 屏蔽文件系统与 classpath 的路径差异 |
| `SkillSource`(SPI) / `DirectorySkillSource` / `ClasspathSkillSource` | 技能来源；接数据库/Git 时只需新增实现 |
| `SkillLoader` | 按配置组装来源 → 合并 → 黑名单/去重/上限 |
| `SkillRegistry` | 技能名 → 技能的进程内仓库 + 最近加载概况 |
| `SkillFileReader` | 三层里第 3 层的文件读取（路径越界/后缀/大小三重限制） |
| `SkillTools` | 工具名常量 + OpenAI function 入参 Schema |
| `SkillService` | 运行时门面：目录提示词（含 1000 字预算与逐级压缩）、工具装配、工具执行、reload |
| `SkillBootstrap` | `@PostConstruct` 加载 + 把技能工具注册进 `ToolFactory` |
| `SkillConfig` | `@EnableConfigurationProperties(SkillProperties)` |

---

## 10. 测试

`llmai-agent/src/test/java/com/yangyun/llmai/ai/skill/`

- `SkillMarkdownParserTest` —— 字段解析、官方校验规则、结构错误、CRLF/BOM、未知字段
- `DirectorySkillSourceTest` —— 目录布局（同级/嵌套/根即技能）、附属文件清单、脏目录过滤、脏数据隔离、扫描深度、空文件
- `ClasspathSkillSourceTest` —— jar/classpath 扫描、附件读取、越权路径、空文件
- `SkillServiceTest` —— Agent 可见性、目录提示词（含 1000 字预算与逐级压缩）、auto-load、三种 expose-mode、
  `enrichAgentTools` 幂等与关闭态不误删、`allowed-tools` 收敛、`load_skill`/`read_skill_file` 返回内容
- `SkillBootstrapTest` —— 工具进 `ToolFactory`、走统一执行链路、reload 时工具注册同步收敛

`llmai-agent/src/test/java/com/yangyun/llmai/ai/flow/SkillsPipelineFlowTest.java`
—— 端到端：提问 → 意图识别 → 提示词带目录 → `load_skill` → 正文回喂 → 最终回答（含业务工具共存、关闭态）

测试技能样本：`llmai-agent/src/test/resources/testskills/echo-reader/`。
