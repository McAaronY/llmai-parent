# AI 文件上传对话与 LLM 模型供应商管理需求文档

> 版本：v0.2（2026-09-14 返工版）  
> 范围：`/api/ai/chat` 文件上传、模型供应商后台管理、Agent 与供应商关系、上下文记忆一致性验证。

## 1. 背景与问题

上一版实现存在以下不符合预期的点：

1. 将 `llm.agents` 的 Agent 配置键当成了“模型供应商列表”，但模型供应商应当是独立配置集合。
2. 当前模型查询只展示单个 Agent，没有展示“现在所有 Agent 正在使用哪个供应商”。
3. Agent 切换模型供应商的接口语义不清晰，未体现 Agent 与 provider 的关系。
4. 没有把模型供应商所需字段纳入 provider 配置：`base-url`、`api-key`、`default-model`、`default-temperature`、`default-max-tokens`、记忆系统配置、语义记忆配置、`http-client-type`。
5. 没有生成需求文档。
6. 需要检查文件上传 `/api/ai/chat` 与纯文本 `/api/ai/chat` 是否共用同一套上下文记忆。

## 2. 需求目标

### 2.1 AI 对话文件上传

- `/api/ai/chat` 统一保留 POST 请求。文本可以传 `description`（推荐）或旧字段 `query`；文件通过 `multipart/form-data` 的 `file` 字段上传。
- 文件描述和文件内容会一起提交给当前会话的模型链路。
- 上传文件需要落盘保存，并保留本地路径，后续 Agent / 工具可以读取该路径。
- 支持文本、图片、PDF、视频、其他二进制文件：
  - 文本文件：读取有限长度正文，作为 `text` 附件提交给模型。
  - 图片文件：小图转 `image_url` data URL，作为多模态附件提交给模型。
  - PDF / 视频 / 二进制：当前服务不内置解析库，不直接抽取正文，只保存路径并把路径、类型、大小写进会话摘要。
- 文件上传与纯文本对话必须使用同一个 `sessionId` / `memorySessionId` 记忆体系。

### 2.2 LLM 模型供应商管理

需要区分两类概念：

| 概念 | 配置位置 | 含义 |
|---|---|---|
| Agent | `llm.agents.<agentName>`、`AgentRegistry` | 业务能力、工具、提示词、路由示例、是否启用记忆 |
| Model Provider | `llm.model-providers.<providerName>`、`ModelProviderRegistry` | 模型供应商连接参数和默认运行参数 |

后台接口必须提供：

1. 查询当前所有 Agent 正在使用的模型供应商。
2. 查询模型供应商列表，不能返回 Agent 列表。
3. 新增 / 覆盖模型供应商。
4. 指定 Agent 切换到某个模型供应商。

## 3. 模型供应商字段

模型供应商支持以下字段，字段留空时继承全局 `llm.*` 配置：

```yaml
llm:
  model-providers:
    aliyun:
      base-url: https://ws-mvkscjtwi3tbgq2i.cn-beijing.maas.aliyuncs.com/compatible-mode/v1
      api-key: ${LLM_API_KEY:}
      default-model: qwen3.8-flash
      default-temperature: 0.1
      default-max-tokens: 4096

      # ===== 记忆系统配置 =====
      memory-enabled: true
      memory-max-rounds: 10
      # 记忆存储实现：memory = 进程内（单实例开发环境）/ redis = 多实例共享、重启不丢
      memory-store: memory
      # 记忆实体在 Redis 里的存活时间（秒），仅 memory-store=redis 时生效（默认 7 天）
      memory-ttl-seconds: 604800

      # ===== 语义记忆 =====
      semantic-memory:
        enabled: true
        async-enabled: true
        max-facts: 8
        max-chars: 400
        max-summary-chars: 2000
        max-turns: 20
        max-history-facts: 30
        max-history-chars: 4000
        async-config-key: ""

      http-client-type: okhttp
```

运行时始终至少存在一个 provider：

- `default`：由全局 `llm.*` 和全局 `llm.semantic-memory.*` 生成。

## 4. Admin API 契约

所有接口位于 `/api/admin/llm`，沿用项目统一响应：

```json
{
  "code": 200,
  "message": "ok",
  "data": { ... }
}
```

