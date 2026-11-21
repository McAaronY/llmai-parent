# 动态 Agent & 工具 & 智能对话 API

> 本文档面向**前端工程师**，描述后端面向前端的完整 REST 契约与典型交互流程。
>
> 覆盖范围：
> - 智能对话（普通对话 + 工具调用）
> - 工具执行位置（后端反射 / 前端浏览器执行）
> - 工具执行结果回喂（多轮 FRONTEND 工具链式）
> - Agent 动态 CRUD
> - 工具动态 CRUD（含 FRONTEND 模式）
> - 记忆 & 路由上下文
> - 会话与登录用户绑定 + 历史入库 + 模型名脱敏（2026-09-20 新增，
>   见 `docs/frontend/CHAT_HISTORY_USER_BINDING_REQUIREMENT.md`）
>
> 适用版本：v1.x（基于 `llmai-agent` 模块 2026-08-29 之后的提交）

---

## 1. 基础信息

| 项 | 值 |
|----|----|
| 基础 URL | `http://localhost:8081`（dev） / `https://your-prod-domain`（prod） |
| 鉴权 | `Authorization: Bearer <JWT>`（沿用项目既有 `bearerAuth` 方案） |
| Content-Type | `application/json`（除 GET 外） |
| 字符编码 | UTF-8 |

所有需要鉴权的接口在 Swagger UI 中已绑定 `bearerAuth` 方案，可在 `/swagger-ui.html` 直接调试。

---

## 2. 核心概念

### 2.1 智能对话链路

```
用户提问
   │
   ▼
意图识别 Agent（routerAgent）
   │  ┌──────────────────────────────────────────┐
   │  │ 用户可用的能力：                         │
   │  │ - chatAgent: 通用对话助手                │
   │  │ - newsAgent: 查询新闻                    │
   │  │ - systemAgent: 系统命令执行              │
   │  └──────────────────────────────────────────┘
   ▼  返回 [{intent, confidence, targetAgent, toolHint, message}]
按置信度逐个调用目标 Agent
   │
   ▼
Agent 调用 LLM + 工具循环
   │  ┌─ BACKEND 工具（默认）──→ 后端 Java 反射/lambda 执行
   │  ├─ FRONTEND 工具 ────────→ 透传 (id, name, args) 给前端
   │  └─ sync/async ───────────→ 顺序 / 线程池并行
   ▼
最终回答（含累计 token 用量 + LLM 调用明细）
```

### 2.1.1 指定 Agent 直连（`agent` 参数）

`POST /api/ai/chat` 有一个可选表单字段 `agent`：

| 传法 | 链路 | 什么时候用 |
|---|---|---|
| 不传 / 空 | 用户提问 → **意图识别** → 目标 Agent → 工具循环 | 自由对话入口（用户想说啥都行） |
| `agent=blogAgent`（任意已注册名字） | 用户提问 → **直接进该 Agent** → 工具循环 | 场景已经确定的页面，如博客编辑器。省一次大模型调用，也不会被路由误判 |

- 响应里的 `data.intents[0]` 会是 `{"intent":"manual","confidence":1.0,"targetAgent":"blogAgent",...}`，
  且 `data.calls` 里**没有** `__intent_router__` 那条（因为压根没走意图识别）。
- 名字不存在：HTTP 200 + `{"code":400,"message":"Agent 不存在: xxx，可用: [...]","data":null}`。
- 想拿到可用名字：`GET /api/agents`。

### 2.2 工具执行位置（executor）

每个工具有一个 `executor` 字段，决定 LLM 发起 `tool_call` 时由谁执行：

| 取值 | 行为 | 典型场景 |
|------|------|----------|
| `BACKEND`（默认） | 后端 Java 反射 / lambda 立即执行，结果回喂 LLM 继续推理 | 数据库查询、调用内部 API、执行系统命令、文件 IO |
| `FRONTEND` | 后端**不**执行，把 `(id, name, args)` 透传到响应里；前端在浏览器侧执行后回喂结果 | `navigator.clipboard`、`localStorage`、摄像头、麦克风、地理位置、`alert`/`confirm`、Web Bluetooth / USB 等浏览器 API |

`FRONTEND` 工具的设计动机：把"后端无法触及的能力"安全地接入 LLM 工具调用链——LLM 不需要关心执行环境，只负责"决定调用哪个工具 + 传什么参数"；前端把结果回喂后，LLM 继续推理直到给出最终回答。

### 2.3 会话（session）

当遇到任一 `FRONTEND` 工具时，LLM 工具循环会**立即暂停**，后端把当前中间态
（messages、config、llmTools、累计 token、当前轮次）存入 Redis，生成 `sessionId` 返回。
前端在浏览器侧执行工具后，通过 `POST /api/ai/chat/tools/callback` 把 `(sessionId, toolCallId, result)` 回喂，后端从 Redis 恢复会话、继续 LLM 推理。

- **TTL**：默认 5 分钟，每次命中自动续期
- **存储**：`Redis`（生产）/ `ConcurrentHashMap`（测试 / 无 Redis 时自动降级）
- **Redis Key**：`llmai:conv:session:<sessionId>`
- **终止**：LLM 给出最终回答时自动清理 session

