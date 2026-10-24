# 基于 learn-claude-code 的 Agent 开发流程整理与项目 Agent 设计调整

> 文档版本：v1.0  
> 编写日期：2025-01-XX  
> 参考来源：`/Users/yangyunli/learn-claude-code` (s01-s17 17 章教程)  
> 目标项目：`llmai-parent` 多模块项目中的 `llmai-agent` 模块

---

## 1. learn-claude-code 核心 Agent 开发流程 (17 章递进式)

### 核心哲学
> **Agency 来自模型，Harness 让 agency 落地。造好 Harness，模型会完成剩下的。**

Agent = 模型(LLM) + Harness(操作环境)  
Harness = Tools + Knowledge + Observation + Action Interfaces + Permissions

### 17 章递进式 Harness 机制

| 章节 | 机制 | 核心格言 | 关键实现点 |
|-----|------|----------|------------|
| **s01** | Agent Loop | "One loop & Bash is all you need" | `while True: LLM → tool_use? → execute → append` |
| **s02** | Tool Use | "加一个工具, 只加一个 handler" | `TOOL_HANDLERS` 分发表，循环不变 |
| **s03** | Permission | "先划边界, 再给自由" | 审批管线，危险操作拦截/用户确认 |
| **s04** | Hooks | "挂在循环上, 不写进循环里" | `PreToolUse`/`PostToolUse` 扩展点 |
| **s05** | TodoWrite | "没有计划的 agent 走哪算哪" | 结构化待办列表，先计划后执行 |
| **s06** | Subagent | "给子任务全新的 `messages[]`" | 上下文隔离，子任务结果作为工具结果返回 |
| **s07** | Skill Loading | "用到时再加载, 别全塞 prompt 里" | 技能目录 + 按需注入系统提示词 |
| **s08** | Context Compact | "上下文总会满, 要有办法腾地方" | 4 步压缩：micro → snip → macro → summary |
| **s09** | Memory | "记住该记的, 忘掉该忘的" | 选择/提取/整理 三子系统，语义记忆 |
| **s10** | Task System | "大目标拆成小任务, 排好序, 持久化" | 文件持久化任务图，依赖图，多 agent 协作基础 |
| **s11** | Background Tasks | "慢操作丢后台, agent 继续思考" | 线程执行 + 通知队列 |
| **s12** | Cron Scheduler | "定时触发, 不需要人推" | 持久化调度，会话级触发 |
| **s13** | Agent Teams | "一个 Agent 顾不过来，就让队友分工协作" | 持久队友、消息投递、原子认领、Worktree 隔离 |
| **s14** | MCP Plugin | "能力不够? 插上 MCP" | 工具发现、命名空间、工具池组装 |
| **s15** | Integrated Harness | "多种机制，一个循环" | 所有机制汇聚到单一 Agent Loop |
| **s16** | Workflow Runtime | "编排形状固定时，就把它写进代码" | 脚本编排、生命周期事件、Journal 续跑 |
| **s17** | Goal Loop | "目标决定循环什么时候真正结束" | 独立判断器审查、自动续轮、目标不可达交还用户 |

### 最小 Agent Loop 核心模式

```python
def agent_loop(messages):
    while True:
        response = client.messages.create(model=MODEL, system=SYSTEM,
                                          messages=messages, tools=TOOLS)
        messages.append({"role": "assistant", "content": response.content})
        
        tool_calls = [b for b in response.content if b.type == "tool_use"]
        if not tool_calls:
            return
            
        results = []
        for block in tool_calls:
            output = TOOL_HANDLERS[block.name](**block.input)
            results.append({"type": "tool_result", "tool_use_id": block.id, "content": output})
        messages.append({"role": "user", "content": results})
```

---

## 2. 当前项目 llmai-agent 架构现状分析

### 2.1 现有核心组件映射表

