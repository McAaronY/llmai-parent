# 前端开发文档：AI 文件上传对话与模型供应商管理

> 面向前端开发。  
> 后端版本：2026-09-14。  
> 适用功能：统一 `/api/ai/chat` 文本 / 文件上传、上下文记忆、LLM 模型供应商后台管理。  
> 后端 Swagger：开发环境 `/swagger-ui.html`，公开接口分组默认 `public`，后台管理分组 `admin`。

## 1. 通用约定

### 1.1 Base URL

本地开发默认：

```text
http://localhost:8081
```

### 1.2 鉴权

所有 `/api/ai/chat` 与 `/api/admin/**` 接口都需要：

```http
Authorization: Bearer <token>
```

`/api/admin/llm/**` 需要 ADMIN 角色。

### 1.3 统一响应结构

成功：

```json
{
  "code": 200,
  "message": "ok",
  "data": { ... }
}
```

失败：

```json
{
  "code": 400,
  "message": "description/query/file 不能同时为空",
  "data": null
}
```

前端判断规则：

```js
if (body.code === 200) {
  // 使用 body.data
} else {
  // 展示 body.message
}
```

注意：业务错误 HTTP 状态通常仍是 200，真实结果看 `code`。只有 401 / 403 / 404 / 500 等框架级错误可能由安全层直接返回。

## 2. AI 对话统一入口

### 2.1 接口

只保留 POST：

```http
POST /api/ai/chat
Content-Type: multipart/form-data
```

不再支持：

```http
GET /api/ai/chat
```

纯文本也通过 POST multipart 发送。

### 2.2 请求字段

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `description` | string | 否 | 推荐字段。用户描述或问题 |
| `query` | string | 否 | 兼容旧字段。若 `description` 非空，以 `description` 为准 |
| `file` | binary | 否 | 上传文件。仅 multipart 有效 |
| `sessionId` | string | 否 | 会话记忆 ID。可放 multipart 字段，也可放 query 参数 |

规则：

- `description`、`query`、`file` 不能同时为空。
- 不传 `sessionId` 时使用后端默认会话。
- 上一轮响应返回 `data.memorySessionId`，下一轮继续问同一个会话时，把它作为 `sessionId` 传回。

### 2.3 curl 示例：纯文本

```bash
curl -X POST "http://localhost:8081/api/ai/chat" \
  -H "Authorization: Bearer $TOKEN" \
  -F "description=你好" \
  -F "sessionId=test"
```

### 2.4 curl 示例：文件上传

```bash
curl -X POST "http://localhost:8081/api/ai/chat" \
  -H "Authorization: Bearer $TOKEN" \
  -F "description=分析这个文件" \
  -F "file=@note.txt" \
  -F "sessionId=test"
```

也可以把 `sessionId` 放 query：

```bash
curl -X POST "http://localhost:8081/api/ai/chat?sessionId=test" \
  -H "Authorization: Bearer $TOKEN" \
  -F "description=分析这个文件" \
  -F "file=@note.txt"
```

### 2.5 浏览器 fetch 示例

```js
async function sendChat({ description, file, sessionId, token }) {
  const form = new FormData();
  form.append("description", description || "");
  if (sessionId) form.append("sessionId", sessionId);
  if (file) form.append("file", file);

  const res = await fetch("/api/ai/chat", {
    method: "POST",
    headers: {
      Authorization: `Bearer ${token}`,
    },
    body: form,
  });

  const body = await res.json();
  if (body.code !== 200) {
    throw new Error(body.message || "请求失败");
  }
  return body.data;
}
```

重要：使用 `FormData` 时不要手动设置 `Content-Type`，浏览器会自动生成 boundary。

### 2.6 Axios 示例

```js
import axios from "axios";

export async function sendChat({ description, file, sessionId, token }) {
  const form = new FormData();
  form.append("description", description || "");
  if (sessionId) form.append("sessionId", sessionId);
  if (file) form.append("file", file);

  const { data: body } = await axios.post("/api/ai/chat", form, {
    headers: {
      Authorization: `Bearer ${token}`,
    },
  });

  if (body.code !== 200) {
    throw new Error(body.message || "请求失败");
  }
  return body.data;
}
```

