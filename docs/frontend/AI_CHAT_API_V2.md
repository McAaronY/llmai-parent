# AI 对话接口前端开发需求文档

## 接口概述

**接口地址**：`POST /api/ai/chat`  
**功能**：统一 AI 对话入口，支持多 Agent 协作、工具调用、前端工具暂停/恢复

---

## 请求参数

| 参数 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `query` | string | 是 | 用户问题 |
| `sessionId` | string | 否 | 语义记忆会话 ID，用于延续上下文 |
| `attachments` | array | 否 | 文件附件列表（图片等） |
| `forceAgent` | string | 否 | 指定执行的 Agent 名称（跳过自动规划） |

**请求示例**：
```json
{
  "query": "查一下珠海市和中山的天气，已经知乎和微博的热点新闻以及 github和hack，获取一个宇树科技的这个月的日k线图",
  "sessionId": "user-123-conversation",
  "attachments": []
}
```

---

## 响应格式（新格式 v2）

```json
{
  "subAgent": [
    {
      "confidence": 0.95,
      "targetAgent": "toolsAgent",
      "toolHint": "queryWeather",
      "message": "",
      "subAgent": [],
      "calls": [
        {
          "result": {
            "text": "珠海市今天晴，气温 25°C...中山市今天多云，气温 26°C...",
            "model": "YYL 模型",
            "usage": {"promptTokens": 100, "completionTokens": 50, "totalTokens": 150},
            "pendingToolCalls": [],
            "pauseState": null,
            "sessionId": null,
            "paused": false
          }
        }
      ]
    },
    {
      "confidence": 0.9,
      "targetAgent": "toolsAgent",
      "toolHint": "queryHotNews",
      "message": "",
      "subAgent": [],
      "calls": [...]
    },
    {
      "confidence": 0.95,
      "targetAgent": "financeAgent",
      "toolHint": "generateEcharts",
      "message": "",
      "subAgent": [],
      "calls": [...]
    }
  ],
  "answer": "【天气】珠海市今天晴，气温 25°C；中山市今天多云，气温 26°C。\n\n【热点新闻】知乎热榜：1. xxx 2. yyy... 微博热搜：1. aaa 2. bbb... GitHub Trending：1. repo1 2. repo2... Hacker News：1. story1 2. story2...\n\n【股票图表】宇树科技 (688xxx) 本月日K线图已生成，显示上涨趋势，当前价格 xxx 元。",
  "model": "YYL 模型",
  "usage": {"promptTokens": 5000, "completionTokens": 2000, "totalTokens": 7000},
  "calls": [
    {"targetAgent": "chatAgent(plan)", "result": {...}},
    {"targetAgent": "toolsAgent", "result": {...}},
    {"targetAgent": "financeAgent", "result": {...}},
    {"targetAgent": "chatAgent(summarize)", "result": {...}}
  ],
  "pendingToolCalls": [],
  "sessionId": null,
  "memorySessionId": "user-123-conversation"
}
```

### 字段说明

| 字段 | 类型 | 说明 |
|------|------|------|
| `subAgent` | array | 子 Agent 执行结果列表，包含分发计划和执行详情 |
| `subAgent[].confidence` | number | 置信度 (0-1) |
| `subAgent[].targetAgent` | string | 目标 Agent 名称 |
| `subAgent[].toolHint` | string | 工具提示（如 queryWeather, queryHotNews, generateEcharts） |
| `subAgent[].message` | string | 需要追问用户时的提示信息 |
| `subAgent[].calls` | array | 该 Agent 的详细 LLM 调用记录 |
| `answer` | string | 最终汇总回答（给用户看的文本） |
| `model` | string | 模型名称（统一显示为 "YYL 模型"） |
| `usage` | object | 累计 token 用量 |
| `calls` | array | 本次对话所有 LLM 调用明细（按时间顺序） |
| `pendingToolCalls` | array | 需要前端执行的工具调用列表 |
| `sessionId` | string | 工具暂停会话 ID（有前端工具时返回） |
| `memorySessionId` | string | 语义记忆会话 ID（下次请求带上以延续上下文） |