权限：`/api/admin/**` 需要 ADMIN 角色。

### 4.1 查看当前 Agent 使用的供应商

`GET /api/admin/llm/current`

返回所有 Agent：

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "agentCount": 3,
    "defaultProvider": "default",
    "agents": [
      {
        "agentName": "chatAgent",
        "description": "通用对话助手",
        "modelKey": "aliyun",
        "providerName": "aliyun",
        "providerConfigured": true,
        "modelSource": "provider",
        "baseUrl": "https://ws-mvkscjtwi3tbgq2i.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
        "model": "qwen3.8-flash",
        "temperature": 0.1,
        "maxTokens": 4096,
        "memoryEnabled": true,
        "memoryMaxRounds": 10,
        "memoryStore": "memory",
        "memoryTtlSeconds": 604800,
        "httpClientType": "okhttp",
        "apiKey": "ali****ret",
        "provider": {
          "name": "aliyun",
          "baseUrl": "...",
          "apiKey": "ali****ret",
          "apiKeyConfigured": true,
          "defaultModel": "qwen3.8-flash"
        }
      }
    ]
  }
}
```

字段说明：

| 字段 | 说明 |
|---|---|
| `modelKey` | Agent 当前携带的路由键 |
| `providerName` | 实际展示使用的供应商名；若 Agent 尚未绑定 provider，则为 `default` |
| `modelSource` | `provider` 表示命中 `llm.model-providers`；`legacy-agent` 表示兼容旧 `llm.agents.<key>`；`global-default` 表示退回默认供应商 |
| `apiKey` | 响应中默认脱敏，不返回完整密钥 |

### 4.2 查询模型供应商列表

`GET /api/admin/llm/providers`

返回 provider 列表，不返回 Agent 列表。

### 4.3 查询单个模型供应商

`GET /api/admin/llm/providers/{providerName}`

### 4.4 新增 / 覆盖模型供应商

`POST /api/admin/llm/providers`

请求体：

```json
{
  "name": "aliyun",
  "baseUrl": "https://ws-mvkscjtwi3tbgq2i.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
  "apiKey": "...",
  "defaultModel": "qwen3.8-flash",
  "defaultTemperature": 0.1,
  "defaultMaxTokens": 4096,
  "memoryEnabled": true,
  "memoryMaxRounds": 10,
  "memoryStore": "memory",
  "memoryTtlSeconds": 604800,
  "fallbackModels": [],
  "semanticMemory": {
    "enabled": true,
    "asyncEnabled": true,
    "maxFacts": 8,
    "maxChars": 400,
    "maxSummaryChars": 2000,
    "maxTurns": 20,
    "maxHistoryFacts": 30,
    "maxHistoryChars": 4000,
    "asyncConfigKey": ""
  },
  "httpClientType": "okhttp"
}
```

约束：

- `name` 必填。
- `baseUrl` 和 `defaultModel` 最终不能为空；留空时继承默认 provider。
- 该接口写入当前进程内存注册中心；如需重启保留，需要同步到 `llm.model-providers.<name>`。

### 4.5 Agent 切换模型供应商

`POST /api/admin/llm/switch`

请求体：

```json
{
  "agentName": "chatAgent",
  "providerName": "aliyun"
}
```

行为：

1. 校验 `agentName` 是否存在。
2. 校验 `providerName` 是否存在于模型供应商注册中心。
3. 保留 Agent 原有描述、提示词、工具、RAG/MCP 元数据、路由示例和记忆开关。
4. 将 Agent 的 `configKey` 替换为目标 provider 名。
5. 注册覆盖后的 Agent，下一次对话立即使用新供应商。

## 5. `/api/ai/chat` 文件上传与记忆一致性

### 5.1 接口

`/api/ai/chat` 已合并为同一个 POST 入口，不再支持 GET，也不再拆成文本接口 / 文件接口两套实现。请求体统一为 `multipart/form-data`。

纯文本：

```http
POST /api/ai/chat
Content-Type: multipart/form-data

description=你好
sessionId=abc
```

文件上传：

```http
POST /api/ai/chat?sessionId=abc
Content-Type: multipart/form-data