### 2.7 成功响应结构

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "intents": [
      {
        "targetAgent": "chatAgent",
        "confidence": 0.9,
        "reason": "普通对话"
      }
    ],
    "answer": "模型最终回答",
    "model": "qwen3.8-flash",
    "usage": {
      "promptTokens": 1200,
      "completionTokens": 200,
      "totalTokens": 1400,
      "cachedTokens": 0
    },
    "calls": [],
    "pendingToolCalls": [],
    "sessionId": null,
    "memorySessionId": "abc123"
  }
}
```

前端重点关注：

| 字段 | 用途 |
|---|---|
| `answer` | 展示给用户 |
| `model` | 可展示本轮命中的模型 |
| `usage` | token 统计 |
| `memorySessionId` | 下一轮作为 `sessionId` 回传 |
| `sessionId` | 仅 FRONTEND 工具暂停时使用，普通对话通常为空 |
| `pendingToolCalls` | 非空时需要执行前端工具并回喂 |

### 2.8 上下文记忆规则

前端只要始终带同一个 `sessionId` / `memorySessionId`：

```text
第一轮：POST /api/ai/chat description=你好，文件可选
响应：data.memorySessionId = abc123

第二轮：POST /api/ai/chat description=刚才那个文件说了什么？sessionId=abc123
```

第二轮即使没有文件，也能延续第一轮的上下文。

### 2.9 文件上传规则

后端会把上传文件保存到：

```text
ai_chat_files/
```

会话记忆里保留文件摘要：

```text
文件名、本地路径、类型、大小
```

不同类型处理方式：

| 文件类型 | 前端可上传 | 后端是否把内容提交模型 | 说明 |
|---|---|---|---|
| 文本文件 | 是 | 是 | 文本会作为 `text` 附件提交，最多约 20000 字符 |
| 图片 | 是 | 是，小于等于 2MB | 转成 `image_url` 多模态附件 |
| PDF | 是 | 暂不抽取正文 | 只保存路径和摘要；当前服务不内置 PDF 解析库 |
| 视频 | 是 | 暂不抽取内容 | 只保存路径和摘要；当前服务不内置视频解析库 |
| 其他二进制 | 是 | 否 | 只保存路径和摘要 |

前端上传建议：

```js
const allowed = [
  ".txt", ".md", ".json", ".csv", ".log", ".py", ".java",
  ".png", ".jpg", ".jpeg", ".gif", ".bmp", ".webp",
  ".pdf", ".mp4", ".mov", ".avi", ".mkv", ".webm"
];
```

如果文件过大，可先提示用户：

```js
const IMAGE_INLINE_LIMIT_BYTES = 2 * 1024 * 1024;
const isImage = /\.(png|jpe?g|gif|bmp|webp)$/i.test(file.name);
if (isImage && file.size > IMAGE_INLINE_LIMIT_BYTES) {
  // 仍然可以上传，但后端只保存路径，不把图片内容转 base64 给模型
}
```

### 2.10 新会话 / 清空上下文

当前 `/api/ai/chat` 没有单独“重置会话”参数。前端想开始新会话：

- 不传 `sessionId`；或
- 前端自己清空本地保存的 `memorySessionId`；或
- 调记忆清理接口：

```http
DELETE /api/memory/session/{sessionId}
```

## 3. Swagger UI 文件上传按钮说明

接口定义：

```text
POST /api/ai/chat
Content-Type: multipart/form-data
```

`file` 参数在 OpenAPI 中声明为：

```yaml
schema:
  type: string
  format: binary
```

Swagger UI 中正常应显示文件选择框。

如果 Swagger UI 没看到文件按钮，按以下顺序排查：

1. 确认当前打开的是 `POST /api/ai/chat`，不是历史 GET。
2. 强制刷新 Swagger UI。
3. 打开：

```text
/v3/api-docs?group=public
```

4. 搜索 `/api/ai/chat`，确认响应 JSON 中存在：

```json
"file": {
  "type": "string",
  "format": "binary"
}
```

5. 如果没有，重启后端，因为 SpringDoc 缓存了旧 OpenAPI。
6. 如果后端未重启，不要只看 Swagger UI 静态资源，直接请求 `/v3/api-docs?group=public` 验证。

## 4. FRONTEND 工具暂停与回喂

如果 `/api/ai/chat` 响应中：

```json
{
  "sessionId": "tool-session-id",
  "pendingToolCalls": [ ... ]
}
```

前端需要执行 `pendingToolCalls` 中的工具，再调用：

```http
POST /api/ai/chat/tools/callback
Content-Type: application/json
Authorization: Bearer <token>
```

请求体：

```json
{
  "sessionId": "tool-session-id",
  "toolCallId": "call_xxx",
  "result": "工具执行结果字符串"
}
```

这属于原有 Agent 工具链路，和文件上传共用同一会话记忆。

## 5. LLM 模型供应商后台接口

这些接口用于后台管理页，不是普通聊天页。

### 5.1 查看当前所有 Agent 使用的供应商

```http
GET /api/admin/llm/current
```

响应：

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
        "modelKey": "aliyun",
        "providerName": "aliyun",
        "providerConfigured": true,
        "modelSource": "provider",
        "baseUrl": "https://...",
        "model": "qwen3.8-flash",
        "temperature": 0.1,
        "maxTokens": 4096,
        "memoryEnabled": true,
        "memoryMaxRounds": 10,
        "memoryStore": "memory",
        "memoryTtlSeconds": 604800,
        "httpClientType": "okhttp",
        "apiKey": "abc****xyz"
      }
    ]
  }
}
```