| learn-claude-code 机制 | 当前项目对应组件 | 实现程度 | 备注 |
|------------------------|-----------------|----------|------|
| **Agent Loop (s01)** | `LlmChatClient.runToolLoop()` | ✅ 完整 | 核心循环已实现，含工具调用、轮次控制 |
| **Tool Use (s02)** | `ToolFactory` + `ToolMeta` + `ToolOutcome` | ✅ 完整 | 工厂模式，支持同步/异步/FRONTEND 三种执行器 |
| **Permission (s03)** | `PermissionService` + `PermissionRule` + 内置规则 | ✅ 已实现 | PermissionDecision/Rule 接口 + DangerousCommand/SensitiveTool/FileWriteScope 三规则 |
| **Hooks (s04)** | `HookRegistry` + `HookPoint` + 内置 Hook | ✅ 已实现 | AuditLog/Metrics/CircuitBreaker Hook + 7 个火点 |
| **TodoWrite (s05)** | `TodoManager` + `TodoWriteTool` | ✅ 已实现 | TodoStatus/TodoItem + 持久化管理 + Tool 注册 |
| **Subagent (s06)** | `SubagentExecutor` + `SubagentTool` | ✅ 已实现 | 独立 messages[] 隔离 + 工具子集控制 |
| **Skill Loading (s07)** | `SkillService` + `Skill` + `SkillMarkdownParser` | ✅ 完整 | 支持 SKILL.md 解析、渐进式披露、Agent 级装配 |
| **Context Compact (s08)** | `ContextCompactService` + 4 策略 | ✅ 已实现 | Micro/Snip/Macro/Summary 四步压缩管线 |
| **Memory (s09)** | `AgentMemoryService` + `SemanticMemoryService` | ✅ 完整 | 滑动窗口 + 语义记忆(累计总结+任务状态) + 异常记录 + 跨 Agent 上下文 |
| **Task System (s10)** | `TaskService` + `TaskRecord` + `TaskTool` | ✅ 已实现 | 文件持久化任务图 + 依赖管理 + claim/update/list |
| **Background Tasks (s11)** | `BackgroundTaskService` + `BackgroundTool` | ✅ 已实现 | 虚拟线程执行 + 通知队列 + check 接口 |
| **Cron Scheduler (s12)** | `CronScheduler` + `CronJob` + `CronTool` | ✅ 已实现 | ScheduledExecutor + 持久化 + 会话触发 |
| **Agent Teams (s13)** | 无 | ❌ 未实现 | 无多 Agent 协作、Worktree 隔离（P2 计划） |
| **MCP Plugin (s14)** | `McpClientManager` + `McpConfig` | ✅ 完整 | SSE 传输、工具发现、命名空间隔离 |
| **Integrated Harness (s15)** | `AiConversationService` + 主循环集成 | ✅ 完整 | 统一入口编排：路由→Agent→工具→记忆→输出 |
| **Workflow Runtime (s16)** | `llmai-flowable` 模块 | ⚠️ 独立模块 | Flowable 工作流引擎，但未与 Agent Loop 融合 |
| **Goal Loop (s17)** | 无 | ❌ 未实现 | 无独立目标判断器、自动续轮机制（P2 计划） |

### 2.2 当前架构优势
1. **记忆系统领先**：语义记忆(累计总结+任务状态+跨 Agent 上下文)比 learn-claude-code 更完善
2. **技能系统完整**：SKILL.md 解析、渐进式披露、Agent 级装配均已实现
3. **MCP 集成完善**：SSE 传输、工具发现、命名空间均已就绪
4. **统一编排入口**：`AiConversationService` 完整编排了路由→执行→记忆→输出
5. **前端工具协议**：支持 FRONTEND 执行器、会话暂停/恢复、Redis 持久化

### 2.3 核心短板（对标 learn-claude-code）
1. **缺少权限治理**：无统一的 Permission 审批管线，安全边界仅靠硬编码
2. **缺少 Hooks 扩展点**：无法在工具执行前后插入审计、日志、熔断等横切逻辑
3. **缺少 TodoWrite/计划机制**：Agent 无结构化任务规划能力
4. **缺少 Subagent 子任务隔离**：复杂任务无法拆解为独立上下文的子任务
5. **缺少显式上下文压缩管线**：依赖语义记忆隐式压缩，无 token 预算控制、无 4 步压缩策略
4. **缺少任务系统**：无持久化任务图、依赖管理、跨会话任务追踪
5. **缺少后台任务/定时调度**：长耗时操作阻塞主循环，无 Cron 能力
6. **缺少 Agent Teams 协作**：无多 Agent 持久协作、消息总线、Worktree 隔离
7. **缺少 Goal Loop 目标闭环**：无独立判断器决定何时真正结束，依赖模型自行停止

---

## 2.5 当前实现状态更新 (2026-10-24)

### P0 Harness 机制（已完成并集成）

| 机制 | 实现模块 | 核心类 |
|------|---------|--------|
| Permission (s03) | `permission/` | `PermissionService`, `DangerousCommandRule`, `SensitiveToolRule`, `FileWriteScopeRule` |
| Hooks (s04) | `hook/` | `HookRegistry`, `AuditLogHook`, `MetricsHook`, `CircuitBreakerHook` |
| TodoWrite (s05) | `todo/` | `TodoManager`, `TodoWriteTool` |
| Context Compact (s08) | `context/` | `ContextCompactService`, `MicroCompactStrategy`, `SnipCompactStrategy`, `MacroCompactStrategy`, `SummaryCompactStrategy` |

**集成点**：`LlmChatClient.runToolLoop()` 已接入所有 P0 机制，每轮循环自动触发。

### P1 Harness 机制（已完成）

