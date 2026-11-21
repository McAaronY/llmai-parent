# 前端开发需求文档：大模型会话与用户绑定 + 历史入库 + 模型名隐藏

> 面向前端（Web / Bot 页面）。后端已实现并自测通过（2026-09-20）。
> 关键词：**登录用户的对话会留痕、可回看；未登录不留痕；模型一律叫「YYL 模型」。**

---

## 1. 这次变了什么（一句话版）

| 需求 | 结论 | 前端要做的事 |
|---|---|---|
| 1. 会话和用户绑定、历史存数据库 | 登录用户每问一次，后端自动写 `ai_chat_session` + `ai_chat_message`（一轮两行：你的问题 + 模型回答） | 用新接口 `GET /api/chat/sessions` 画「历史会话」列表，点进去用 `GET /api/chat/sessions/{id}/messages` 回看 |
| 2. 未登录不存数据库 | 未登录（token 缺失 / token 里没有可用 `user_id`）时后端**一个字都不写库**，对话照常 | 未登录时不要显示「历史会话」侧栏（接口会直接 401） |
| 3. 不能暴露真实模型名 | 所有对用户可见的 `model` / `modelName` 恒为字符串 **`YYL 模型`** | 直接把这个字段当文本显示即可，不要再自己拼模型名 |

---

## 2. 会话 ID（sessionId）怎么用

系统里有**两个** id，别再混了：

| 字段 | 出处 | 含义 | 前端怎么用 |
|---|---|---|---|
| `sessionId`（响应体里的 `data.sessionId`） | `POST /api/ai/chat` | **FRONTEND 工具暂停**用的临时 id，Redis 存 5 分钟 | 只用于 `POST /api/ai/chat/tools/callback` 回喂，回喂完就作废 |
| `memorySessionId`（响应体里的 `data.memorySessionId`） | `POST /api/ai/chat` | **一个历史会话**的 id，也是数据库里 `ai_chat_session.session_id` | 下一轮提问把它作为表单字段 `sessionId` 传回来 = 继续这个会话；历史回看也用这个值 |

规则：

1. **新建对话**：调 `POST /api/chat/sessions` 拿到 `sessionId`，或者干脆不传（见下条）。
2. **不传 `sessionId`**：
   - 登录用户 → 后端自动用你自己的默认会话 `user-<你的userId>-default`（即「不传就一直在同一个会话里聊」）；
   - 未登录 → 用系统默认会话，且**不落库**。
3. **切换会话**：把上一次响应里的 `memorySessionId` 带上即可。
4. **不能拿别人的 `sessionId`**：后端会校验归属，返回 `code=403`、`message="会话不存在或不属于当前用户"`。

---

## 3. 接口清单

统一响应三段式（见项目 `AGENTS.md` 第 6 节）：`{ "code": 200, "message": "ok", "data": ... }`，
业务失败时 HTTP 仍是 200，真错误在 `code`；`401/403` 由网关层直接返回对应 HTTP 状态。
**字段名是 camelCase**（不是 snake_case）。

### 3.1 `POST /api/ai/chat`（已有接口，行为增强）

`multipart/form-data`，参数不变：`description`（或旧字段 `query`）、`file`（可选）、`sessionId`（可选）、`agent`（可选）。

需要携带 `Authorization: Bearer <token>`。