前端展示建议：

- 表格列：Agent、provider、model、baseUrl、memoryStore、httpClientType、modelSource。
- `apiKey` 已脱敏，不展示完整密钥。
- `modelSource=provider` 表示已经使用模型供应商配置。
- `modelSource=legacy-agent` 表示还在兼容旧 `llm.agents.<key>` 配置。
- `modelSource=global-default` 表示还没有绑定 provider，使用默认 provider。

### 5.2 获取模型供应商列表

```http
GET /api/admin/llm/providers
```

用于：

- 下拉框：Agent 切换供应商时选择目标 provider。
- 表格：显示当前所有 provider。

### 5.3 获取单个供应商

```http
GET /api/admin/llm/providers/{providerName}
```

### 5.4 新增 / 覆盖供应商

```http
POST /api/admin/llm/providers
Content-Type: application/json
```

请求体：

```json
{
  "name": "aliyun",
  "baseUrl": "https://ws-mvkscjtwi3tbgq2i.cn-beijing.maas.aliyuncs.com/compatible-mode/v1",
  "apiKey": "真实密钥",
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

前端表单字段：

| 字段 | 必填 | 控件建议 | 说明 |
|---|---|---|---|
| `name` | 是 | 文本 | provider 唯一键 |
| `baseUrl` | 通常必填 | 文本 | OpenAI 兼容地址 |
| `apiKey` | 是 | password | 编辑时留空表示保留旧密钥 |
| `defaultModel` | 是 | 文本 | 默认模型 |
| `defaultTemperature` | 否 | number | 温度 |
| `defaultMaxTokens` | 否 | number | 最大输出 |
| `memoryEnabled` | 否 | switch | 是否启用记忆 |
| `memoryMaxRounds` | 否 | number | 滑动窗口轮数 |
| `memoryStore` | 否 | select | `memory` / `redis` |
| `memoryTtlSeconds` | 否 | number | Redis TTL |
| `semanticMemory.enabled` | 否 | switch | 语义记忆开关 |
| `semanticMemory.asyncEnabled` | 否 | switch | 异步补写 |
| `semanticMemory.*` | 否 | number | 语义记忆长度控制 |
| `httpClientType` | 否 | select | `jdk` / `okhttp` |

注意：

- Admin 新增 provider 是运行时内存态；重启不保留。
- 如需长期保留，需要写入后端配置文件。
- 编辑 provider 时 `apiKey` 返回脱敏值。前端不要用脱敏值回填到表单提交，否则会把真实密钥覆盖成脱敏字符串。
- 编辑 provider 时如果不需要换密钥，`apiKey` 留空即可，后端会保留旧密钥。

### 5.5 Agent 切换供应商

```http
POST /api/admin/llm/switch
Content-Type: application/json
```

请求体：

```json
{
  "agentName": "chatAgent",
  "providerName": "aliyun"
}
```

前端交互建议：

1. 页面加载时调 `GET /api/admin/llm/current`，展示所有 Agent 当前 provider。
2. 调 `GET /api/admin/llm/providers`，构造 provider 下拉框。
3. 管理员选择 Agent 和目标 provider 后，调 `POST /api/admin/llm/switch`。
4. 切换成功后刷新 `GET /api/admin/llm/current`。
5. 切换只影响当前运行实例；重启后如需保持，请同步配置。

## 6. 前端状态管理建议

### 6.1 会话状态

```ts
type ChatSession = {
  sessionId?: string;
  messages: Array<{
    role: "user" | "assistant";
    content: string;
    file?: {
      name: string;
      size: number;
    };
  }>;
  model?: string;
  usage?: {
    promptTokens?: number;
    completionTokens?: number;
    totalTokens?: number;
    cachedTokens?: number;
  };
};
```

每次发送：

```ts
const result = await sendChat({
  description,
  file,
  sessionId: current.sessionId,
  token,
});

