# 代码裁剪计划（REMOVAL_PLAN）

> 更新日期：2026-08-26
> 状态：**待评审，未执行任何删除**
> 口径：本计划按「保守」口径产出——**证据不足者一律建议保留**。
> 执行前置：本文件经用户逐条签字后，才允许 `git rm`。

---

## 一、调研方法（可复现，勿用"文件小所以是死代码"这种直觉）

对 `llmai-agent` 的每个可疑包，取四条独立证据交叉验证：

| 编号 | 证据 | 命令 |
|---|---|---|
| E1 | 是否有外部包 import 它 | `rg "com\.yangyun\.llmai\.ai\.<pkg>\." --glob '*.java'` 排除自身目录 |
| E2 | 是否被主启动类显式装配 | 查 `AppApplication` 的 `@Import` / `@ComponentScan` |
| E3 | 是否向 `ToolFactory` 注册了工具 | 查是否含 `@AgentTool` 标注的方法，或是否调用 `registerDynamic` |
| E4 | 是否有配置开关 / 测试 | 查 `@ConditionalOnProperty`、`application*.yml`、`src/test` |

**为什么必须四条都查**：这个项目 `@SpringBootApplication` 带
`scanBasePackages = "com.yangyun"`，会扫到 `llmai-agent` 的所有 `@Component`。
**"没人 import"完全不能证明"不会被加载"**——注解扫描绕开编译期引用。
只看 E1 会得出严重错误结论（本项目历史上已因此误判过一次）。

### 关键事实：`AppApplication` 用 `@Import` 显式装配了 10 个 AutoConfiguration

```java
@SpringBootApplication(scanBasePackages = "com.yangyun")
@Import({
    PermissionAutoConfiguration.class,      // ← 活
    HookAutoConfiguration.class,             // ← 活
    TodoAutoConfiguration.class,             // ← 活
    ContextCompactAutoConfiguration.class,   // ← 活
    SubagentAutoConfiguration.class,         // ← 待定
    TaskAutoConfiguration.class,             // ← 待定
    BackgroundAutoConfiguration.class,       // ← 待定
    CronAutoConfiguration.class,             // ← 待定
    TeamAutoConfiguration.class,             // ← 待定
    GoalAutoConfiguration.class               // ← 活
})
```

**这 10 个类每一个都在容器里。** 注释写着"显式导入所有 AI Agent 模块的自动配置"，
说明整批是同一轮设计意图引入的，`GoalAutoConfiguration` 就在其中且已被 `runtime` 真实调用。

→ **直接推论：删掉任何一个 `@Import` 项，都是一次启动期 / 运行期行为变更，
  不是"清理无用代码"。这不是纯粹的重构，必须单独评估、单独验证。**

---

## 二、分级结论

### A 类：确认不可删（活跃，已在主链路）

| 包 | 关键证据 | 归属 |
|---|---|---|
| `hook` | `client/LlmChatClient` 直接 import `HookRegistry`、`HookContext` | LLM 调用生命周期埋点 |
| `permission` | `LlmChatClient` 直接 import `PermissionService`、`PermissionDecision` | 工具执行前权限校验 |
| `todo` | `LlmChatClient` 直接 import `TodoManager`、`TodoItem` | 多步任务待办 |
| `context` | `@Import` + 被引用 | 上下文压缩 |
| `goal` | `@Import` + `GoalJudge`/`GoalProperties` 已在 git 变更中 | 目标判定 |
| `mcp` | `FinanceAgentBootstrap` 注入 `McpClientManager` + **4 个测试文件** | MCP 服务器接入 |
| `skill` | 31 处引用，`SkillService` 在链路中 | 技能体系 |
| `memory` / `session` / `client` / `config` / `runtime` / `dto` | 核心链路 | 保留 |

**A 类一律不动。** 其中 `hook` / `permission` / `todo` 三个包初看"没人 import"，
实际被 `LlmChatClient`（LLM 调用门面）持有——**删了 LLM 调用直接编译失败**。
这就是 E3 必须做的原因。