description=请看这个文件
file=@note.txt
```

字段规则：

| 字段 | 说明 |
|---|---|
| `description` | 推荐字段。用户描述或问题 |
| `query` | 兼容旧调用的字段。若传了非空 `description`，以 `description` 为准 |
| `sessionId` | 可选。支持 query 参数，也支持 form-data 字段 |
| `file` | 可选。仅 `multipart/form-data` 时有效；Swagger UI 中应显示为二进制文件选择框 |

前端上一轮拿到 `data.memorySessionId` 后，后续无论是纯文本还是文件上传，都传同一个 `sessionId`。

### 5.2 记忆规则

| 场景 | 进入模型的内容 | 进入会话/语义记忆的内容 |
|---|---|---|
| 纯文本 | system + 历史语义 + user 文本 | user 文本与 assistant 答案摘要 |
| 文件上传 | 同一个 `/api/ai/chat`：system + 历史语义 + user 多模态消息（摘要文本 + text/image 附件） | 文件摘要、文件名、本地路径、类型、大小；不把图片 base64 等大体积附件长期写入历史 |

因此，文件上传轮次和纯文本轮次在同一个 `sessionId` 下共享上下文。

## 6. 实现映射

| 文件 | 作用 |
|---|---|
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/config/AgentConfigProperties.java` | 增加全局 `memory-store`、`memory-ttl-seconds` 绑定字段 |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/config/ModelProvider.java` | 模型供应商字段定义 |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/config/ModelProviderProperties.java` | 绑定 `llm.model-providers` |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/config/ModelProviderRegistry.java` | provider 初始化、查询、新增 / 覆盖、解析 ResolvedConfig |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/client/router/DefaultModelRouter.java` | 优先按 provider 路由，兼容旧 `llm.agents` |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/runtime/AiConversationService.java` | 支持附件的 `ask(userQuery, sessionId, attachments)` |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/client/LlmChatClient.java` | 将 text/image 附件拼入本轮 user 多模态消息，但历史语义仍使用文字摘要 |
| `../../app/src/main/java/com/yangyun/app/controller/AiRouterController.java` | POST multipart 文件上传、文件落盘、文本摘要和模型附件拆分 |
| `../../app/src/main/java/com/yangyun/app/controller/LlmAdminController.java` | 模型供应商后台接口 |

## 7. 验证测试

| 测试 | 覆盖点 |
|---|---|
| `AiRouterControllerMemoryTest` | `/api/ai/chat` 文本入口和文件入口共用同一 sessionId；文本附件进入 attachments，文字摘要进入会话文本 |
| `LlmChatClientAttachmentMemoryTest` | 附件只影响本轮模型输入；会话历史保存文字摘要，不污染原始附件内容；下一轮仍能看到上一轮摘要 |
| `LlmAdminControllerTest` | provider 列表不是 Agent 列表；新增 provider；当前 Agent 使用供应商；Agent 切换供应商；切换不存在 provider 返回 404 |
| `SemanticMemoryConversationTest` | 原有语义记忆累计链路仍通过 |
| `AgentBootstrapTest` | Agent 引导注册兼容新 provider 注册中心 |

运行命令：

```bash
mvn -pl llmai-agent -Dtest='Agent*Test,LlmChatClient*Test,SemanticMemoryConversationTest,*Pipeline*Test' test
mvn -pl app -Dtest='LlmAdminControllerTest,AiRouterControllerMemoryTest' test
```

## 8. 当前限制

1. Admin 新增的 provider 默认保存在内存中，重启不保留。需要持久化时写入 `llm.model-providers.<name>`。
2. Admin 切换 Agent provider 同样是运行时覆盖，重启后由 `llm.agents.<agentName>.provider` 或旧 `configKey` 初始化。
3. PDF / 视频 / 二进制文件目前不内置解析库，只保存本地路径并把文件摘要交给模型上下文。
4. `memory-store` 与 `memory-ttl-seconds` 是 provider 展示和继承配置字段；当前全局记忆存储仍由启动时 `llm.memory-store` 决定，切换 provider 不会动态迁移 Redis/内存存储。
5. `http-client-type` 当前仍由全局 HTTP Client 选择决定，provider 中保留该字段用于展示和未来扩展。