---

## 3. 完整 OpenAPI 契约

```yaml
openapi: 3.1.0
info:
  title: AI Agent Dynamic Frontend API
  version: 1.0.0

servers:
  - url: http://localhost:8081
  - url: https://your-prod-domain

security:
  - bearerAuth: []

tags:
  - name: AI Agent
    description: 智能对话、Agent 与工具动态管理、FRONTEND 工具回喂

paths:

  # ==================== 1. 智能对话 ====================
  /api/ai/chat:
    get:
      tags: [AI Agent]
      summary: 智能对话（完整流程）
      description: |
        链路：用户提问 → 意图识别Agent → 目标Agent调用 → functionCall工具调用 → 最终回答。
        响应包含：本轮实际命中的 model、累计 token 用量、LLM 调用明细。
        若遇到 FRONTEND 工具：响应会多出 sessionId + pendingToolCalls，
        前端执行后用 POST /api/ai/chat/tools/callback 回喂。
      parameters:
        - name: query
          in: query
          required: true
          schema: { type: string }
          example: 把 "hello world" 复制到剪贴板
      responses:
        '200':
          description: 成功
          content:
            application/json:
              schema: { $ref: '#/components/schemas/ConversationAnswer' }
              examples:
                普通回答:
                  summary: 全部后端执行，直接返回文本
                  value:
                    intents:
                      - {intent: copy, confidence: 0.95, targetAgent: chatAgent, toolHint: fe_copy, message: ""}
                    answer: 已复制到剪贴板
                    model: qwen3.8-max
                    usage: {promptTokens: 120, completionTokens: 18, totalTokens: 138, cachedTokens: 80}
                    calls:
                      - {targetAgent: __intent_router__, result: {model: nvidia/nemotron-3-super-120b-a12b, text: ""}}
                      - {targetAgent: chatAgent, result: {model: qwen3.8-max, text: 已复制到剪贴板}}
                    pendingToolCalls: []
                    sessionId: null
                前端待执行:
                  summary: 遇到 FRONTEND 工具，循环暂停
                  value:
                    intents:
                      - {intent: copy, confidence: 0.95, targetAgent: chatAgent, toolHint: fe_copy, message: ""}
                    answer: |
                      ⏸️ 检测到需要前端执行的工具调用（共 1 个，会话 sessionId=c2baaed4-...），请按 pendingToolCalls 执行后回传结果。
                    model: qwen3.8-max
                    usage: {promptTokens: 30, completionTokens: 5, totalTokens: 35, cachedTokens: 0}
                    calls:
                      - {targetAgent: __intent_router__, result: {model: nvidia/nemotron-3-super-120b-a12b, text: ""}}
                      - {targetAgent: chatAgent, result: {model: qwen3.8-max, text: ""}}
                    pendingToolCalls:
                      - {id: cfe_1, name: fe_copy, arguments: '{"text":"hello world"}'}
                    sessionId: c2baaed4-5b03-48d0-9088-532834887205

  /api/ai/chat/tools/callback:
    post:
      tags: [AI Agent]
      summary: 前端工具执行结果回喂
      description: |
        当 /api/ai/chat 响应里出现 sessionId + pendingToolCalls 时，前端需在浏览器侧逐个执行 name(args)，
        拿到结果后逐个调用本接口。后端从 Redis 恢复会话，把 tool 结果回喂 LLM 继续推理，
        直到最终回答（清空 sessionId）或再次遇到 FRONTEND 工具（返回新一批 pendingToolCalls）。
      requestBody:
        required: true
        content:
          application/json:
            schema: { $ref: '#/components/schemas/ToolCallbackRequest' }
            example:
              sessionId: c2baaed4-5b03-48d0-9088-532834887205
              toolCallId: cfe_1
              result: "ok"
      responses:
        '200':
          description: 成功（返回的 ConversationAnswer 要么是终态，要么又有 pending）
          content:
            application/json:
              schema: { $ref: '#/components/schemas/ConversationAnswer' }
        '400':
          description: sessionId / toolCallId 缺失或会话已过期
          content:
            application/json:
              example: {error: "会话不存在或已过期: xxx"}

  /api/ai/chat/session/{sessionId}:
    delete:
      tags: [AI Agent]
      summary: 主动放弃会话
      description: 不再需要某个 sessionId 时可调用本接口主动清理；Redis 也会在 TTL 后自动过期。
      parameters:
        - name: sessionId
          in: path
          required: true
          schema: { type: string }
      responses:
        '200':
          description: 成功
          content:
            application/json:
              schema: { $ref: '#/components/schemas/CommonResponse' }
              example: {code: 0, message: "会话已放弃: c2baaed4-..."}

  # ==================== 2. Agent 管理 ====================
  /api/agents:
    get:
      tags: [AI Agent]
      summary: 查看全部已注册 Agent
      description: 启动时从 yml 引导的 + 运行时通过 POST /api/agents 动态创建的
      responses:
        '200':
          description: 成功
          content:
            application/json:
              schema:
                type: array
                items: { $ref: '#/components/schemas/AgentView' }
    post:
      tags: [AI Agent]
      summary: 动态新建 Agent
      description: 通过建造者模式创建并注册，立即生效。同名会覆盖。
      requestBody:
        required: true
        content:
          application/json:
            schema: { $ref: '#/components/schemas/CreateAgentRequest' }
      responses:
        '200':
          description: 成功
          content:
            application/json:
              schema: { $ref: '#/components/schemas/CommonResponse' }
              example: {code: 0, message: "Agent 已注册: chatAgent"}

  /api/agents/{name}:
    delete:
      tags: [AI Agent]
      summary: 注销 Agent
      parameters:
        - name: name
          in: path
          required: true
          schema: { type: string }
      responses:
        '200':
          description: 成功
          content:
            application/json:
              schema: { $ref: '#/components/schemas/CommonResponse' }
              examples: {成功: {code: 0, removed: true}, 不存在: {code: 404, removed: false}}

  # ==================== 3. 工具管理 ====================
  /api/tools:
    get:
      tags: [AI Agent]
      summary: 查看函数工厂中的全部工具
      description: 含 @AgentTool 注解扫描 + 动态注册
      responses:
        '200':
          description: 成功
          content:
            application/json:
              schema:
                type: array
                items: {type: string, description: "格式: {name}: {description}"}
              example: ["ProcessSystem: 执行系统命令", "fe_copy: 复制到剪贴板（前端执行）"]
    post:
      tags: [AI Agent]
      summary: 动态注册工具函数
      description: |
        与 @AgentTool 注解扫描的工具一起收进函数工厂。
        executor=FRONTEND 时 LLM 调用该工具不会后端执行 handler, 而是透传给前端。
      requestBody:
        required: true
        content:
          application/json:
            schema: { $ref: '#/components/schemas/CreateToolRequest' }
            examples:
              后端工具:
                summary: BACKEND（默认）：后端 lambda 执行
                value:
                  name: demo_tool
                  description: 演示用自定义工具
                  schemaJson: '{"type":"object","properties":{"input":{"type":"string"}}}'
                  allowedAgents: [agent_01]
                  sync: true
                  executor: BACKEND
                  fixedResult: '{"result":"hello demo"}'
              前端工具:
                summary: FRONTEND：浏览器/客户端侧执行
                value:
                  name: fe_copy
                  description: 复制文本到剪贴板
                  schemaJson: '{"type":"object","properties":{"text":{"type":"string","description":"要复制的文本"}},"required":["text"]}'
                  allowedAgents: [chatAgent]
                  sync: false
                  executor: FRONTEND
      responses:
        '200':
          description: 成功
          content:
            application/json:
              schema: { $ref: '#/components/schemas/CommonResponse' }
              example: {code: 0, message: "工具已注册: fe_copy", executor: "FRONTEND"}

  # ==================== 4. 记忆 ====================
  /api/memory/{agentKey}:
    get:
      tags: [AI Agent]
      summary: 获取指定 Agent 的对话记忆
      parameters:
        - {name: agentKey, in: path, required: true, schema: {type: string}}
      responses:
        '200':
          description: 成功
          content:
            application/json:
              schema:
                type: array
                items: { $ref: '#/components/schemas/MemoryEntry' }
    delete:
      tags: [AI Agent]
      summary: 清除指定 Agent 的对话记忆
      parameters:
        - {name: agentKey, in: path, required: true, schema: {type: string}}
      responses:
        '200':
          description: 成功
          content: {text/plain: {schema: {type: string}, example: "记忆已清除: chatAgent"}}

  # ==================== 5. 路由上下文 ====================
  /ai/intent/history:
    delete:
      tags: [AI Agent]
      summary: 清除意图识别的路由上下文
      description: 清空 IntentRouter 内部记录的 (用户问题, 命中 Agent) 上下文
      responses:
        '200':
          description: 成功
          content: {text/plain: {schema: {type: string}, example: "意图路由上下文已清除"}}

components:
  securitySchemes:
    bearerAuth: {type: http, scheme: bearer, bearerFormat: JWT}

  schemas:

    # ---------- 通用 ----------
    CommonResponse:
      type: object
      required: [code, message]
      properties:
        code: {type: integer, example: 0, description: "0=成功, 其它=失败"}
        message: {type: string}
        removed: {type: boolean, description: "仅 DELETE /api/agents/{name}"}
        executor: {type: string, enum: [BACKEND, FRONTEND], description: "仅 POST /api/tools"}

    # ---------- 智能对话 ----------
    ConversationAnswer:
      type: object
      required: [intents, answer, model, usage, calls, pendingToolCalls, sessionId]
      properties:
        intents:
          type: array
          description: 意图识别结果，按置信度从高到低排序
          items: { $ref: '#/components/schemas/RouteResult' }
        answer:
          type: string
          description: 最终输出给用户的回答。若包含 pendingToolCalls，文本末尾会拼接前端执行提示
        model:
          type: string
          nullable: true
          description: 本次 ask 主要命中的模型（取第一个成功的 Agent 调用）
          example: qwen3.8-max
        usage: { $ref: '#/components/schemas/TokenUsage' }
        calls:
          type: array
          description: 本次 ask 内的 LLM 调用明细（按调用顺序）
          items: { $ref: '#/components/schemas/LlmCall' }
        pendingToolCalls:
          type: array
          description: 需要前端执行的工具调用列表。空数组表示本轮无需前端介入
          items: { $ref: '#/components/schemas/PendingToolCall' }
        sessionId:
          type: string
          nullable: true
          description: |
            本次 ask 创建/恢复的会话 ID。
            出现 pendingToolCalls 时必须带回这个 ID，前端回喂时使用；
            LLM 给出最终回答后会被自动清理（响应里为 null）。

    RouteResult:
      type: object
      description: |
        5 字段由大模型返回；model/usage 是后端运行时填充（@JsonIgnore，不在 JSON 里）。
        客户端只需关注前 5 个字段。
      required: [intent, confidence, targetAgent, toolHint, message]
      properties:
        intent: {type: string, example: agent_route}
        confidence: {type: number, format: double, example: 0.95}
        targetAgent: {type: string, example: chatAgent}
        toolHint: {type: string, example: queryWeather, description: "工具名或 none"}
        message: {type: string, example: ""}

    TokenUsage:
      type: object
      description: 本次 ask 全部 LLM 调用的累计 token
      properties:
        promptTokens: {type: integer, nullable: true, example: 120}
        completionTokens: {type: integer, nullable: true, example: 18}
        totalTokens: {type: integer, nullable: true, example: 138}
        cachedTokens: {type: integer, nullable: true, example: 80, description: "缓存命中 token，供应商不返回时为 null"}

    LlmCall:
      type: object
      properties:
        targetAgent:
          type: string
          description: 调用来源 Agent。意图识别固定为 __intent_router__
          example: chatAgent
        result: { $ref: '#/components/schemas/LlmResultLite' }

    LlmResultLite:
      type: object
      description: LlmResult 的前端精简视图
      properties:
        text: {type: string}
        model: {type: string, nullable: true, example: qwen3.8-max}
        usage: { $ref: '#/components/schemas/TokenUsage' }
        pendingToolCalls:
          type: array
          items: { $ref: '#/components/schemas/PendingToolCall' }

    PendingToolCall:
      type: object
      description: 需要前端执行的工具调用
      required: [id, name, arguments]
      properties:
        id: {type: string, example: cfe_1, description: "OpenAI tool_call.id,前端回喂时关联"}
        name: {type: string, example: fe_copy, description: "工具函数名,与 @AgentTool.name() 一致"}
        arguments:
          type: string
          description: "工具入参原始 JSON 字符串（前端应原样 JSON.parse 执行,不要自行包装）"
          example: '{"text":"hello world"}'

    ToolCallbackRequest:
      type: object
      required: [sessionId, toolCallId]
      properties:
        sessionId: {type: string, example: c2baaed4-5b03-48d0-9088-532834887205}
        toolCallId: {type: string, example: cfe_1}
        result:
          type: string
          description: 前端在浏览器侧执行 FRONTEND 工具后的结果（任意字符串,会作为 tool 角色消息体回传）
          example: "ok"

    # ---------- Agent ----------
    CreateAgentRequest:
      type: object
      required: [name]
      properties:
        name: {type: string, example: chatAgent}
        description: {type: string, example: "通用对话助手", description: "供意图识别用的能力描述"}
        systemPrompt: {type: string, example: "你是简洁准确的助手"}
        tools:
          type: array
          description: 绑定的工具名列表。空数组表示该 Agent 可用全部工具
          items: {type: string}
          example: [queryWeather, fe_copy]
        routeExample:
          type: string
          description: |
            路由 few-shot 示例，格式：用户问题=>工具名或none
            例: "帮我写一首关于春天的诗=>none"
          example: "今天北京天气如何=>queryWeather"
        ragMetadata:
          type: object
          additionalProperties: true
        mcpMetadata:
          type: object
          additionalProperties: true
        memoryEnabled: {type: boolean, default: true}

    AgentView:
      type: object
      properties:
        name: {type: string}
        description: {type: string}
        systemPrompt: {type: string}
        tools: {type: array, items: {type: string}}
        ragMetadata: {type: object, additionalProperties: true}
        mcpMetadata: {type: object, additionalProperties: true}

    # ---------- 工具 ----------
    CreateToolRequest:
      type: object
      required: [name]
      properties:
        name: {type: string, example: fe_copy}
        description: {type: string, example: "复制文本到剪贴板"}
        schemaJson:
          type: string
          description: "JSON Schema 字符串形式（注意是字符串,不是对象）"
          example: '{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}'
        allowedAgents:
          type: array
          description: 允许使用本工具的 Agent 名称列表。空数组 = 全局可用
          items: {type: string}
          example: [chatAgent]
        sync: {type: boolean, default: false, description: "true=同步顺序执行; false=异步线程池并行"}
        executor:
          type: string
          enum: [BACKEND, FRONTEND]
          default: BACKEND
          description: |
            BACKEND: 后端 lambda 反射调用（fixedResult 会包成 lambda）。
            FRONTEND: 大模型调用时不会后端执行, 把 (id, name, args) 透传到 pendingToolCalls。
        fixedResult:
          type: string
          description: "BACKEND 工具的固定返回值。FRONTEND 工具此处填什么都会被忽略"
          example: '{"result":"hello demo"}'

    # ---------- 记忆 ----------
    MemoryEntry:
      type: object
      properties:
        role: {type: string, enum: [user, assistant, system, tool]}
        content: {type: string}
        timestamp: {type: string, format: date-time}
```