| 机制 | 实现模块 | 核心类 |
|------|---------|--------|
| Subagent (s06) | `subagent/` | `SubagentExecutor`, `SubagentTool` |
| Task System (s10) | `task/` | `TaskService`, `TaskTool`, `TaskRecord` |
| Background Tasks (s11) | `background/` | `BackgroundTaskService`, `BackgroundTool` |
| Cron Scheduler (s12) | `cron/` | `CronScheduler`, `CronTool`, `CronJob` |

### Git 提交记录

| Commit | 说明 |
|--------|------|
| `03ba3ae` | P0 Harness 实现 + 编译修复 |
| `8934797` | P0 Harness 集成到 LlmChatClient 主循环 |
| `75c726c` | P1 Harness 机制实现（61 文件，+1584 行） |
| `39280ae` | 修复 LLM_MEMORY_STORE 占位符无默认值导致启动失败 |

### 当前待解决问题

- **应用启动失败**：`.env` 文件加载问题，`${JWT_SECRET}`、`${REDIS_PORT}` 等占位符无法解析
- **原因**：Spring Boot 4.1.0 的 `spring.config.import: optional:file:.env[.properties]` 不支持带注释的 `.env` 格式
- **修复方案**：在 `AppApplication.main()` 中手动加载 `.env` 并设置 `System.setProperty()`

---

## 3. 基于 learn-claude-code 的设计调整建议

### 3.1 架构分层重构（Harness 视角）

```
┌─────────────────────────────────────────────────────────────┐
│                    Agent Loop (s01/s15)                      │
│  单一 while 循环：LLM → tool_use? → dispatch → append       │
└─────────────────────────┬───────────────────────────────────┘
                          │
        ┌─────────────────┼─────────────────┐
        ▼                 ▼                 ▼
┌───────────────┐ ┌───────────────┐ ┌───────────────┐
│  Tools Layer  │ │ Knowledge     │ │ Observation   │
│  (s02/s14)    │ │ (s07)         │ │ (s08/s09)     │
│ ToolFactory   │ │ SkillService  │ │ MemoryService │
│ MCP Plugin    │ │ SkillLoader   │ │ ContextCompact│
└───────────────┘ └───────────────┘ └───────────────┘
        │                 │                 │
        └─────────────────┼─────────────────┘
                          ▼
        ┌───────────────────────────────────┐
        │  Control Layer (s03/s04/s05/s10)  │
        │  Permission | Hooks | TodoWrite   │
        │  TaskSystem | Background | Cron   │
        └─────────────────┬─────────────────┘
                          │
        ┌─────────────────┼─────────────────┐
        ▼                 ▼                 ▼
┌───────────────┐ ┌───────────────┐ ┌───────────────┐
│  Team Layer   │ │ Workflow      │ │ Goal Layer    │
│  (s13)        │ │ (s16)         │ │ (s17)         │
│ TeammateMgr   │ │ WorkflowExec  │ │ GoalJudge     │
│ MessageBus    │ │ Journal       │ │ AutoContinue  │
└───────────────┘ └───────────────┘ └───────────────┘
```

### 3.2 优先级调整路线图

#### P0 - 必须补齐（核心 Harness 机制）

| 机制 | 新增模块/类 | 核心接口设计 |
|------|-------------|--------------|
| **Permission** | `PermissionService` + `PermissionRule` | `check(agent, tool, args) -> Allow/Deny/AskUser` |
| **Hooks** | `HookRegistry` + `HookPoint` | `preToolUse(agent, tool, args) / postToolUse(agent, tool, result)` |
| **TodoWrite** | `TodoTool` + `TodoManager` | 结构化待办：content/status/activeForm，集成进 ToolFactory |
| **Context Compact** | `ContextCompactService` | `compact(messages, budget) -> compressedMessages` 4 步管线 |

#### P1 - 重要增强（复杂任务支撑）

| 机制 | 新增模块/类 | 核心接口设计 |
|------|-------------|--------------|
| **Subagent** | `SubagentTool` + `SubagentExecutor` | `spawn(prompt, tools?) -> summary` 独立 messages[] |
| **Task System** | `TaskService` + `TaskRecord` | `create/submit/claim/update/list` 文件/DB 持久化，依赖图 |
| **Background Tasks** | `BackgroundTaskService` | `runAsync(cmd) -> taskId` + `check(taskId)` + 通知回调 |
| **Cron Scheduler** | `CronScheduler` | `schedule(cron, taskSpec)` + 持久化 + 会话触发 |

#### P2 - 高阶能力（团队化、编排化、目标化）

| 机制 | 新增模块/类 | 核心接口设计 |
|------|-------------|--------------|
| **Agent Teams** | `TeammateManager` + `MessageBus` | `spawn(name, role, prompt)` + `send/broadcast/claim` + Worktree |
| **Workflow Runtime** | 融合 `llmai-flowable` | `execute(workflowDef, context)` + Journal 续跑 + 生命周期事件 |
| **Goal Loop** | `GoalJudge` + `AutoContinueController` | `judge(history, goal) -> Continue/Stop/Handoff` + 最大续轮限制 |

