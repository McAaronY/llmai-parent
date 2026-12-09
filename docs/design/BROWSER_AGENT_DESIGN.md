# 浏览器 Agent（前端集成工具调用）设计

> 状态：设计定稿（2026-12-09），待实现。  
> 涉及项目：后端 `llmai-parent`、前端 `my-world`。

## 一、背景与目标

### 1.1 旧方案及问题

旧链路：`POST /api/ai/chat` → 后端工具循环遇到 `executor=FRONTEND` 工具 → 暂停并把会话中间态存 Redis，返回 `sessionId + pendingToolCalls` → 前端执行工具 → `POST /api/ai/chat/tools/callback` → 后端从 Redis 恢复会话继续推理 → 循环，直到最终回答。

问题：

1. 后端 loop 中途被前端打断，再用 Redis 恢复会话，链路割裂、状态机复杂、出错难定位。
2. 角色定义（system-prompt / Agent / 路由）全在后端，前端只是执行器；浏览器工具版效果不理想。
3. `agent-tool-executor.ts` 的 `while (pendingToolCalls)` 回喂逻辑与后端 `pauseState` 强耦合，扩展困难。

### 1.2 新目标

1. **后端只做中转**：负责调用模型 API 并把结果返回前端；不做角色定义，不在循环里等待前端。
2. **前端持有主导权**：前端持有对话消息、维护工具循环、执行工具；后端仅提供可调用的能力清单与执行入口。
3. **后端能力以工具形式提供给前端**：MCP 工具、指定函数、知识库查询等，均通过工具清单暴露，由前端按需调用。
4. **全局 Agent**：一个全局入口，可在任意模块唤起；按当前模块隔离业务能力，按实例挂载情况提供组件能力。
5. **减少人工操作**：覆盖 `univer`、`flowable`（流程）、`oa`、`mes` 四大模块，让 Agent 自动填表、生成流程图/报表数据。

6. 旧 `/api/ai/chat` + callback 链路**保留**，新机制并行上线、逐模块迁移，不删除存量。

## 二、总体架构

```
┌──────────────────────────── 前端 my-world ────────────────────────────┐
│                                                                        │
│  ┌──────────────┐   ┌──────────────────┐   ┌──────────────────────┐  │
│  │ 全局 Agent   │   │ agentStore       │   │ 各模块/组件注册       │  │
│  │ 面板 (UI)    │◄─►│ (单例 +          │◄──│ businessHandlers /   │  │
│  │              │   │  useSyncExternal │   │ componentHandlers    │  │
│  └──────┬───────┘   │  Store)          │   └──────────────────────┘  │
│         │            └──────────────────┘                             │
│         │ 工具循环:                                                    │
│         │  messages → POST /api/ai/complete → tool_calls             │
│         │         → 查 store 找 handler → 执行 → 追加 tool 消息       │
│         │         → 再调 complete ... 直到无 tool_calls               │
└─────────┼────────────────────────────────────────────────────────────┘
          │ HTTP
┌─────────┼──────────────────────────── 后端 llmai-parent ────────────┐
│         ▼                                                            │
│  ┌──────────────────────────────────────────────────────────────┐  │
│  │ BrowserAgentController（无状态中转）                          │  │
│  │  POST /api/browser-agent/complete  messages+tools → 一次模型响应 │  │
│  │  GET  /api/browser-agent/tools    后端可提供的工具清单           │  │
│  │  POST /api/browser-agent/tools/execute  执行指定的后端工具        │  │
│  └───────────────────┬──────────────────────────────────────────┘  │
│                      ▼                                               │
│  LlmRequestExecutor.chat(config, messages, tools) ← 现有底层，不改动 │
│  ToolFactory（按白名单执行后端工具）/ RAG 检索服务                   │
└─────────────────────────────────────────────────────────────────────┘
```

关键约束：**后端不认识 Agent、不认识模块、不存会话状态**；`complete` 每次请求自带完整 messages，后端调用一次模型即返回。

模型重试（fallback / 回切）在后端 `LlmChatClient` 层已有实现，新接口应复用，避免每个前端请求自己处理供应商故障。