---

## 4. 端到端交互示例

### 4.1 普通对话（所有工具后端执行）

```bash
# 请求
GET /api/ai/chat?query=北京今天天气怎么样
Authorization: Bearer eyJ...

# 响应（简化）
{
  "intents": [
    {"intent": "weather", "confidence": 0.95, "targetAgent": "chatAgent", "toolHint": "queryWeather", "message": ""}
  ],
  "answer": "北京今天晴，气温25度。",
  "model": "qwen3.8-max",
  "usage": {"promptTokens": 120, "completionTokens": 18, "totalTokens": 138, "cachedTokens": 80},
  "calls": [...],
  "pendingToolCalls": [],
  "sessionId": null
}
```

直接展示 `answer` 即可。

### 4.2 前端工具（FRONTEND 模式）

#### Step 1: 注册一个前端工具

```bash
POST /api/tools
Content-Type: application/json

{
  "name": "fe_copy",
  "description": "复制文本到剪贴板",
  "schemaJson": "{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\",\"description\":\"要复制的文本\"}},\"required\":[\"text\"]}",
  "allowedAgents": ["chatAgent"],
  "sync": false,
  "executor": "FRONTEND"
}
```

注意：`FRONTEND` 模式下不需要 `fixedResult`，后端永远不会调用它。