---

### 3.3 关键接口设计草案

#### 3.3.1 Permission 权限服务

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/permission/

public enum PermissionDecision {
    ALLOW,      // 直接放行
    DENY,       // 直接拒绝
    ASK_USER    // 需要用户确认（前端回调）
}

public interface PermissionRule {
    PermissionDecision evaluate(String agentName, String toolName, Map<String, Object> args);
    int getPriority(); // 优先级，数值越大越先匹配
}

@Component
public class PermissionService {
    private final List<PermissionRule> rules = new CopyOnWriteArrayList<>();
    
    public void registerRule(PermissionRule rule) { rules.add(rule); rules.sort(...); }
    
    public PermissionDecision check(String agentName, String toolName, Map<String, Object> args) {
        for (PermissionRule rule : rules) {
            PermissionDecision d = rule.evaluate(agentName, toolName, args);
            if (d != PermissionDecision.ALLOW) return d; // 显式拒绝或需确认即返回
        }
        return PermissionDecision.ALLOW;
    }
}

// 内置规则示例：
// - DangerousCommandRule: bash 命令含 rm -rf /、sudo 等 → DENY
// - FileWriteScopeRule: write_file 路径逃逸工作目录 → DENY  
// - SensitiveToolRule: 标记为敏感的工具（如 deleteUser） → ASK_USER
```

**集成点**：在 `LlmChatClient.invokeToolRound()` 执行工具前调用 `permissionService.check()`。

#### 3.3.2 Hooks 扩展点

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/hook/

public enum HookPoint {
    PRE_TOOL_USE,   // 工具执行前，可修改参数、拦截
    POST_TOOL_USE,  // 工具执行后，可修改结果、记录审计
    PRE_LLM_CALL,   // LLM 请求前，可注入上下文、修改工具列表
    POST_LLM_CALL,  // LLM 响应后，可记录、转换
    ON_ERROR,       // 异常时
    ON_AGENT_START, // Agent 开始处理
    ON_AGENT_END    // Agent 结束
}

public interface AgentHook {
    String getName();
    Set<HookPoint> getHookPoints();
    int getOrder(); // 执行顺序
    
    default void preToolUse(HookContext ctx) {}
    default void postToolUse(HookContext ctx) {}
    default void preLlmCall(HookContext ctx) {}
    default void postLlmCall(HookContext ctx) {}
    default void onError(HookContext ctx, Exception e) {}
    default void onAgentStart(HookContext ctx) {}
    default void onAgentEnd(HookContext ctx) {}
}

@Component
public class HookRegistry {
    private final List<AgentHook> hooks = new CopyOnWriteArrayList<>();
    
    public void register(AgentHook hook) { hooks.add(hook); hooks.sort(Comparator.comparingInt(AgentHook::getOrder)); }
    
    public void firePreToolUse(String agent, String tool, Map<String,Object> args) { ... }
    public void firePostToolUse(String agent, String tool, Object result) { ... }
    // ... 其他火点
}

// 内置 Hook 示例：
// - AuditLogHook: 记录所有工具调用审计日志
// - MetricsHook: 收集工具耗时、成功率、Token 消耗
// - CircuitBreakerHook: 连续失败熔断
// - SkillInjectionHook: PRE_LLM_CALL 时按需注入技能
```

**集成点**：`LlmChatClient.runToolLoop()` 各阶段调用 `hookRegistry.fireXxx()`。

#### 3.3.3 TodoWrite 计划工具

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/todo/

public record TodoItem(
    String id,
    String content,
    TodoStatus status,      // PENDING, IN_PROGRESS, COMPLETED
    String activeForm       // 进行时描述，如 "正在查询天气..."
) {}

public enum TodoStatus { PENDING, IN_PROGRESS, COMPLETED }

@Component
public class TodoManager {
    private final Map<String, List<TodoItem>> agentTodos = new ConcurrentHashMap<>();
    
    public List<TodoItem> getTodos(String agentName) { ... }
    public String updateTodos(String agentName, List<TodoItem> items) { ... } // 返回渲染文本
    public boolean hasOpenTodos(String agentName) { ... }
}

// ToolFactory 注册：
// @ToolMeta(name = "todo_write", executor = ToolExecutor.BACKEND)
// public class TodoWriteTool implements Tool {
//     public ToolOutcome execute(Map<String, Object> args) {
//         List<TodoItem> items = parse(args.get("items"));
//         return ToolOutcome.success(todoManager.updateTodos(agentName, items));
//     }
// }