```
agentStore 结构（模块级单例 + useSyncExternalStore）
activeModule: 'oa' | 'mes' | 'flowable' | 'univer' | ...   // 路由推断
businessHandlers: { [module]: { [toolName]: handler } }         // 业务能力，按模块硬隔离
componentHandlers: { [toolName]: handler }                      // 组件能力，跨模块可用（univer 单实例）
registerBusiness(module, tools) / unregisterBusiness(module)
registerComponent(tools) / unregisterComponent(tools)
getAvailableTools(): 当前模块业务工具 + 已挂载组件工具
executeTool(toolCall): 按工具 kind 路由到对应 handler
```

## 三、设计决策（已与用户确认）

| # | 决策 | 结论 |
|---|------|------|
| 1 | 当前模块识别 | 按 Next.js 路由自动推断，store 存 `activeModule` |
| 2 | 业务能力隔离 | OA Agent 只能调 OA 工具、MES 只能调 MES 工具；`businessHandlers` 按 module 分区，只取 `activeModule` |
| 3 | 组件能力共享 | univer 等组件只要页面存在即可被任意模块 Agent 调用；`componentHandlers` 不按模块隔离 |
| 4 | store 形态 | 模块级单例 + `useSyncExternalStore`（沿用 `loading-store` / `theme` 模式），不引入新状态库 |
| 5 | 表单状态 | 保持组件内 `useReducer` 不动；模块挂载时把操作句柄（如 `fill`）注册进 store，卸载时注销 |
| 6 | 工具清单下发 | 只发「当前模块业务工具 + 已挂载组件工具」，不发无关工具 |
| 7 | univer 实例 | 每个页面最多一个 univer 实例，无需多实例路由 |
| 8 | 后端边界 | 只做模型中转；不做角色定义、不持有工具循环、不存对话状态 |
| 9 | 旧链路 | `/api/ai/chat` + callback 保留，渐进迁移 |
| 10 | 工具执行路径 | 前端主导：后端工具由前端二次请求 `/tools/execute` 执行 |
| 11 | 角色定义 | system-prompt 由前端维护（全局默认 + 模块可覆盖），后端不参与 |
| 12 | 历史记忆 | 自动填充类一次性任务不带历史；全局对话面板可选接 `/api/memory/*`，二期 |
| 13 | 安全 | `/tools/execute` 只执行白名单工具，鉴权 + 参数校验 + 数据权限过滤 |
| 14 | BPMN 生成 | 一阶段模型输出 BPMN XML 骨架 + 人工微调；二期做「语义 JSON → 后端构造合法 XML」工具 |

## 四、后端设计

### 4.1 新增接口

统一前缀 `/api/browser-agent`，返回三段式 `Result<T>`（`code/message/data`），业务错误 HTTP 200。

#### POST `/api/browser-agent/complete`

无状态单次模型调用。

请求体：

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| messages | `List<ChatMessage>` | 是 | OpenAI 兼容消息数组（含 system/user/assistant/tool），1~200 条 |
| tools | `List<Map<String,Object>>` | 否 | 工具 JSON Schema 数组，来自 `/tools` + 前端本地工具；空则不启用 function calling |
| modelConfig | 对象 | 否 | `model/apiBase/apiKey` 可覆盖默认；不传用后端默认配置 |
| temperature / maxTokens | 数值 | 否 | 覆盖默认 |

响应 `data`：

| 字段 | 类型 | 说明 |
|------|------|------|
| text | String | 模型正文（可能为空，纯工具调用时） |
| toolCalls | `List<ToolCall>` | 模型要求的工具调用（`id/name/arguments`），无则空数组 |
| usage | TokenUsage | 本轮 token 用量 |
| model | String | 对外统一「YYL 模型」 |

实现要点：

