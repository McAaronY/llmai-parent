# llmai-parent

> AGENT + BOT + BLOG + Bot 多模块 Java 项目，基于 Spring Boot 4.1 + JDK 21 + MyBatis-Plus + MCP

## 快速开始

```bash
# 1. 安装依赖 + 编译
mvn -pl app -am compile

# 2. 启动（dev 环境用本地 docker-compose MySQL/Redis）
mvn -pl app spring-boot:run

# 3. 访问 Swagger
open http://localhost:8081/swagger-ui.html
```

## 模块结构

```
llmai-parent/
├── llmai-annotation    # 自定义注解（@Agent / @AgentTool）
├── llmai-common        # 公共：JWT / DB / Web 响应规范
├── llmai-auth          # 第三方授权（GitHub/Gitee OAuth2）
├── llmai-bot           # Telegram Bot 集成
├── llmai-git           # Git 操作（JGit）
├── llmai-file          # 文件管理
├── llmai-agent         # ⭐ AI 业务栈：Agent 编排、LLM 客户端、MCP 集成
├── llmai-rag           # ⭐ 向量 RAG：Qdrant 检索 + 知识库管理 + 对接 Agent
└── app                 # ⭐ 启动入口 + Web 层（Controller / 配置）
```

## 文档索引

| 文档 | 说明 |
|---|---|
| [AGENTS.md](./AGENTS.md) | **项目开发规范**（强制阅读）：响应规范、安全配置、Swagger 分组等 |
| [docs/archive/tech-eval-draft.md](./docs/archive/tech-eval-draft.md) | 技术架构与依赖选型 |
| [docs/modules/llmai-agent.md](./docs/modules/llmai-agent.md) | llmai-agent 模块设计 |
| [docs/modules/llmai-skills.md](./docs/modules/llmai-skills.md) | Skills（技能）模块：三层渐进式披露与配置 |
| [docs/modules/llmai-rag.md](./docs/modules/llmai-rag.md) | **🆕 向量 RAG**：Qdrant 知识库、切片/向量化、Agent 自动注入与 knowledgeSearch 工具 |
| [docs/frontend/RAG_KNOWLEDGE_BASE_REQUIREMENT.md](./docs/frontend/RAG_KNOWLEDGE_BASE_REQUIREMENT.md) | **🆕 知识库（RAG）前端开发需求**：检索、知识库与文档管理接口 |
| [docs/design/LLM_Memory.md](./docs/design/LLM_Memory.md) | 记忆系统（滑动窗口历史 + 语义记忆）设计 |
| [docs/changelog/LLM_PROMPT_TOOL_CACHE_LOG.md](./docs/changelog/LLM_PROMPT_TOOL_CACHE_LOG.md) | 提示词瘦身 / functionCall 缓存 / 日志全量（含配置与排障速查） |
| [docs/design/AGENT_RUNTIME_DESIGN.md](./docs/design/AGENT_RUNTIME_DESIGN.md) | **🆕 Agent 运行模型**：ToolOutcome(错误/不可重试) + 批内终止收尾 + 异常一律给人话（参考 pi agent-core） |
| [docs/troubleshooting/TROUBLESHOOTING_AGENT_LOOP_ROUTING.md](./docs/troubleshooting/TROUBLESHOOTING_AGENT_LOOP_ROUTING.md) | **🆕 排障：多轮循环 / JSON 解析失败 / 选错 Agent 的 6 条根因与修复** |
| [docs/troubleshooting/TROUBLESHOOTING_INTENT_ROUTER_JSON.md](./docs/troubleshooting/TROUBLESHOOTING_INTENT_ROUTER_JSON.md) | **🆕 事故复盘：写博客没命中 blogAgent**（路由模型答题而不是分类 → 降级），含修复与预防清单 |
| [docs/changelog/HTTP_TOOL_AND_BLOG_AGENT.md](./docs/changelog/HTTP_TOOL_AND_BLOG_AGENT.md) | **🆕 HTTP functionCall 安全加固** 与 **只靠配置新增 Agent（blogAgent 博客写作助手）** |
| [docs/frontend/BLOG_AGENT_REQUIREMENT.md](./docs/frontend/BLOG_AGENT_REQUIREMENT.md) | **🆕 博客写作 Agent 前端开发需求**（渲染、续写、标题/摘要/标签提取） |
| [docs/modules/llmai-bot.md](./docs/modules/llmai-bot.md) | llmai-bot 模块设计 |
| [docs/deploy/DEPLOY.md](./docs/deploy/DEPLOY.md) | 部署指南 |
| [docs/deploy/DEPENDENCY_VULNERABILITY_CHECK.md](./docs/deploy/DEPENDENCY_VULNERABILITY_CHECK.md) | **🆕 依赖漏洞检查**：OWASP Dependency-Check 用法与 IDEA 漏洞标记核对 |
| [docs/troubleshooting/TROUBLESHOOTING_BUILD_ERRORS.md](./docs/troubleshooting/TROUBLESHOOTING_BUILD_ERRORS.md) | 编译错误排查 |
| [docs/mcp/MCP_ARCHITECTURE.md](./docs/mcp/MCP_ARCHITECTURE.md) | **🆕 MCP 架构图与数据流向** |
| [docs/mcp/README_MCP.md](./docs/mcp/README_MCP.md) | **🆕 MCP 接入指南**（3 分钟上手 + 配置 + 调优 + FAQ）|

## MCP 接入速览

本项目支持 **Model Context Protocol (MCP)** 接入，让 Agent 能调用外部工具服务（行情、地图、文件等）。已内置支持：
- fuyao-a-share（A 股行情）
- fuyao-a-share-index（指数行情）
- fuyao-fund（基金净值）
- fuyao-meta（市场概况）

**3 分钟接入**：
```bash
export FUYAO_API_KEY=<你的 fuyao key>
mvn -pl app spring-boot:run
```

详见 [docs/mcp/README_MCP.md](./docs/mcp/README_MCP.md)。

## 开发规范

> **必读 [AGENTS.md](./AGENTS.md)** —— 接口响应结构、安全配置、Swagger 分组等强制规范。

核心要点：
1. 所有 HTTP 接口返回 `Result<T>`（`code` / `message` / `data` 三段式）
2. 业务错误 HTTP 状态恒为 200，错误码由 `code` 字段表达
3. 业务异常抛 `BusinessException`，由 `GlobalExceptionHandler` 统一处理
4. 不要在 Controller 里 `try/catch` 后手动 `return Resp.err(...)`

## License

Internal use only.