---

## 前端工具暂停/恢复流程

当 `pendingToolCalls` 不为空时，表示有需要前端执行的工具（如复制到剪贴板、打开网页等）。

### 1. 检测暂停
```javascript
if (response.pendingToolCalls && response.pendingToolCalls.length > 0) {
  // 显示"正在等待前端操作"提示
  // 逐个执行 pendingToolCalls 中的工具
}
```

### 2. 执行工具
每个 `pendingToolCalls` 项结构：
```json
{
  "id": "call_123",
  "name": "fe_copy",
  "arguments": {"text": "hello world"}
}
```
前端根据 `name` 执行对应操作，得到结果字符串。

### 3. 恢复会话
```javascript
// POST /api/ai/chat/resume
{
  "sessionId": "response.sessionId",
  "toolCallId": "call_123",
  "toolResult": "已复制到剪贴板"
}
```
恢复接口返回完整的最终回答。

---

## 多轮对话与语义记忆

- 首次请求可不传 `sessionId`，响应会返回 `memorySessionId`
- 后续请求带上 `memorySessionId` 即可延续语义记忆
- 语义记忆包含：用户偏好、实体事实、对话摘要等

---

## 错误处理

响应 `answer` 字段包含友好错误提示，不会暴露内部异常细节。

常见错误示例：
```json
{
  "subAgent": [],
  "answer": "这一轮没能完成回答（TimeoutException）。麻烦把问题再说具体一点，或换个问法，我会直接重试。",
  "model": "YYL 模型",
  "usage": {...},
  "calls": [],
  "pendingToolCalls": [],
  "sessionId": null,
  "memorySessionId": "user-123-conversation"
}
```

---

## 典型使用场景

### 场景 1：简单闲聊
```json
// 请求
{"query": "你好"}

// 响应
{
  "subAgent": [],
  "answer": "你好！有什么我可以帮你的吗？",
  "model": "YYL 模型",
  ...
}
```

### 场景 2：单一专业查询（天气）
```json
// 请求
{"query": "北京今天天气怎么样"}

// 响应
{
  "subAgent": [{"targetAgent": "toolsAgent", "toolHint": "queryWeather", ...}],
  "answer": "北京今天晴，气温 25°C，适合户外活动。",
  ...
}
```

### 场景 3：复杂多意图查询（需求文档示例）
```json
// 请求
{"query": "查一下珠海市和中山的天气，已经知乎和微博的热点新闻以及 github和hack，获取一个宇树科技的这个月的日k线图"}

// 响应 - subAgent 包含 3 个子任务并行执行
{
  "subAgent": [
    {"targetAgent": "toolsAgent", "toolHint": "queryWeather", ...},
    {"targetAgent": "toolsAgent", "toolHint": "queryHotNews", ...},
    {"targetAgent": "financeAgent", "toolHint": "generateEcharts", ...}
  ],
  "answer": "【天气】...【热点新闻】...【股票图表】...",
  ...
}
```

### 场景 4：指定 Agent（如博客编辑器）
```json
// 请求
{"query": "写一篇关于 Spring Boot 3 的技术博客", "forceAgent": "blogAgent"}

// 响应 - 直接执行 blogAgent，跳过 chatAgent 规划
{
  "subAgent": [{"targetAgent": "blogAgent", ...}],
  "answer": "## Spring Boot 3 升级指南\n\n### 概述\n...",
  ...
}
```

---

## 兼容性说明

- 旧版 `intents` 字段已废弃，改为 `subAgent`
- 旧版 `calls[].result.pauseState` 不再返回（安全考虑）
- 模型名称统一对外显示为 "YYL 模型"
- HTTP 状态码始终为 200，业务错误通过 `answer` 文本传达

---

## 更新日志

| 版本 | 日期 | 说明 |
|------|------|------|
| v2.0 | 2025-09 | 合并 routeAgent 和 chatAgent，新增 subAgent 格式，支持多 Agent 并行编排 |
| v1.0 | 2025-08 | 初版，基于 IntentRouter + 单 Agent 执行 |