1. Controller 直接复用 `LlmRequestExecutor.chat(ResolvedConfig, messages, tools)`，**不引入 AgentRegistry / IntentRouter / system-prompt**。
2. 为复用请求前重试（fallback / 回切），优先经由 `LlmChatClient` 暴露一个"单次调用"入口（如 `chatOnce(config, messages, tools)`）；如不合适则复制重试序列编排，不复制业务循环。
3. 入参校验：`messages` 非空且 ≤200；每条 message 的 `role` 属于 `system/user/assistant/tool`；`tool_calls`/`tool_call_id` 成对合法；单条 content 长度上限（防刷）；`tools` 数组元素必须是合法 JSON Schema（反序列化校验）。
4. 错误：模型调用失败 → `code=502` + 中文提示（不泄露真实模型名/key）；参数非法 → `code=400`。

#### GET `/api/browser-agent/tools`

返回后端可提供给前端的工具清单（前端把它与本地工具合并）。

返回 `data`：`List<BrowserAgentToolMeta>`

| 字段 | 说明 |
|------|------|
| name | 工具名（全局唯一，建议 `be_` 前缀，如 `be_kb_search`） |
| description | 能力描述 |
| inputSchema | JSON Schema 字符串 |
| source | `MCP` / `FUNCTION` / `KNOWLEDGE_BASE` |
| requiresAuth | 是否需要登录（知识库类必须为 true） |

实现要点：从 `ToolFactory` 过滤"前端可调用"白名单工具；知识库查询作为固定工具加入（复用 RAG 检索服务）。**不返回** `executor=FRONTEND` 的浏览器工具。

#### POST `/api/browser-agent/tools/execute`

执行一个后端工具。

| 字段 | 类型 | 说明 |
|------|------|------|
| name | String | 工具名，必须在白名单内 |
| arguments | Map | 参数对象 |

响应 `data`：`{ result: String }`（工具执行结果，作为 tool 消息内容回喂模型）。

实现要点：白名单校验 → 参数 JSON Schema 校验 → 鉴权/数据权限 → `ToolFactory` 执行或知识库查询；单工具超时；异常转 `code=4xx/5xx`。

### 4.2 白名单机制

`ToolDefinition` 增加标记 `browserCallable`（默认 false），只有标记的工具出现在 `/tools` 且可被 `/tools/execute` 执行。MCP 工具按其 server 配置决定是否开放；知识库查询按当前登录用户可见的知识库过滤。

### 4.3 日志与测试

1. 三个接口均记录关键日志（工具名、耗时、用户、成功/失败），不打印 prompt/key/敏感参数。
2. 单测：参数校验（空 messages、非法 role、超长、非法 schema）、白名单拦截、工具执行成功/失败、`complete` 单次调用不循环。
3. 集成测试按项目规范在 Docker 容器中进行。

## 五、前端设计（my-world）

### 5.1 分层

| 层 | 文件建议 | 职责 |
|----|----------|------|
| 状态层 | `src/features/agent/store/agent-store.ts` | 单例 store，`useSyncExternalStore` 订阅；注册/注销/查询/执行 |
| 工具层 | `src/features/agent/store/tool-types.ts` | 工具定义、`kind: business/component/backend` |
| 运行时 | `src/features/agent/agent-runtime.ts` | 工具循环：组装 messages、调 `/complete`、分流执行工具、追加 tool 消息、终止/取消 |
| 接口层 | `src/features/agent/browser-agent-api.ts` | 三个后端接口的 `apiFetch` 封装 |
| UI 层 | `src/features/agent/views/agent-panel.tsx` | 全局悬浮/抽屉面板：输入框、消息列表、状态、当前模块指示 |
| 接入层 | 各模块 `agent-tools.ts` | 定义并注册本模块/组件的工具 handler |

### 5.2 agentStore 契约（TypeScript 伪码）

```ts
type ToolKind = 'business' | 'component' | 'backend';

interface ToolHandler {
  name: string;
 kind: ToolKind;
  description: string;
 inputSchema: object;   // JSON Schema
 run: (args: Record<string, unknown>) => Promise<string> | string;
}

interface AgentStore {
  activeModule: string;                                  // 路由推断
  businessHandlers: Map<string, Map<string, ToolHandler>>; // module -> name -> handler
  componentHandlers: Map<string, ToolHandler>;            // 组件工具（单实例）
  registerBusiness(module: string, tools: ToolHandler[]): () => void;
  registerComponent(tools: ToolHandler[]): () => void;     // 返回注销函数，供 useEffect cleanup
  getAvailableTools(): ToolHandler[];                      // 当前模块业务 + 组件工具（+ 后端工具清单）
  executeTool(toolCall: { name: string; arguments: Record<string, unknown> }): Promise<string>;
}
```
> 注：上面代码块中误输入的两个特殊字符字段名不存在，实际只有 `kind` / `inputSchema` 两个字段；实现时以本注释为准。