// 系统提示词注入（Hook 或 Skill）：
// "你拥有 todo_write 工具。复杂任务开始前，必须先用 todo_write 列出步骤。
//  执行中实时更新状态：in_progress 只能有一个，完成即标 completed。"
```

#### 3.3.4 Context Compact 上下文压缩服务

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/context/

public interface ContextCompactStrategy {
    /** 压缩消息列表，返回压缩后的列表 */
    List<ChatMessage> compact(List<ChatMessage> messages, int tokenBudget, ResolvedConfig config);
    
    /** 估算 token 数 */
    int estimateTokens(List<ChatMessage> messages);
}

@Component
public class ContextCompactService {
    private final List<ContextCompactStrategy> strategies = List.of(
        new MicroCompactStrategy(),    // 清理旧工具结果内容
        new SnipCompactStrategy(),     // 截断超长工具结果
        new MacroCompactStrategy(),    // 合并连续同角色消息
        new SummaryCompactStrategy()   // LLM 生成历史摘要替换早期历史
    );
    
    public List<ChatMessage> compactIfNeeded(List<ChatMessage> messages, ResolvedConfig config) {
        int budget = config.contextWindow() * 80 / 100; // 80% 阈值
        int tokens = estimateTokens(messages);
        if (tokens <= budget) return messages;
        
        log.info("📦 上下文压缩触发: {} tokens > 预算 {}", tokens, budget);
        for (ContextCompactStrategy s : strategies) {
            messages = s.compact(messages, budget, config);
            tokens = estimateTokens(messages);
            if (tokens <= budget) break;
        }
        return messages;
    }
}

// 4 步策略实现细节：
// 1. MicroCompact: 只保留最近 3 个 tool_result 的完整内容，其余替换为 "[cleared]"
// 2. SnipCompact: 单条 tool_result 超过 5000 字符截断并标注
// 3. MacroCompact: 连续的 assistant 消息合并、连续的 user 消息合并
// 4. SummaryCompact: 取早期历史喂给小模型生成摘要，替换原历史
```

**集成点**：`LlmChatClient.runToolLoop()` 每轮开始前调用 `compactIfNeeded(messages, config)`。

#### 3.3.5 Subagent 子任务工具

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/subagent/

@Component
public class SubagentExecutor {
    private final LlmChatClient chatClient;
    private final ToolFactory toolFactory;
    private final ModelRouter modelRouter;
    
    public String runSubagent(String agentName, String prompt, List<String> allowedTools) {
        // 1. 创建全新的 messages[]，只包含 system + user(prompt)
        // 2. 只给允许的工具子集（默认只给读取类：read_file, glob, bash 只读命令）
        // 3. 运行独立的工具循环（复用 runToolLoop 逻辑）
        // 4. 返回最终文本摘要作为工具结果
    }
}

// ToolFactory 注册：
// @ToolMeta(name = "task", executor = ToolExecutor.BACKEND)
// public class TaskTool implements Tool {
//     public ToolOutcome execute(Map<String, Object> args) {
//         String prompt = (String) args.get("prompt");
//         String agentType = (String) args.getOrDefault("agent_type", "explore");
//         List<String> tools = agentType.equals("explore") 
//             ? List.of("read_file", "glob", "bash") 
//             : List.of("read_file", "glob", "bash", "write_file", "edit_file");
//         String summary = subagentExecutor.runSubagent(currentAgent, prompt, tools);
//         return ToolOutcome.success(summary);
//     }
// }
```

#### 3.3.6 Task System 任务系统

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/task/

public record TaskRecord(
    int id,
    String subject,
    String description,
    TaskStatus status,        // PENDING, IN_PROGRESS, COMPLETED, DELETED
    String owner,             // Agent 名或 null
    List<Integer> blockedBy,  // 依赖的任务 ID
    String createdBy,         // 创建者
    long createdAt,
    long updatedAt
) {}

public enum TaskStatus { PENDING, IN_PROGRESS, COMPLETED, DELETED }

@Component
public class TaskService {
    private final Path tasksDir; // .tasks/
    
    public TaskRecord create(String subject, String description, String createdBy) { ... }
    public TaskRecord get(int id) { ... }
    public TaskRecord update(int id, TaskStatus status, List<Integer> addBlockedBy, List<Integer> removeBlockedBy) { ... }
    public List<TaskRecord> listAll() { ... }
    public TaskRecord claim(int id, String owner) { ... } // 原子认领
    
    // 依赖管理：更新任务状态为 COMPLETED 时，自动从其它任务的 blockedBy 中移除
    // 持久化：每个任务一个 JSON 文件 task_{id}.json
}

// ToolFactory 注册：task_create, task_get, task_update, task_list, claim_task
// Agent 集成：IntentRouter 路由到带有 task_* 工具的 Agent（如 plannerAgent）
```

#### 3.3.7 Background Tasks 后台任务

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/background/

