# 文档索引

> 最后更新：2026-08-26
> 约定：**按文档性质分目录，不按文件名分**。新增文档前先看 §二，找对应性质放进去；
> 找不到对应性质的，才考虑开新目录，并在本文件登记。

根目录只允许存在本文件 `README.md`。其余 `.md` 一律归属到下面 11 个目录之一。

---

## 一、目录地图

| 目录 | 放什么 | 一句话判据 |
|---|---|---|
| [`../AGENTS.md`](../AGENTS.md) | 开发规范 | **强制阅读**，不属于 docs，但优先级高于本目录任何文档 |
| [`migration/`](./migration/) | 迁移来源的需求规格 | 描述"要做成什么"，而非"已经做成什么" |
| [`design/`](./design/) | 设计与方案 | 解释"为什么这样设计"，含备选方案与否决理由 |
| [`design/bpmn-examples/`](./design/bpmn-examples/) | 可直接部署的 BPMN 样例 | 要一张**能显示连线、能跑通**的流程文件时来这拿 |
| [`modules/`](./modules/) | 按 Maven 模块划分的实现说明 | 一个模块一份，讲清该类/该包的职责边界 |
| [`frontend/`](./frontend/) | 给前端的契约与需求 | 读者是前端工程师；后端看它是为了不改坏契约 |
| [`mcp/`](./mcp/) | MCP 接入专题 | 与外部工具服务（fuyao 等）对接相关 |
| [`database/`](./database/) | 库表结构与 Redis 使用 | 数据放在哪、长什么样、谁会读写 |
| [`deploy/`](./deploy/) | 部署与运维 | 怎么把 jar 跑起来、怎么回滚 |
| [`troubleshooting/`](./troubleshooting/) | 已发生故障的复盘 | 已经踩过的坑 + 根因 + 预防措施 |
| [`changelog/`](./changelog/) | 变更记录 | 某次改动做了什么、影响面多大 |
| [`archive/`](./archive/) | 过时但不想删的 | **内容不可信**，仅作历史留痕 |
| [`review/`](./review/) | 待评审的提案与计划 | **尚未生效**，需要人签字才执行 |

> 后三个目录（`archive` / `review`）的文档**不要照着做**。
> `archive` 是过时的，`review` 是还没批准的。

---

## 二、新增文档该怎么放（判定顺序：从上往下，命中即停）

1. **是不是规范/约定类，且违反会退回 PR 的问题？** → 放根目录 `AGENTS.md`
   （如接口响应三段式、Swagger 分组规则）
2. **是不是从别的系统迁过来的功能规格？** → `migration/`
3. **是不是"我提个方案，还没定"？** → `review/`
4. **是不是已经发生的故障复盘？** → `troubleshooting/`
5. **是不是某次已合入的改动说明？** → `changelog/`
6. **是不是给前端的接口契约/开发需求？** → `frontend/`
7. **是不是讲表结构、索引、Redis key、TTL？** → `database/`
8. **是不是讲打包、部署、回滚、环境变量？** → `deploy/`
9. **是不是可直接导入的流程文件（.bpmn 样例/模板）？** → `design/bpmn-examples/`
10. **是不是讲某个 Maven 模块内部怎么实现？** → `modules/`
11. **是不是跨模块的架构设计/技术选型推演？** → `design/`
12. 以上都不是 → 说明分类体系缺了一类，**先在本文件补规则**，再建目录

**不要**因为"这个文件不知道放哪"就丢进根目录。根目录是入口，不是停车场。

---

## 三、各目录内容

### `../AGENTS.md` — 开发规范（强制）

接口响应统一三段式 `{code, message, data}`、`Resp` 工厂方法用法、
禁止事项（安装系统外软件、读无关目录、上传敏感数据）、task.md 记录要求。
**改代码前必读。**

### `migration/` — 迁移需求（2 份）

| 文档 | 内容 |
|---|---|
| `GO_TO_JAVA_MIGRATION_SPEC.md` | Go（Gin）单体后端全量功能规格，作为迁移至 Java 的唯一需求依据 |
| `requirements.md` | my-world 后台开发文档 v0.1（设计稿）：总体架构、统一 API 规范、权限模型、数据模型 |

> 这两份是**需求来源**。与实现冲突时，以实现为准并回头修文档，不要反过来照文档改坏能跑的代码。

### `design/` — 设计（3 份）