current.sessionId = result.memorySessionId;
```

### 6.2 Provider 管理状态

```ts
type ModelProvider = {
  name: string;
  baseUrl: string;
  apiKey: string;
  apiKeyConfigured: boolean;
  defaultModel: string;
  defaultTemperature?: number;
  defaultMaxTokens?: number;
  memoryEnabled?: boolean;
  memoryMaxRounds?: number;
  memoryStore?: "memory" | "redis";
  memoryTtlSeconds?: number;
  semanticMemory?: {
    enabled: boolean;
    asyncEnabled: boolean;
    maxFacts: number;
    maxChars: number;
    maxSummaryChars: number;
    maxTurns: number;
    maxHistoryFacts: number;
    maxHistoryChars: number;
    asyncConfigKey: string;
  };
  httpClientType?: "jdk" | "okhttp";
};

type AgentCurrent = {
  agentName: string;
  providerName: string;
  providerConfigured: boolean;
  modelSource: "provider" | "legacy-agent" | "global-default";
  model: string;
  baseUrl: string;
  temperature: number;
  maxTokens: number;
};
```

## 7. 错误码建议

| 后端 code | 前端处理 |
|---:|---|
| 200 | 成功 |
| 400 | 表单校验失败或参数缺失，展示 `message` |
| 401 | token 缺失 / 过期，跳转登录 |
| 403 | 非 ADMIN，提示无权限 |
| 404 | Agent 或 provider 不存在，提示刷新列表 |
| 500 | 后端异常，提示稍后重试 |

常见消息：

```text
description/query/file 不能同时为空
Agent 不存在: chatAgent
模型供应商不存在: aliyun
模型供应商 name 不能为空
```

## 8. 联调验收清单

前端可按这个清单验收：

1. 打开 Swagger：`/swagger-ui.html`，`POST /api/ai/chat` 能出现 `file` 文件选择框。
2. 纯文本：
   - 不选文件；
   - `description=你好`；
   - 返回 `code=200` 和 `data.answer`；
   - 保存 `data.memorySessionId`。
3. 文件上传：
   - 上传一个 `.txt`；
   - `description=分析这个文件`；
   - 返回正常；
   - 本地出现 `ai_chat_files/uuid_xxx.txt`。
4. 上下文连贯：
   - 第二轮不传文件；
   - 传第一轮的 `sessionId=memorySessionId`；
   - 问“刚才那个文件内容是什么？”；
   - 模型应能基于上一轮文件摘要继续回答。
5. 模型供应商列表：
   - `GET /api/admin/llm/providers` 返回 provider 数组；
   - 列表中不出现 Agent 列表概念。
6. 新增 provider：
   - `POST /api/admin/llm/providers`；
   - 再查 providers，能看到新 provider；
   - `apiKey` 返回脱敏。
7. 当前 provider：
   - `GET /api/admin/llm/current`；
   - 能看到每个 Agent 当前 provider。
8. 切换 provider：
   - `POST /api/admin/llm/switch`；
   - 再查 current；
   - Agent 的 `providerName`、`model`、`baseUrl`、`modelSource` 更新为 provider 配置。

## 9. 相关后端文件

| 文件 | 作用 |
|---|---|
| `../../app/src/main/java/com/yangyun/app/controller/AiRouterController.java` | `/api/ai/chat` 统一 POST 入口 |
| `../../app/src/main/java/com/yangyun/app/controller/LlmAdminController.java` | LLM provider 管理接口 |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/runtime/AiConversationService.java` | 对话编排和 sessionId 记忆 |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/client/LlmChatClient.java` | 将附件拼入本轮模型消息 |
| `../../llmai-agent/src/main/java/com/yangyun/llmai/ai/config/ModelProviderRegistry.java` | 模型供应商注册中心 |
| `AI_CHAT_FILE_UPLOAD_AND_LLM_PROVIDER_ADMIN_REQUIREMENT.md` | 后端需求文档 |