public record BackgroundTask(
    String taskId,
    String command,
    TaskStatus status,    // RUNNING, COMPLETED, ERROR
    String result,
    long startedAt,
    long finishedAt
) {}

@Component
public class BackgroundTaskService {
    private final Map<String, BackgroundTask> tasks = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Queue<BackgroundNotification> notifications = new ConcurrentLinkedQueue<>();
    
    public String runAsync(String command, int timeoutSeconds) { ... }
    public BackgroundTask check(String taskId) { ... }
    public List<BackgroundNotification> drainNotifications() { ... }
    
    // 通知结构：{taskId, status, resultPreview}
    // 集成点：LlmChatClient 每轮开始前 drain 通知，作为 user 消息注入
}

// ToolFactory 注册：background_run, check_background
```

#### 3.3.8 Cron Scheduler 定时调度

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/cron/

public record CronJob(
    String id,
    String cronExpression,  // Quartz 表达式
    String taskSpec,        // 任务规格：agentName + prompt + 可选参数
    boolean enabled,
    String nextRunTime
) {}

@Component
public class CronScheduler {
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final Map<String, CronJob> jobs = new ConcurrentHashMap<>();
    private final TaskService taskService; // 复用任务系统持久化
    
    @PostConstruct
    public void init() { loadPersistedJobs(); startScheduler(); }
    
    public String schedule(String cron, String agentName, String prompt) { ... }
    public void cancel(String jobId) { ... }
    public List<CronJob> listJobs() { ... }
    
    // 触发时：创建 TaskRecord 或直接调用 AiConversationService.ask()
}
```

#### 3.3.9 Agent Teams 团队协作

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/team/

public record Teammate(
    String name,
    String role,
    TeammateStatus status,   // WORKING, IDLE, SHUTDOWN
    String worktreePath      // 任务绑定的隔离工作目录
) {}

public enum TeammateStatus { WORKING, IDLE, SHUTDOWN }

@Component
public class TeammateManager {
    private final MessageBus messageBus;
    private final TaskService taskService;
    private final Map<String, Thread> teammateThreads = new ConcurrentHashMap<>();
    private final Path teamDir; // .team/
    
    public String spawn(String name, String role, String prompt) { ... }
    public void shutdown(String name) { ... }
    public List<Teammate> listAll() { ... }
    
    // 内部循环：_loop(name, role, prompt)
    //   - WORK 阶段：正常 Agent Loop，可用 send_message, idle, claim_task
    //   - IDLE 阶段：轮询 inbox + 未认领的就绪任务，自动 claim 并恢复 WORK
    //   - SHUTDOWN：清理资源
}

// MessageBus: 基于文件的消息投递 .team/inbox/{name}.jsonl
// Worktree: 每个任务绑定独立 git worktree，避免并发冲突
```

#### 3.3.10 Goal Loop 目标闭环

```java
// llmai-agent/src/main/java/com/yangyun/llmai/ai/goal/

public record GoalJudgement(
    boolean shouldContinue,      // 是否继续
    String reason,               // 判断理由
    String nextActionHint,       // 下一步建议
    boolean goalAchieved,        // 目标是否达成
    boolean goalImpossible       // 目标是否不可能
) {}

@Component
public class GoalJudge {
    private final LlmChatClient chatClient;
    private final ModelRouter modelRouter;
    
    // 独立的判断器模型（可用更小/更快的模型）
    // 输入：原始目标 + 完整对话历史 + 当前状态
    // 输出：GoalJudgement
    
    public GoalJudgement judge(String originalGoal, List<ChatMessage> history, 
                               String currentStatus, int continueCount) { ... }
}

@Component
public class AutoContinueController {
    private final GoalJudge goalJudge;
    private final int maxContinues = 10; // 最大自动续轮次数
    