#### Step 2: 注册 chatAgent 绑定该工具

```bash
POST /api/agents
Content-Type: application/json

{
  "name": "chatAgent",
  "description": "通用对话助手，擅长把用户说的话复制到剪贴板",
  "systemPrompt": "你是一个简洁的助手。如果用户说要把某段文字复制到剪贴板，调用 fe_copy 工具。",
  "tools": ["fe_copy"],
  "routeExample": "把 hello 复制到剪贴板=>fe_copy",
  "memoryEnabled": true
}
```

#### Step 3: 触发对话

```bash
GET /api/ai/chat?query=把%20%22hello%20world%22%20复制到剪贴板
Authorization: Bearer eyJ...
```

响应（关键字段）：

```json
{
  "intents": [
    {"intent": "copy", "confidence": 0.95, "targetAgent": "chatAgent", "toolHint": "fe_copy", "message": ""}
  ],
  "answer": "\n⏸️ 检测到需要前端执行的工具调用（共 1 个，会话 sessionId=c2baaed4-...），请按 pendingToolCalls 执行后回传结果。",
  "model": "qwen3.8-max",
  "usage": {"promptTokens": 30, "completionTokens": 5, "totalTokens": 35, "cachedTokens": 0},
  "calls": [
    {"targetAgent": "__intent_router__", "result": {"text": "", "model": "nvidia/nemotron-3-super-120b-a12b"}},
    {"targetAgent": "chatAgent",         "result": {"text": "", "model": "qwen3.8-max"}}
  ],
  "pendingToolCalls": [
    {"id": "cfe_1", "name": "fe_copy", "arguments": "{\"text\":\"hello world\"}"}
  ],
  "sessionId": "c2baaed4-5b03-48d0-9088-532834887205"
}
```