---

### B 类：零编译期引用，但仍被 `@Import` 装配 —— **建议保留，不删**

| 包 | 文件数 | 行数 | E1 外部 import | E2 `@Import` | E4 测试 | 判定 |
|---|---|---|---|---|---|---|
| `cron` | 4 | 369 | 仅 `AppApplication` | ✅ `CronAutoConfiguration` | 0 | **保留** |
| `team` | 8 | 1073 | 仅 `AppApplication` | ✅ `TeamAutoConfiguration` | 0 | **保留** |
| `task` | 5 | 426 | 仅 `AppApplication` | ✅ `TaskAutoConfiguration` | 0 | **保留** |
| `background` | 5 | 318 | 仅 `AppApplication` | ✅ `BackgroundAutoConfiguration` | 0 | **保留** |
| `subagent` | 4 | 292 | 仅 `AppApplication` | ✅ `SubagentAutoConfiguration` | 0 | **保留** |

**为什么不删（三条理由，按权重排序）**：

1. **它们是"设计已定、实现待接"的骨架，不是垃圾。**
   这五个包对应 `docs/agent-design-from-learn-claude-code.md` 里的五个核心能力：
   定时任务（`cron`）、多智能体协作（`team`）、任务编排（`task`）、
   后台长任务（`background`）、子代理派生（`subagent`）。
   该文档 36.6 KB，是项目的架构蓝图。删代码 = 删蓝图落地物，文档与代码从此对不上。

2. **它们实现的是**完整**的**抽象，不是空壳。
   每个包都有 `XxxTool implements ToolHandler` + `XxxService/Manager` + `AutoConfiguration`，
   共 2478 行。`TeammateManager` 一个类就 15.8 KB。这类代码的删除成本远高于保留成本
   （保留 = 零；删除 = 未来重写 2478 行 + 重新设计装配）。

3. **删除会破坏一个明确的架构约定。**
   `AppApplication` 的 `@Import` 列表注释是"显式导入所有 AI Agent 模块的自动配置"。
   删掉 5 项后列表残缺，后续维护者读到会当成遗漏而补回，或者反过来怀疑其余 5 项也该删。
   **残缺的"全部"比完整的"部分"更糟。**

**保留的代价（必须如实告知）**：
每次启动会多创建约 5 个 AutoConfiguration 的 Bean（含若干 `@Component` Service/Tool）。
实测启动耗时 **81.8 秒**（`task.md` 记录，dev 环境），其中绝大多数花在 LLM 客户端初始化与
8 个 Agent 的装配上，这 5 个包的开销在方差内，**可忽略**。
换言之：这五个包既不帮忙也不添乱，是**纯占位**。

---

### C 类：确认可删（真正的垃圾）

| 对象 | 类型 | 证据 | 建议 |
|---|---|---|---|
| 根目录 `.DS_Store` | 文件 | macOS 目录元数据 | **删 + 加 `.gitignore`** |
| `.tasks/` | 空目录 | 空 | **删** |
| `.team/` | 空目录 | 仅含空 `inbox/` | **删**（已无进程使用） |
| `ai_image_files/` | 目录 | 运行时产物目录 | **不删，加 `.gitignore`** |
| `logs/` | 目录 | 运行时日志目录 | **不删，加 `.gitignore`** |
| `docs/text.md` | 文件 | 无标题、无引用、内容不明 | **待人工确认**，见 §三 |

> `ai_image_files/` 与 `logs/` 是**运行时生成的目录**，删掉不影响构建，但会让正在跑的
> 实例丢历史图/日志。正确处理是加 ignore，不是 `rm`。

**C 类已可执行，无编译风险。**

---

### D 类：待决事项（不动代码，只记录）