    public LlmResult runWithGoalLoop(Agent agent, String goal, String sessionId) {
        int continues = 0;
        LlmResult result = chatClient.runWithToolsResult(agent, goal, sessionId);
        
        while (continues < maxContinues) {
            GoalJudgement judgement = goalJudge.judge(goal, result.getFullHistory(), 
                                                      result.text(), continues);
            if (!judgement.shouldContinue()) {
                if (judgement.goalAchieved()) return result;
                if (judgement.goalImpossible()) return handoffToUser(goal, judgement);
                break; // 其他原因停止
            }
            // 继续：注入判断建议作为新 user 消息
            result = chatClient.continueToolLoop(agent, ..., 
                "目标判断器建议继续：" + judgement.nextActionHint());
            continues++;
        }
        return result;
    }
}
```

---

## 4. 代码组织结构调整建议

### 4.1 新增包结构

```
llmai-agent/src/main/java/com/yangyun/llmai/ai/
├── agent/                 # 现有：Agent, AgentRegistry, IntentRouter
├── permission/            # NEW: PermissionService, PermissionRule
├── hook/                  # NEW: HookRegistry, AgentHook, HookPoint
├── todo/                  # NEW: TodoManager, TodoWriteTool
├── subagent/              # NEW: SubagentExecutor, TaskTool
├── context/               # NEW: ContextCompactService, *Strategy
├── task/                  # NEW: TaskService, TaskRecord, TaskTool
├── background/            # NEW: BackgroundTaskService, BackgroundTool
├── cron/                  # NEW: CronScheduler, CronJob
├── team/                  # NEW: TeammateManager, MessageBus, TeammateTool
├── goal/                  # NEW: GoalJudge, AutoContinueController
├── memory/                # 现有：AgentMemoryService, SemanticMemoryService
├── skill/                 # 现有：SkillService, SkillLoader
├── mcp/                   # 现有：McpClientManager
├── client/                # 现有：LlmChatClient, LlmRequestExecutor
├── tool/                  # 现有：ToolFactory, ToolMeta
├── runtime/               # 现有：AiConversationService
└── config/                # 现有：AgentConfigProperties
```

### 4.2 核心循环重构：统一 Harness 入口

参考 `s15_integrated_harness/code.py`，将 `AiConversationService.ask()` 重构为标准的 **单一 Agent Loop**，所有机制作为循环周边的“周期性动作”挂载：

```java
// 伪代码：统一 Agent Loop 结构
public LlmResult unifiedAgentLoop(Agent agent, String userQuery, String sessionId) {
    List<ChatMessage> messages = buildInitialMessages(agent, userQuery, sessionId);
    
    while (true) {
        // === 预处理阶段（每轮开始）===
        messages = contextCompactService.compactIfNeeded(messages, config);
        injectBackgroundNotifications(messages);  // s11
        injectInboxMessages(messages);            // s13
        
        // === LLM 调用 ===
        ChatResponse response = requestExecutor.chat(config, messages, llmTools);
        messages.add(assistantMessage(response));
        
        // === 后处理阶段 ===
        if (noToolCalls(response)) {
            // 无工具调用 → 可能结束
            if (goalJudge.shouldStop(goal, messages)) break;  // s17
            // 否则可能需要继续（如等待用户输入）
        }
        
        // === 工具执行 ===
        for (toolCall : response.toolCalls) {
            // Hook: PRE_TOOL_USE
            if (permissionService.check(...) == DENY) { ... }
            
            ToolOutcome outcome = toolFactory.invoke(toolCall);
            
            // Hook: POST_TOOL_USE
            messages.add(toolResultMessage(outcome));
            
            // 特殊工具处理
            if (toolCall.name.equals("todo_write")) todoManager.update(...);     // s05
            if (toolCall.name.equals("task")) subagentExecutor.run(...);         // s06
            if (toolCall.name.equals("background_run")) backgroundService.run(...); // s11
            if (toolCall.name.equals("spawn_teammate")) teammateManager.spawn(...); // s13
        }
        
        // Todo 提醒（s05）
        if (todoManager.hasOpenTodos(agent) && roundsWithoutTodo >= 3) {
            messages.add(reminderMessage("更新你的 todos"));
        }
        
        // 记忆保存（s09）
        if (useMemory) saveMemory(agent, sessionId, messages);
    }
    
    return finalResult;
}
```

---

## 5. 配置体系扩展

### 5.1 新增配置项 (application.yml)

```yaml
llm:
  # 现有配置保留...
  
  # === 新增：权限 ===
  permission:
    enabled: true
    rules:
      - name: dangerous-bash
        pattern: "bash"
        deny-patterns: ["rm -rf /", "sudo", "shutdown", "reboot"]
      - name: sensitive-tools
        pattern: "deleteUser|transferMoney"
        decision: ASK_USER
  
  # === 新增：Hooks ===
  hooks:
    enabled: true
    built-in:
      audit-log: true
      metrics: true
      circuit-breaker: 
        enabled: true
        failure-threshold: 5
  
  # === 新增：TodoWrite ===
  todo:
    enabled: true
    max-items: 20
    nag-rounds: 3  # 连续多少轮没更新 todo 就提醒
  
  # === 新增：上下文压缩 ===
  context-compact:
    enabled: true
    threshold-percent: 80  # 触发压缩的 token 占比
    micro-compact:
      keep-recent-tool-results: 3
    snip-compact:
      max-tool-result-chars: 5000
    macro-compact:
      enabled: true
    summary-compact:
      enabled: true
      summary-model: "small-fast-model"  # 用于生成摘要的小模型
  
  # === 新增：子任务 ===
  subagent:
    enabled: true
    default-tools:
      explore: ["read_file", "glob", "bash"]
      general: ["read_file", "glob", "bash", "write_file", "edit_file"]
  
  # === 新增：任务系统 ===
  task:
    enabled: true
    storage: "file"  # file | db
    tasks-dir: ".tasks"
  
  # === 新增：后台任务 ===
  background:
    enabled: true
    default-timeout: 120
    notification-queue-size: 1000
  
  # === 新增：定时调度 ===
  cron:
    enabled: true
    timezone: "Asia/Shanghai"
  
  # === 新增：Agent Teams ===
  team:
    enabled: true
    team-dir: ".team"
    inbox-dir: ".team/inbox"
    worktree-base: ".worktrees"
    idle-timeout: 60
    poll-interval: 5
  
  # === 新增：Goal Loop ===
  goal:
    enabled: true
    judge-model: "small-fast-model"
    max-auto-continues: 10
    check-interval-rounds: 1  # 每轮都判断