#### Step 4: 前端在浏览器侧执行 + 回喂

```bash
POST /api/ai/chat/tools/callback
Content-Type: application/json

{
  "sessionId": "c2baaed4-5b03-48d0-9088-532834887205",
  "toolCallId": "cfe_1",
  "result": "ok"
}
```

终态响应：

```json
{
  "intents": [],
  "answer": "已成功复制到剪贴板。",
  "model": "qwen3.8-max",
  "usage": {"promptTokens": 70, "completionTokens": 15, "totalTokens": 85, "cachedTokens": 5},
  "calls": [
    {"targetAgent": "chatAgent", "result": {"text": "已成功复制到剪贴板。", "model": "qwen3.8-max"}}
  ],
  "pendingToolCalls": [],
  "sessionId": null
}
```

### 4.3 链式前端工具（LLM 一次需要多次前端执行）

```
Step 1: ask → pendingToolCalls: [cfe_1 (fe_copy)]
Step 2: callback(cfe_1) → pendingToolCalls: [cfe_2 (fe_localStorage)]
Step 3: callback(cfe_2) → 终态 answer, sessionId=null
```

每个 step 响应里 `sessionId` 保持不变，直到 LLM 给出最终回答才被清空。

### 4.4 主动放弃会话

```bash
DELETE /api/ai/chat/session/c2baaed4-5b03-48d0-9088-532834887205
```

---

## 5. 前端集成指南