响应 `data` 示例（**注意 `model` 只会是「YYL 模型」**）：

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "intents": [
      { "intent": "chat", "confidence": 0.9, "targetAgent": "chatAgent", "toolHint": "none", "message": "" }
    ],
    "answer": "我是 YYL 模型，可以帮你查天气、读文件、写博客。",
    "model": "YYL 模型",
    "usage": { "promptTokens": 1200, "completionTokens": 38, "totalTokens": 1238, "cachedTokens": 0 },
    "calls": [ { "targetAgent": "chatAgent", "result": { "text": "...", "model": "YYL 模型", "usage": { } } } ],
    "pendingToolCalls": [],
    "sessionId": null,
    "memorySessionId": "0f0b6d3e-...."
  }
}
```

变化点：

- `data.calls[].result` 里**不再返回 `pauseState`**（原先会带模型地址、apiKey、内部消息列表，属于服务端中间态，已收口）。前端不依赖它就无需改动；依赖过的话请改用 `data.pendingToolCalls` + `data.sessionId`。
- 登录用户的这一轮问答会被写库；`data` 里没有任何真实模型名。

### 3.2 `POST /api/chat/sessions`（新增：新建会话）

```json
// 请求体可省略
{ "title": "写周报" }
// 响应
{ "code": 200, "message": "ok", "data": { "sessionId": "5b9f...." } }
```

不建也能聊：`POST /api/ai/chat` 首次提问会自动建会话，标题取首轮提问前 60 字。

### 3.3 `GET /api/chat/sessions?limit=20`（新增：我的会话列表）

按最近活跃倒序，`limit` 默认 20、上限 100。

```json
{
  "code": 200, "message": "ok",
  "data": [
    {
      "sessionId": "0f0b6d3e-....",
      "title": "北京今天天气怎么样",
      "messageCount": 4,
      "promptTokens": 2400,
      "completionTokens": 76,
      "createdAt": "2026-09-20T23:31:05",
      "updatedAt": "2026-09-20T23:36:40"
    }
  ]
}
```

### 3.4 `GET /api/chat/sessions/{sessionId}/messages?limit=50&afterId=0`（新增：历史回看）

按时间正序返回。`afterId` 用于增量拉取（只取 id 大于该值的消息），首次传 0 或不传。

```json
{
  "code": 200, "message": "ok",
  "data": [
    { "id": 11, "sessionId": "0f0b6d3e-....", "role": "user",
      "content": "北京今天天气怎么样", "attachments": null, "agentName": null,
      "modelName": "YYL 模型", "promptTokens": null, "completionTokens": null,
      "paused": 0, "createdAt": "2026-09-20T23:31:05" },
    { "id": 12, "sessionId": "0f0b6d3e-....", "role": "assistant",
      "content": "北京今天晴，25℃。", "attachments": null, "agentName": "chatAgent",
      "modelName": "YYL 模型", "promptTokens": 1200, "completionTokens": 38,
      "paused": 0, "createdAt": "2026-09-20T23:31:12" }
  ]
}
```

字段说明：

| 字段 | 说明 |
|---|---|
| `role` | `user` / `assistant`，按数组顺序渲染即可 |
| `content` | 消息正文。**用户上传文件时这里存的是「用户原话 + `[附件: 文件名]`」**，不含服务器本地路径 |
| `attachments` | 附件文件名（逗号分隔），无附件为 `null` |
| `modelName` | 恒为 `YYL 模型`；界面上不要出现别的模型名 |
| `paused` | `1` 表示这一轮曾停在「等前端执行工具」的状态（工具回喂后还会再追加一条 `assistant` 消息） |
| `promptTokens` / `completionTokens` | 助手消息才有值 |

### 3.5 `DELETE /api/chat/sessions/{sessionId}`（新增：删除会话）

删会话 + 该会话全部消息。不存在或不是你的 → `code=404`。

```json
{ "code": 200, "message": "ok", "data": { "deleted": "0f0b6d3e-...." } }
```

---

## 4. 模型名展示规范（必须遵守）

1. 前端**不要**展示任何来自配置 / 猜测的模型名，只用接口给的 `model` / `modelName`（后端已保证是 `YYL 模型`）。
2. 历史消息气泡的副标题、"AI 由 XX 驱动" 之类的文案，统一写 **YYL 模型**。
3. 如果前端代码里有硬编码的模型名（如 `qwen...`、`agnes...`），请删掉，改为读接口字段。
4. 后端在提示词层面也做了约束（模型被问「你是谁/什么模型」时只答「我是 YYL 模型」），
   所以**万一**在 `answer` 正文里看到异常内容，按第 3 条只做展示层兜底，不要把真名再显示出去。

---

## 5. 错误码与前端处理

| 场景 | HTTP | `code` | `message` | 建议处理 |
|---|---|---|---|---|
| 未登录调 `/api/chat/**` | 401 | - | `Authorization header is required` | 跳登录 |
| 未登录调 `POST /api/ai/chat` | 401 | - | `Authorization header is required` | 当前安全配置下 `*/*` 全部默认需要 JWT，聊天入口也不例外；要支持游客聊天需要先开 `SecurityConfig` 的白名单（见下方注 1） |
| token 里没有可用 `user_id`（旧 AI token） | 200 | 200 | `ok` | 正常回答，但**不会有任何历史**，建议提示「登录后可保存历史」 |
| `sessionId` 属于别人 | 200 | 403 | `会话不存在或不属于当前用户` | 清空本地 sessionId，重新起会话 |
| 会话不存在（删除时） | 200 | 404 | `会话不存在: xxx` | 刷新会话列表 |
| `description/query/file` 全空 | 200 | 400 | `description/query/file 不能同时为空` | 表单校验 |
| 指定 `agent` 不存在 | 200 | 400 | `Agent 不存在: xxx，可用: [...]` | 不要暴露 agent 输入框给普通用户 |

**落库失败不会让对话失败**：后端写历史失败只记服务端 WARN，接口仍返回正常回答。
也就是说，偶尔会出现「答完了但历史列表里少一条」，前端不需要为此做特殊处理。

> 注 1：`SecurityConfig` 现在是 `anyRequest().authenticated()`，`/api/ai/chat` 没 token 直接 401。
> 所「未登录不落库」这条需求当前主要落在两种情况：① token 里没有可用的 `user_id`（旧 AI token）；
> ② 后续产品把 `/api/ai/chat` 加进免鉴权名单时。后端两种都已经兼容（不写库），无需再改代码。

---

## 6. 推荐的前端交互（供参考）

```
侧栏「历史会话」
  ├─ 进入页面：GET /api/chat/sessions?limit=20        （401 则整个侧栏隐藏）
  ├─ 新建对话：POST /api/chat/sessions → 记 sessionId
  ├─ 点击会话：GET /api/chat/sessions/{id}/messages → 渲染气泡（modelName 显示 "YYL 模型"）
  ├─ 发消息  ：POST /api/ai/chat (sessionId=当前会话) → 追加 user/assistant 两条气泡
  │            响应里的 memorySessionId 覆盖本地 sessionId（首次提问时后端会补默认值）
  └─ 删除    ：DELETE /api/chat/sessions/{id} → 从列表移除，清空当前会话
```