```

---

## 6. 迁移策略与实施步骤

### Phase 1: 基础设施补齐 (P0) - 2 周
1. **PermissionService** - 权限规则引擎，集成到工具调用前
2. **HookRegistry** - 扩展点框架，内置审计/指标/熔断 Hook
3. **TodoManager + TodoWriteTool** - 计划工具，注册到 ToolFactory
4. **ContextCompactService** - 4 步压缩管线，集成到 `runToolLoop` 轮次开始

### Phase 2: 复杂任务支撑 (P1) - 3 周
5. **SubagentExecutor + TaskTool** - 子任务隔离工具
6. **TaskService** - 持久化任务图，文件存储 + 依赖管理
7. **BackgroundTaskService** - 后台任务 + 通知队列
8. **CronScheduler** - 定时调度，持久化 Job

### Phase 3: 团队化与编排 (P2) - 4 周
9. **TeammateManager + MessageBus** - 多 Agent 协作框架
10. **Worktree 集成** - 任务级隔离工作目录
11. **Workflow Runtime 融合** - 将 `llmai-flowable` 能力接入 Agent Loop
12. **GoalJudge + AutoContinueController** - 目标闭环控制器

### Phase 4: 统一 Harness 重构 - 2 周
13. 重构 `LlmChatClient.runToolLoop()` 为标准单一循环
14. 所有机制作为“循环周边动作”挂载（预处理/后处理/Hook）
15. 完善配置体系、文档、测试用例

---

## 7. 验收标准与测试用例

每个新机制必须包含：
- ✅ 单元测试覆盖核心逻辑（>80%）
- ✅ 集成测试验证与 Agent Loop 联动
- ✅ Swagger 文档分组标记（`agent-permission`, `agent-hooks`, `agent-todo` 等）
- ✅ 前端开发需求文档（`docs/frontend/agent-xxx.md`）

### 关键场景测试用例

| 场景 | 验收标准 |
|------|----------|
| 危险命令拦截 | `bash("rm -rf /")` → PermissionDecision.DENY，不执行，返回错误信息 |
| 敏感工具需确认 | `deleteUser` → PermissionDecision.ASK_USER，前端弹确认框，确认后执行 |
| Hook 审计日志 | 所有工具调用前后自动记录审计日志，含耗时、参数、结果摘要 |
| 复杂任务 Todo | 多步骤任务自动生成 Todo，执行中实时更新状态，完成率提升 |
| 子任务隔离 | `task("探索代码库结构", "explore")` 返回摘要，不污染主上下文 |
| 上下文压缩 | Token 超 80% 触发 4 步压缩，压缩后 Token < 80%，关键信息保留 |
| 任务依赖管理 | Task B blockedBy Task A，A 完成后 B 自动变为可认领 |
| 后台任务不阻塞 | `background_run("sleep 10 && echo done")` 立即返回，主循环继续 |
| 定时任务触发 | Cron 表达式到点自动创建任务/调用 Agent |
| 多 Agent 协作 | spawn 2 个 teammate，broadcast 消息，claim_task 竞争无冲突 |
| 目标判断停止 | 目标达成时自动停止；不可达时交还用户；超续轮限制交还用户 |

---

## 8. 总结

learn-claude-code 揭示了 **Agent Harness 工程的完整图谱**：从最小循环到目标闭环，每一层机制解决一个具体痛点，最终汇聚成一个**单一、可扩展、生产级**的 Agent Loop。

当前 `llmai-agent` 在**记忆、技能、MCP、统一编排**上已达标甚至领先，但在**权限、Hooks、计划、子任务、上下文压缩、任务系统、后台/定时、团队协作、目标闭环**等 Harness 核心机制上存在明显短板。

**建议按优先级分阶段补齐**，重构核心循环为标准单一 Harness，最终形成：
> **一个循环 + 完整工具箱 + 知识系统 + 观察系统 + 权限边界 + 计划/任务/后台/团队/工作流/目标 = 生产级 Agent Harness**

这正是 learn-claude-code 所教导的：**造好 Harness，模型会完成剩下的。**