### 5.1 TypeScript 类型定义

```ts
// types/agent.ts

export interface RouteResult {
  intent: string;
  confidence: number;
  targetAgent: string;
  toolHint: string;
  message: string;
}

export interface TokenUsage {
  promptTokens: number | null;
  completionTokens: number | null;
  totalTokens: number | null;
  cachedTokens: number | null;
}

export interface PendingToolCall {
  id: string;
  name: string;
  /** 原始 JSON 字符串，前端应 JSON.parse 后使用 */
  arguments: string;
}

export interface LlmResultLite {
  text: string;
  model: string | null;
  usage: TokenUsage;
  pendingToolCalls: PendingToolCall[];
}

export interface LlmCall {
  targetAgent: string;
  result: LlmResultLite;
}

export interface ConversationAnswer {
  intents: RouteResult[];
  answer: string;
  model: string | null;
  usage: TokenUsage;
  calls: LlmCall[];
  pendingToolCalls: PendingToolCall[];
  /** 出现 pendingToolCalls 时必填；终态时为 null */
  sessionId: string | null;
}

export interface CreateAgentRequest {
  name: string;
  description?: string;
  systemPrompt?: string;
  tools?: string[];
  routeExample?: string;
  ragMetadata?: Record<string, unknown>;
  mcpMetadata?: Record<string, unknown>;
  memoryEnabled?: boolean;
}

export interface CreateToolRequest {
  name: string;
  description?: string;
  /** JSON Schema 字符串（注意是字符串） */
  schemaJson?: string;
  allowedAgents?: string[];
  sync?: boolean;
  /** BACKEND | FRONTEND，默认 BACKEND */
  executor?: 'BACKEND' | 'FRONTEND';
  /** BACKEND 工具的固定返回值；FRONTEND 工具忽略 */
  fixedResult?: string;
}
```

### 5.2 React Hook 范例

```tsx
// hooks/useAgentChat.ts
import { useState, useCallback } from 'react';
import type { ConversationAnswer, PendingToolCall } from '@/types/agent';

interface UseAgentChatOptions {
  /** 工具名 → 浏览器侧执行器 */
  frontendExecutors: Record<string, (args: any) => Promise<string> | string>;
  baseUrl?: string;
  token: string;
}

export function useAgentChat({
  frontendExecutors,
  baseUrl = '/api',
  token,
}: UseAgentChatOptions) {
  const [data, setData] = useState<ConversationAnswer | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const ask = useCallback(async (query: string) => {
    setLoading(true);
    setError(null);
    try {
      // 1) 发起对话
      let res = await chat(query, null, baseUrl, token);
      // 2) 如果有 pending, 逐个执行 + 回喂, 直到终态
      while (res.pendingToolCalls.length > 0 && res.sessionId) {
        const sessionId = res.sessionId;
        for (const call of res.pendingToolCalls) {
          const args = JSON.parse(call.arguments);
          const executor = frontendExecutors[call.name];
          if (!executor) {
            throw new Error(`未注册的前端工具: ${call.name}`);
          }
          const result = await executor(args);
          res = await callback(sessionId, call.id, result, baseUrl, token);
          if (res.pendingToolCalls.length === 0) break;
        }
      }
      setData(res);
      return res;
    } catch (e: any) {
      setError(e.message);
      throw e;
    } finally {
      setLoading(false);
    }
  }, [frontendExecutors, baseUrl, token]);

  const discard = useCallback(async (sessionId: string) => {
    await fetch(`${baseUrl}/api/ai/chat/session/${encodeURIComponent(sessionId)}`, {
      method: 'DELETE',
      headers: { Authorization: `Bearer ${token}` },
    });
  }, [baseUrl, token]);

  return { data, loading, error, ask, discard };
}

async function chat(
  query: string,
  sessionId: string | null,
  baseUrl: string,
  token: string,
): Promise<ConversationAnswer> {
  const url = `${baseUrl}/api/ai/chat?query=${encodeURIComponent(query)}`;
  const resp = await fetch(url, { headers: { Authorization: `Bearer ${token}` } });
  if (!resp.ok) throw new Error(`chat ${resp.status}`);
  return resp.json();
}

async function callback(
  sessionId: string,
  toolCallId: string,
  result: string,
  baseUrl: string,
  token: string,
): Promise<ConversationAnswer> {
  const resp = await fetch(`${baseUrl}/api/ai/chat/tools/callback`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${token}`,
    },
    body: JSON.stringify({ sessionId, toolCallId, result }),
  });
  if (!resp.ok) throw new Error(`callback ${resp.status}: ${await resp.text()}`);
  return resp.json();
}
```

### 5.3 注册一组浏览器工具

```tsx
const frontendExecutors = {
  // 剪贴板
  fe_copy: async (args: { text: string }) => {
    await navigator.clipboard.writeText(args.text);
    return 'ok';
  },

  // localStorage
  fe_localstorage_get: (args: { key: string }) => {
    return localStorage.getItem(args.key) ?? '';
  },
  fe_localstorage_set: (args: { key: string; value: string }) => {
    localStorage.setItem(args.key, args.value);
    return 'ok';
  },

  // 地理位置
  fe_geolocation: () =>
    new Promise<string>((resolve) => {
      navigator.geolocation.getCurrentPosition(
        (pos) =>
          resolve(
            JSON.stringify({
              lat: pos.coords.latitude,
              lng: pos.coords.longitude,
            }),
          ),
        (err) => resolve(`error: ${err.message}`),
      );
    }),

  // 弹窗确认
  fe_confirm: (args: { message: string }) => {
    return window.confirm(args.message) ? 'yes' : 'no';
  },
};
```

### 5.4 在 UI 中显示 token 消耗

```tsx
function ChatFooter({ data }: { data: ConversationAnswer }) {
  const u = data.usage;
  const billable =
    (u.promptTokens ?? 0) - (u.cachedTokens ?? 0) + (u.completionTokens ?? 0);
  return (
    <div className="chat-footer">
      <span>model: {data.model}</span>
      <span>
        in: {u.promptTokens ?? '?'} (cache: {u.cachedTokens ?? 0})
        | out: {u.completionTokens ?? '?'}
        | billable: {billable}
        | total: {u.totalTokens ?? '?'}
      </span>
      {data.calls.length > 1 && (
        <span>{data.calls.length} LLM calls</span>
      )}
    </div>
  );
}
```

---

## 6. 关键设计要点

### 6.1 LLM 工具循环暂停时机

```
call LLM
   ↓