| 项 | 现状 | 风险 | 建议 |
|---|---|---|---|
| 仓库里 59 个未提交改动 | 跨 5 个模块 | 一旦误删无法从 git 恢复 | **本轮结束前必须 commit**，见 §五 |
| `ProdConfig` 的 `memory-store` 默认值 | `memory`，但注释写"生产用 redis" | 多实例静默失忆 | 已写入 `docs/database/Redis.md §4.1`，部署脚本加告警 |
| `users.username` 无唯一索引 | 靠业务层校验 | 并发可注册同名账号 | 已写入 `docs/database/Schema.md §3`，另开任务 |
| OA/MES 六张表无任何索引 | 全表扫描 | 数据量上来即慢查询 | 已写入 `docs/database/Schema.md §2.5/§2.6`，另开任务 |
| `logs` 表残留 | 无 Entity/Mapper | 无人用，占位 | 已写入 `Schema.md §4.2`，**不删**（DDL 属生产变更） |

以上 D 类**全部只登记，不在本轮改动**。

---

## 三、`docs/text.md` 待确认

`docs/text.md` 11.6 KB，无标题，无任何文件引用它。它可能是：

- a. 早期对话记录（删）
- b. 某份需求的草稿，内容已被 `requirements.md` 取代（删）
- c. 独一无二的设计讨论（保留）

**代码静态分析无法判定，需要你打开看一眼。** 我不删。

---

## 四、B 类若要真下线，正确路径（本轮不执行）

直接 `git rm` 是最差解。若要**确实**下线，让关停成为可证伪的动作：

1. **先改 `@Component` 为条件装配**——给每个 `*AutoConfiguration` 加
   `@ConditionalOnProperty(name = "llm.<pkg>.enabled", havingValue = "true", matchIfMissing = false)`。
   这样默认不装配，但代码仍在、测试仍可开。
2. **从 `AppApplication.@Import` 移除对应项**，并把
   `@SpringBootApplication` 的 `scanBasePackages` 从 `"com.yangyun"` 收紧到明确清单。
   这是根因——**是全包扫描让"没被引用的代码照样运行"成为可能**。
3. 跑一轮完整回归（含 `AgentBootstrapTest` 的 Agent 清单断言），确认工具列表没变。
4. 观察一个版本周期（含真实流量）。无异常后，才考虑删代码。

> 直接跳到第 5 步（现在 `git rm`）的风险在于：**第 3 步的验证依赖"你真的知道工具清单应该是什么"。
> 当前没有这份基线。** 没有基线，删除与"看起来没坏"无法区分。
> 补基线是这份计划里最该先做、也最容易被跳过的事。

---

## 五、本轮执行清单（等你逐条确认）

| # | 动作 | 风险 | 需你确认 |
|---|---|---|---|
| 1 | `SchemaInitializer` / `Redis` 文档已产出 | 无（纯新增文档） | 已在写 |
| 2 | 三个新 DTO 字段注释已补 | 无（注释 only，编译已过） | 已done |
| 3 | commit 当前 59 个改动 + 本轮成果 | 无（防止误删丢代码） | ⏳ **待确认** |
| 4 | 删 `.DS_Store`、`.tasks/`、`.team/`，补 `.gitignore` | 无（非源码） | ⏳ 待确认 |
| 5 | 删 B 类五个包（2478 行） | **高**（启动装配变更） | ❌ **不建议，本轮不做** |
| 6 | 补 OA/MES 索引、users 唯一索引 | 中（DDL 变更需备份） | ⏳ 另开任务 |

---

## 六、需要你拍板

1. **第 3 项立即 commit** —— 同意？当前 59 个改动 + 新 DTO 都还只在工作区，任何误删都不可恢复。
2. **第 5 项（删 B 类五个包）** —— 我的结论是**不做**，理由见 §二。
   若你仍要删，请明确回复「B 类按路径下线执行」，我会先补齐 §四 的第 1、2 步再删，
   **不直接 `git rm`**。
3. **`docs/text.md`** —— 打开看一眼告诉我归属，或授权我保留现状（默认保留）。
