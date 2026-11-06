# 项目文档整理摘要

本文档对 `llmai-parent` 项目中的所有文档进行分类整理，便于快速查阅和理解项目结构、功能模块以及使用说明。

## 目录

1. [项目总览](#项目总览)
2. [核心功能模块文档](#核心功能模块文档)
3. [架构与设计文档](#架构与设计文档)
4. [部署与运维文档](#部署与运维文档)
5. [技术对接与集成文档](#技术对接与集成文档)
6. [故障排查与性能调优文档](#故障排查与性能调优文档)
7. [其他辅助文档](#其他辅助文档)

---

## 项目总览

| 文档 | 位置 | 内容概述 |
|------|------|----------|
| **AGENTS.md** | 项目根目录 | PI Agent 开发指南和规范，包含代码质量、任务执行、文档规范等约定。 |
| **GO_TO_JAVA_MIGRATION_SPEC.md** | docs/migration/ | 描述从 Go（Gin）单体后端迁移至 Java（Spring Boot）的功能规格书，详细列出源文件职责、技术栈映射、环境变量、数据库设计、全局横切机制、模块实现等。 |
| **requirements.md** | docs/migration/ | 描述 “my-world” 后台开发文档（前端为 Next.js + Tailwind），包括项目概述、总体架构、API 规范、权限模型、数据模型、各模块 API 设计、非功能需求、环境变量、开发里程碑。 |

---

## 核心功能模块文档

| 文档 | 位置 | 功能模块 | 内容概述 |
|------|------|----------|----------|
| **llmai-agent.md** | docs/modules/ | llmai-agent（智能体核心） | 描述意图识别 Agent、建造者模式创建 Agent、functionCall 工厂、Agent 技能（Skills）加载、记忆系统（滑动窗口 + 语义记忆）、工具调用、Agent 注册等。 |
| **llmai-bot.md** | docs/ | llmai-bot（Telegram Bot） | v2 优化版：热数据迁移至 Redis、禁言与私聊、内置游戏、AI 管家、Bot 后台管理。包含模块结构、Webhook 消息处理流水线、Redis Key 设计、双写与对账、降级策略、日志埋点、配置、测试指南等。 |
| **llmai-skills.md** | docs/modules/ | llmai-skills（技能系统） | 基于 Anthropic Agent Skills 协议的技能加载机制：SKILL.md 前置元数据、渐进式披露（目录/正文/附件）、工具暴露模式（catalog / tool-per-skill / both）、frontmatter 字段、配置、运行期接入点、权限边界、管理接口、类清单、测试。 |
| **MCP_ARCHITECTURE.md** | docs/ | Model Context Protocol（MCP） | 描述项目接入 MCP 后的整体架构与数据流向，包含总览图、核心组件（McpClientManager、ToolFactory、FinanceAgentBootstrap、AgentRegistry 改造）、数据流向示例、配置层级、安全与权限、可观测性指标、扩展指南等。 |
| **MCP_INTEGRATION_GUIDE.md** | docs/mcp/ | MCP 对接指南 | 说明如何将任意标准 MCP server 对接到本项目：TL;DR 配置示例、支持的协议版本、鉴权方式、工具 Agent 授权、性能与超时、底层实现调优点、常见错误对照表、扩展说明、参考链接、FAQ。 |
| **MCP_TROUBLESHOOTING.md** | docs/mcp/ | MCP 接入排错手册 | 记录接入 fuyao MCP 服务时遇到的 6 个错误及其现象、排查路径、根因、教训，包含 Spring 构造器自动注入失败、选错 transport、HTTP+SSE 传输问题、endpoint 为空、SDK 默认 endpoint 丢子路径、服务端不支持 SSE 长连接等。 |
| **README_MCP.md** | docs/mcp/ | MCP 接入指南（部署/配置/调优） | 从零部署 + 调优 + 排错的实操手册：快速接入步骤、前置条件、环境变量、启动命令、验证日志、配置参考（全局 MCP 鉴权、servers 列表、Agent 配置、鉴权方式示例）、Swagger 试用、curl 速查、调优指南（连接池、工具集限制、路由示例+RAG、监控告警）、常见问题（FAQ）、性能基准、参考资料。 |
| **LLM_Memory.md** | docs/design/ | LLM 记忆系统 | 描述记忆系统设计：常见办法（滑动窗口、滑动窗口+语义记忆）、优化记忆系统（语义记忆需求、开发需求、需要修改的地方、流程图）。落地实现：SemanticMemory、MemoryRecord、SemanticMemoryService、SemanticMemoryCodec、SemanticMemorySummarizer、MemoryStore 实现（内存/Redis）、关键配置、查询接口（MemoryController）、单元测试与端到端测试说明。 |
| **FRONTEND_AGENT_API.md** | docs/frontend/ | 前端智能体 API | 面向前端工程师的后端 REST 契约与交互流程：智能对话链路、工具执行位置（BACKEND/FRONTEND）、会话机制（FRONTEND 工具触发时的 session 暂存与回喂）、完整 OpenAPI 契约（智能对话、Agent 管理、工具管理、记忆、路由上下文）、端到端交互示例、关键设计要点、前端集成指南（TypeScript 类型、React Hook、浏览器工具注册、UI 中显示 token 消耗）。 |
| **AI_CHAT_FILE_UPLOAD_AND_LLM_PROVIDER_ADMIN_REQUIREMENT.md** | docs/ | AI 文件上传与模型供应商管理 | 描述 `/ai/chat` 文件上传、模型供应商列表、新增 provider、Agent 切换 provider、当前 Agent 使用供应商查询、上下文记忆一致性与测试命令。 |
| **AGENT_RUNTIME_DESIGN.md** | docs/ | Agent 运行模型 | 参考 pi agent-core 做的调整：ToolOutcome(content/error/terminate) 与批内"全部不可重试就掐循环 + 强制收尾回答"、老工具按文案前缀补标记、ModelText 统一处理回复（reasoning 兜底、控制 token 清洗、括号平衡抠 JSON）、异常一律翻译成可读回答 + 备用模型重试 + 超时配置化、路由清单带工具名与 toolHint 校验。含与 pi 的差异表和未做项。 |
| **TROUBLESHOOTING_AGENT_LOOP_ROUTING.md** | docs/ | 循环/解析/路由排障 | 20 次提问 68 次大模型调用的量化分析：意图识别占 31%；6 条根因（routerAgent 额度 512 撞上带思考模型导致"只有思考没正文"、解析失败文案诱导模型换站点绕路、HTML 源码整页回喂、重定向把 body 挂到 GET 上崩溃、超时不重试直接甩异常给用户、路由看不到 Agent 的工具）+ F1~F13 落地状态表。 |
| **TROUBLESHOOTING_INTENT_ROUTER_JSON.md** | docs/ | 意图识别事故复盘 | 2026-09-16「写博客没命中 blogAgent」：路由模型直接替用户把博客写完 → JSON 解析失败 → 整轮降级 chatAgent。含日志时间线、四条根因（缺反指令约束、routerAgent 温度/额度按聊天配、few-shot 互相抢路由、extractJson/异常信息把问题放大成日志噪音）、9 条落地修复（提示词硬约束、催一次格式、清单排序去自身、targetAgent 校验、日志降噪、/ai/chat 支持 agent 直连、语义总结输出预算）与预防清单。 |
| **HTTP_TOOL_AND_BLOG_AGENT.md** | docs/ | HTTP functionCall 与配置化 Agent | 2026-09-16：OkHttpTool 收敛为 httpGet/httpRequest 两个 function 并补齐 SSRF 防护、超时与响应体量闸门、写操作不缓存、失败文案带下一步指令；同时让 Agent 可以「只改配置就新增」（`llm.agents.<key>.system-prompt`），落地示例是博客写作 Agent（blogAgent）。含配置汇总表、排障速查与预防措施。 |
| **frontend/BLOG_AGENT_REQUIREMENT.md** | docs/frontend/ | 博客写作 Agent 前端需求 | POST `/ai/chat` 复用链路、`intents[0].targetAgent == blogAgent` 判定、Markdown/代码块渲染要求、标题-摘要-标签-待补充清单的结构化提取、多轮改稿用 `memorySessionId`、联调自测清单。 |
| **FRONTEND_AI_CHAT_FILE_AND_LLM_ADMIN_GUIDE.md** | docs/ | 前端开发指南 | 面向前端的 POST `/ai/chat` 文本 / 文件上传接口、FormData/fetch/axios 示例、Swagger 文件按钮排查、`memorySessionId` 上下文规则、LLM provider 管理页交互与联调验收清单。 |

---

## 架构与设计文档

| 文档 | 位置 | 内容概述 |
|------|------|----------|
| **MCP_ARCHITECTURE.md** | docs/ | MCP 架构文档（见上表） |
| **GO_TO_JAVA_MIGRATION_SPEC.md** | docs/migration/ | 描述原 Go 项目架构及 Java 迁移映射（见项目总览） |
| **requirements.md** | docs/migration/ | 描述 my-world 后台总体架构、技术选型、统一 API 规范、权限模型、数据模型等（见项目总览） |

---

## 部署与运维文档

| 文档 | 位置 | 内容概述 |
|------|------|----------|
| **DEPLOY.md** | docs/deploy/ | llmai-app 打包部署指南：打包（前置条件、Maven 命令）、部署（裸机/systemd 方式、Docker 方式）、验证与回滚、常见部署问题排查、已修复的打包相关缺陷。 |
| **TROUBLESHOOTING_BUILD_ERRORS.md** | docs/troubleshooting/ | 构建错误排查（未细看，大概是编译、依赖冲突等） |

---

## 技术对接与集成文档

| 文档 | 位置 | 内容概述 |
|------|------|----------|
| **MCP_INTEGRATION_GUIDE.md** | docs/mcp/ | 第三方 MCP 服务对接指南（见上表） |
| **MCP_TROUBLESHOOTING.md** | docs/mcp/ | MCP 接入实战排错手册（见上表） |
| **README_MCP.md** | docs/mcp/ | MCP 接入指南（部署/配置/调优）（见上表） |
| **FRONTEND_AGENT_API.md** | docs/frontend/ | 前端智能体 API（含工具动态 CRUD、Agent 动态 CRUD、记忆、路由上下文） |
| **llmai-skills.md** | docs/modules/ | 技能系统（基于 Agent Skills 协议） |
| **llmai-agent.md** | docs/modules/ | Agent 核心（含 functionCall、MCP 工具注册、技能加载） |

---

## 其他辅助文档

| 文档 | 位置 | 备注 |
|------|------|------|
| **tech-eval-draft.md** | docs/archive/ | 项目技术架构与部署可行性评估草稿（内容较简，JDK 版本描述已过时） |
| **LLM_Memory.md** | docs/design/ | 已在核心功能模块中列出 |

---

## 如何使用本摘要

- 按照上表快速定位感兴趣的功能模块或技术点。
- 每个文档的具体内容请查阅对应路径下的 `.md` 文件。
- 若需要了解整体项目结构，建议先阅读 `AGENTS.md`、`GO_TO_JAVA_MIGRATION_SPEC.md`、`requirements.md` 以及 `MCP_ARCHITECTURE.md`。

---

> **注**：本摘要基于当前已读取的文档内容生成，如有遗漏或更新，请以项目内最新版本的文档为准。