解析 response: assistantMsg = (content, toolCalls)
   ↓
情况 A: content 非空 && toolCalls 为空 → 最终回答，写记忆，返回
情况 B: toolCalls 非空
   ↓
   invokeAll(toolCalls, pendingCollector)
   ↓
   pendingCollector 里有内容? ──── 是 ──→ 立即 break，返回 pauseState
       │                                  （不再送下一轮 LLM）
       ↓ 否
   把 tool 结果追加进 messages
   ↓
   继续下一轮 LLM
```

**关键点**：`invokeAll` 对 `FRONTEND` 工具**完全跳过 handler**，生成占位文本"本工具由前端执行(id=xxx)，请等待前端回传结果后继续。"——这个占位文本**不会被喂回 LLM**（因为循环在那一刻已经 break）。

### 6.2 重入安全

`runToolLoop` 接受 `startRound` 参数，resume 时从上次中断的 `round+1` 继续，避免单次会话的工具循环超过 `MAX_TOOL_ROUNDS=8`。同时 `usedTools` 列表在 resume 时从 `AgentRegistry` 重新计算（防止 Agent 工具配置变更后不一致）。

### 6.3 消息历史连续性

resume 时把"前端结果"作为 `tool` 角色消息按 `toolCallId` 追加进 `messages`，LLM 完全无感（只看到一次正常的 tool 调用结果）。这保证了多轮 FRONTEND 工具能像普通 BACKEND 工具一样自然衔接。

### 6.4 链路安全

- 任何环节抛异常 → `sessionStore.delete(sessionId)` 清理 Redis
- TTL 默认 5 分钟，每次命中自动续期
- `loadAndTouch` 保证前端多次 tool 调用间隔较长不会丢会话
- resume 不存在的 sessionId 抛 `IllegalArgumentException`（HTTP 400）

### 6.5 路由级"记忆"

`IntentRouter` 内部用专用 key `__intent_router__` 记录 `(用户原问题 → 命中 targetAgent)`，下次识别时拼到 system prompt 末尾，**仅记 input + 命中的 agent，不记中间对话**，帮助大模型保持路由一致性、减少幻觉。容量由 `llm.memory-max-rounds` 控制。

### 6.6 Token 用量字段语义

| 字段 | 含义 |
|------|------|
| `promptTokens` | 累计输入 token（含所有工具调用循环的 messages） |
| `completionTokens` | 累计输出 token（所有 assistant 回复） |
| `totalTokens` | `promptTokens + completionTokens`（部分供应商直接返回） |
| `cachedTokens` | 缓存命中 token（部分供应商如 OpenAI / 阿里百炼 / DeepSeek 返回在 `prompt_tokens_details.cached_tokens`，缺失时为 null） |
| **可计费** | `promptTokens - cachedTokens + completionTokens` |

---

## 7. 错误码与排查

| 场景 | 现象 | 排查 |
|------|------|------|
| `bearerAuth` 缺失 | HTTP 401 | 确认请求带 `Authorization: Bearer ...` |
| `sessionId` 缺失/已过期 | HTTP 400 "会话不存在或已过期: xxx" | 检查 sessionId 是否拼写正确；TTL 默认 5 分钟；超时请重新调 `/api/ai/chat` |
| `toolCallId` 缺失 | HTTP 400 "toolCallId 不能为空" | 检查 pendingToolCalls 数组非空 |
| LLM 不可用 | `answer: "抱歉，我暂时无法处理..."` | 检查 `llm.*` 配置与 API Key；查 `app.log` 里的 `❌ [LLM响应-*]` |
| Agent 不存在 | `answer: "系统未配置可用的处理智能体..."` | 调 `GET /api/agents` 确认 Agent 已注册 |
| 工具 schema 非法 | POST `/api/tools` 返回 500 "非法的工具 Schema JSON" | 用 `JSON.parse(schemaJson)` 在前端先校验 |

---

## 8. 测试覆盖

- **`llmai-agent` 模块 51 个测试**，覆盖：
  - IntentRouter（含路由上下文历史）
  - ToolFactory（含 BACKEND / FRONTEND 工具执行）
  - LlmChatClient（含多轮工具调用 + token 累计 + 暂停）
  - AiConversationService（含普通对话 + 首次中断 + 链式前端 + 终态 + 异常清理）
  - ConversationSessionStore（内存版序列化往返）

- 端到端覆盖：
  - 首次 ask 遇 FRONTEND → sessionId 生成 + pendingToolCalls 透出 + store 持久化
  - resume 回喂 → 继续推理 + 终态清理
  - 链式前端工具 → 同一 sessionId 累积 + 累计 token 正确
  - resume 不存在的 sessionId → 抛 `IllegalArgumentException`
  - discardSession → 立即清理 + 后续 resume 失败

---

## 9. 部署 & 配置

### 9.1 必需配置（application.yml）

```yaml
spring:
  data:
    redis:
      host: ${REDIS_HOST:localhost}
      port: ${REDIS_PORT:6387}
      password: ${REDIS_PASSWORD:}