| 文档 | 内容 |
|---|---|
| `agent-design-from-learn-claude-code.md` | 基于 learn-claude-code 的 Agent 开发流程整理，本项目 Agent 设计的蓝图（36.6 KB，权重最高） |
| `AGENT_RUNTIME_DESIGN.md` | Agent 运行模型：`ToolOutcome`（错误/不可重试）+ 批内终止收尾，参考 pi agent-core |
| `LLM_Memory.md` | 记忆系统：滑动窗口 + 语义记忆、累计需求、存储抽象、查询接口 |
| `PROCESS_BUSINESS_BINDING.md` | 流程与业务绑定：流程 key ↔ 业务类型、单据ID变量、动态办理人、节点级变量名 |
| `bpmn-examples/` | 可直接部署的 BPMN 样例（含完整 BPMNEdge 连线坐标），见其 `README.md` |

### `modules/` — 模块实现（6 份）

| 文档 | 对应模块 |
|---|---|
| `llmai-agent.md` | `llmai-agent` — 意图识别、Agent 建造、functionCall 工厂、技能加载、工具调用 |
| `llmai-bot.md` | `llmai-bot` — 热数据迁移 Redis、禁言与私聊、内置游戏 |
| `llmai-mes.md` | `llmai-mes` — 生产计划/工单/质量检验三个子模块、状态机、接口清单与已知约束 |
| `llmai-oa.md` | `llmai-oa` — 公告/考勤/请假三个子模块、状态机、接口清单与已知约束 |
| `llmai-rbac.md` | `llmai-rbac` — 多角色/角色分组/用户授权/API 权限点、方案 A 鉴权模型与约束 |
| `llmai-skills.md` | `llmai-agent/.../skill/` — Agent Skills 协议、三层渐进式披露、暴露模式 |

### `review/` — 待评审提案

| 文档 | 内容 |
|---|---|
| `REMOVAL_PLAN.md` | 代码裁剪计划：按四条独立证据交叉验证死代码，证据不足者一律保留 |
| `OA_TECH_DEBT.md` | OA 模块遗留问题清单（D1–D10）：唯一索引缺失、工时硬编码、越权审批、缺勤判定缺口等，逐条给出方案与判定标准 |

> 本目录文档均为**未执行**的方案。`OA_TECH_DEBT.md` 中 D10（鉴权）与 D4（审批人）
> 涉及破坏性接口变更，执行前需与前端对齐版本。

### `frontend/` — 前端契约（11 份）

| 文档 | 内容 |
|---|---|
| `FRONTEND_AGENT_API.md` | **主契约**：完整 REST 定义与交互流程（40.8 KB） |
| `AI_CHAT_API_V2.md` | 对话接口 v2：subAgent 数组 + calls 明细的响应结构 |
| `BLOG_AGENT_REQUIREMENT.md` | 博客写作 Agent 前端需求 |
| `IMAGE_GENERATION_REQUIREMENT.md` | 图片生成前端需求 |
| `CHAT_HISTORY_USER_BINDING_REQUIREMENT.md` | 聊天历史与用户绑定需求 |
| `AI_CHAT_FILE_UPLOAD_AND_LLM_PROVIDER_ADMIN_REQUIREMENT.md` | 文件上传 + LLM 供应商管理需求 |
| `FRONTEND_AI_CHAT_FILE_AND_LLM_ADMIN_GUIDE.md` | 上述需求的联调指南 |
| `OA_MES_FRONTEND_INTEGRATION.md` | **OA/MES 前端对接主文档**：字段定义、状态机、校验规则、已知缺陷与规避 |
| `OA_MES_Flowable_API_Requirement.md` | OA/MES 工作流需求（含已下线的 Flowable 章节，接口清单以主文档为准）|
| `OA_MES_Flowable_API_Guide.md` | OA/MES 工作流联调指南 |
| `RBAC_API_REQUIREMENT.md` | RBAC 多角色权限：角色分组/角色/用户授权/API 权限点接口与全局测试指引 |

### `mcp/` — MCP 专题（5 份）

| 文档 | 阅读顺序 |
|---|---|
| `MCP_ARCHITECTURE.md` | ① 先看架构：组件关系与数据流向 |
| `README_MCP.md` | ② 再看部署：从零接入 + 调优 + FAQ |
| `MCP_INTEGRATION_GUIDE.md` | ③ 接新 server 时看：如何对接任意标准 MCP server |
| `MCP_TROUBLESHOOTING.md` | ④ 出问题看：fuyao 接入 6 个坑的现象/根因/教训 |
| `VIDEO_AGENT_GUIDE.md` | ⑤ 剪视频看：videoAgent + shotcut-mcp 使用指南（话术/工具/排错） |

### `database/` — 数据（3 份）