执行路由规则：

1. `kind='backend'` → 调 `/api/browser-agent/tools/execute`。
2. `kind='business'` → 只查 `businessHandlers.get(activeModule)`；当前模块没有该工具则返回明确错误（如「OA Agent 不能操作 MES 功能」）。
3. `kind='component'` → 查 `componentHandlers`；页面没有对应组件实例则返回「当前页面没有可用组件实例」。

### 5.3 模块接入清单

| 模块 | 注入点（现状） | 注册的工具（一期） | kind |
|------|----------------|--------------------|------|
| univer | `UniverContext` + `univer-api.ts`（`setRangeValues` / `setCellValue` / `createWorkbookFromSnapshot`） | `univer_set_range`、`univer_create_sheet` | component |
| mes | `use-work-order-form` 等三个 hook 已有 `dispatch({kind:'fill'})` | `mes_fill_work_order`、`mes_fill_plan`、`mes_fill_inspection` | business |
| flowable | `BpmnViewerRef.saveXML/importXML` | `flowable_generate_bpmn_xml`（一期：模型输出 XML 骨架 + 人工微调） | business |
| oa | create/edit-*-dialog 表单 state | `oa_fill_leave`、`oa_fill_announcement`、`oa_fill_attendance` | business |

接入方式（以 MES 为例）：创建对话框挂载时 `useEffect(() => registerBusiness('mes', [{ name:'mes_fill_work_order', kind:'business', inputSchema, run: args => dispatch({kind:'fill', state: toFormState(args)}) }]), [])`，cleanup 调用返回的注销函数。表单状态与 reducer **不改**。

### 5.4 工具循环（agent-runtime）

```
用户提问
  → 组装 messages（systemPrompt 来自前端全局默认 + 模块覆盖 + 用户输入）
  →  tools = store.getAvailableTools() + 后端 /tools 清单
  →  POST /complete
  →  若返回 toolCalls:
       对每个 call：store.executeTool(call)（按 kind 分流）
       追加 assistant(tool_calls) + tool(tool_call_id, result) 消息
       回到 POST /complete（带最大轮数、超时、AbortController 取消）
     否则：展示 text
```

约束：最大轮数（默认 8）、单工具超时、取消按钮、错误回喂一次后终止；纯填充类任务不需要历史消息。

## 六、分阶段实施计划

1. **阶段一：后端中转接口**（`complete` + `tools` + `tools/execute` + 白名单 + 单测）。
2. **阶段二：前端 store + 运行时 + 面板**（框架搭好，先不接业务模块）。
3. **阶段三：垂直切片**——MES `mes_fill_work_order` 一个工具跑通端到端（用户提需求 → Agent 填出工单表单）。
4. **阶段四：横向推广**——OA 三个表单、univer 报表数据、flowable BPMN XML。
5. **阶段五：文档与迁移**——前端接入指南、旧链路灰度迁移；二期再做「语义 JSON → 合法 XML」工具与历史记忆接入。

## 七、验收标准

1. 四个模块均可通过全局 Agent 完成至少一种"减少人工操作"场景。
2. 业务能力隔离验证：OA 页面唤起 Agent 无法调用 MES 工具。
3. 组件能力共享验证：任意页面存在 univer 时，Agent 可调用 `univer_set_range`。
4. 启动/构建/测试通过（前端 `pnpm build` + vitest；后端 Maven 测试 + Docker 容器验证）。
5. 后端 `complete` 无状态：连续两次相同请求返回一致，不依赖 Redis 会话。
6. 无敏感信息泄露（日志/响应不含 key、真实模型名、越权数据）。