llmai:
  llm:
    # 全局默认 LLM 配置
    base-url: https://...
    api-key: ${LLM_API_KEY}
    default-model: qwen3.8-max
```

### 9.2 服务依赖

| 依赖 | 是否必需 | 用途 |
|------|----------|------|
| Redis 7.x | 强烈推荐 | 生产环境存储 LLM 工具循环中间态。无 Redis 时自动降级为内存版（**仅适合开发/测试**，重启会丢失会话） |
| MySQL 8.x | 必需 | 项目本身依赖 |
| LLM 供应商 API | 必需 | OpenAI / Anthropic / 阿里百炼 / 腾讯混元 / 自建 vLLM 等任意 OpenAI 兼容协议 |

### 9.3 调优参数

| 配置 | 默认 | 说明 |
|------|------|------|
| `llm.memory-max-rounds` | 10 | 业务 Agent 记忆最大轮数 / IntentRouter 路由上下文最大轮数 |
| `MAX_TOOL_ROUNDS`（代码） | 8 | 工具循环最大轮次（防止死循环） |
| Session TTL（代码） | 5 分钟 | `ConversationSessionStore.DEFAULT_TTL_SECONDS` |
| `llm.http.client-type` | `jdk` | LLM HTTP 客户端：`jdk` 或 `okhttp` |

---

## 10. 完整端到端流程图

```
┌─────────┐                 ┌──────────┐                ┌──────────────┐
│ Browser │                 │  Backend │                │     LLM      │
└────┬────┘                 └────┬─────┘                └──────┬───────┘
     │                           │                              │
     │ GET /api/ai/chat?query=...    │                              │
     ├──────────────────────────>│                              │
     │                           │ IntentRouter 调 LLM          │
     │                           ├─────────────────────────────>│
     │                           │<─────────────────────────────┤
     │                           │ 解析 routes                  │
     │                           │ runWithToolsResult(chatAgent)│
     │                           │  LLM 调工具?                 │
     │                           ├─────────────────────────────>│
     │                           │<─────────────────────────────┤
     │                           │ invokeAll(assistant.toolCalls)│
     │                           │   ┌─ BACKEND → 反射执行       │
     │                           │   └─ FRONTEND → pending+=…   │
     │                           │ pending 不空?                 │
     │                           │   └─→ 持久化 session         │
     │                           │       立即 break 循环         │
     │<──────────────────────────┤                              │
     │ {answer:"⏸️...",          │                              │
     │  sessionId:"c2b...",      │                              │
     │  pendingToolCalls:[…]}    │                              │
     │                           │                              │
     │ (前端浏览器侧执行 fe_copy)│                              │
     │ navigator.clipboard.writeText("hello")                   │
     │                           │                              │
     │ POST /api/ai/chat/tools/callback {sessionId, toolCallId, result:"ok"} │
     ├──────────────────────────>│                              │
     │                           │ loadAndTouch(sessionId)       │
     │                           │ messages += tool 消息         │
     │                           │ continueToolLoop(...)         │
     │                           │   从 round+1 继续             │
     │                           │   再次调 LLM                  │
     │                           ├─────────────────────────────>│
     │                           │<─────────────────────────────┤
     │                           │ 终态 → 清理 session           │
     │<──────────────────────────┤                              │
     │ {answer:"已成功复制...",   │                              │
     │  sessionId: null,         │                              │
     │  pendingToolCalls: []}    │                              │
     │                           │                              │
```

---

## 11. 变更历史

| 日期 | 版本 | 变更 |
|------|------|------|
| 2026-08-29 | 1.0 | 初版：FRONTEND 工具 + 会话回喂 + 路由上下文 + token 统计 + 动态 Agent/工具 |