| 文档 | 内容 |
|---|---|
| `Schema.md` | 15 张表逐字段含义、索引归属、建表机制缺陷与改表流程 |
| `Redis.md` | 4 个使用点的 key 格式、TTL、序列化器、淘汰策略建议 |
| `add_table_comments.sql` | 给 MySQL 表/字段批量加 `COMMENT` 的脚本 |

### `deploy/` — 部署（2 份 + 脚本）

| 文档 | 内容 |
|---|---|
| `DEPLOY.md` | 打包（含 fat jar 校验）、裸机 systemd 部署、Docker 部署、验证与回滚、常见问题 |
| `DEPLOY_FUNCTIONGRAPH.md` | 华为云 FunctionGraph 容器镜像部署（华南-广州）：配置打包、构建推送、函数配置、踩坑全记录 |

> 部署脚本在仓库根的 `deploy/` 目录（与本 `docs/deploy/` 不同层级），详见其 `README.md`。
> 特此说明以免混淆：**`docs/deploy/` 放文档，`deploy/` 放脚本。**

（原文此处 `tech-eval/` 子目录为占位，未放内容。）

### `troubleshooting/` — 故障复盘（4 份）

| 文档 | 报障症状（从这找） |
|---|---|
| `TROUBLESHOOTING_BUILD_ERRORS.md` | 编译失败、启动失败（`PasswordEncoder` Bean 缺失）、`package` 阶段测试失败 |
| `TROUBLESHOOTING_AGENT_LOOP_ROUTING.md` | 多轮才答上来、JSON 解析失败、选错 Agent |
| `TROUBLESHOOTING_INTENT_ROUTER_JSON.md` | 让写博客却写到了别处、`blogAgent` 未命中 |
| `TROUBLESHOOTING_WEATHER_TOOL_LOOP.md` | 天气查询反复迭代、地名歧义 |

### `changelog/` — 变更记录（2 份）

| 文档 | 记录内容 |
|---|---|
| `HTTP_TOOL_AND_BLOG_AGENT.md` | HTTP functionCall 安全加固 + 只靠配置新增 Agent（blogAgent） |
| `LLM_PROMPT_TOOL_CACHE_LOG.md` | 提示词瘦身 / functionCall 缓存 / 日志全量，含配置与速查 |

### `archive/` — 过时存档（1 份）

| 文档 | 为什么过时 |
|---|---|
| `tech-eval-draft.md` | 原 `devolper.md`。技术栈表写 **JDK 17**，实际是 **JDK 21**（根 pom `maven.compiler.source=21`）；且内容为选型前草稿，已被 `pom.xml` 实际配置取代 |

> 保留原因：它承载"为什么选 OSHI 7.6.0 / 1C1G 能不能跑"这类早期推演，有考古价值。
> **引用其技术结论前必须先核对 `pom.xml` 实际值。**

---

## 四、本次整理做了什么

1. **补文档（根目录 → 分类目录）**：31 个 `.md` 从 `docs/` 平铺收敛到 11 个目录，
   根目录只剩本索引。判定依据是文档内容性质，不是文件名前缀。
2. **修断链**：MCP 四件套、`AGENT_RUNTIME_DESIGN` ↔ `TROUBLESHOOTING_AGENT_LOOP_ROUTING`
   之间的 5 处相对链接随文件移动而断，已改为 `../xxx/` 形式。
3. **同步全仓引用**：`README.md` 文档索引表、`application*.yml` 注释、
   `pom.xml` 注释、`MemoryController` 与 4 个测试类的 Javadoc 中，共 20 余处
   `docs/xxx.md` 旧路径已改为新路径。
4. **删除** `text.md`（微博热点 Top 10 的 AI 回答截图，无标题、无引用、非项目文档），
   连同 `DOCUMENTATION_SUMMARY.md` 中两行登记一并移除。
5. **改名** `devolper.md` → `archive/tech-eval-draft.md`（原名拼写错误，
   `devolper` 不是 `developer`；且内容已过时，靠 `archive/` 归位 + 文件名表达状态）。

---

## 五、维护约定

- **移动任何文档，必须在同一次提交里改完所有引用它的链接。**
  `docs/` 下的断链不会让构建失败，只会让人读到 404，属于静默腐烂。
- 提交前跑一次断链自检（在仓库根目录）：

  ```bash
  for f in $(find docs -name '*.md'); do
    d=$(dirname "$f")
    grep -oE '\]\(\.?/?[A-Za-z0-9_.-]+\.md\)' "$f" | sed 's/](//;s/)//' |
    while read -r l; do [ -f "$d/$l" ] || echo "断链: $f -> $l"; done
  done
  ```

- 目录满了（单个目录超过 ~15 份）再拆子目录，不要提前为 3 份文档建两级分类。
