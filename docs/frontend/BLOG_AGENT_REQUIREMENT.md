# 前端开发需求文档：博客写作 Agent（blogAgent）

> 面向前端。后端版本：2026-09-16。
> 后端配置说明见 [../HTTP_TOOL_AND_BLOG_AGENT.md](../changelog/HTTP_TOOL_AND_BLOG_AGENT.md)。
> 本次后端**没有新增接口**：博客 Agent 复用现有 `POST /api/ai/chat` 链路，由意图识别自动选中。

## 1. 背景与目标

后端新增了一个靠配置注册的 Agent `blogAgent`，专门把用户的想法/素材写成可以直接发布的博客文章
（候选标题 → 正文 → 摘要 → 标签与分类 → 待补充清单），输出是 **Markdown 纯文本**。

前端要做的是：

1. 提供一个「博客写作」入口（独立页面或对话页的场景选择）；
2. 正确渲染模型返回的 Markdown（含代码块）；
3. 把返回结构里的 `intents`/`answer` 用起来，识别本轮是否真的走到了 `blogAgent`；
4. 支持「继续改这篇」的多轮编辑（靠 `memorySessionId` 续上下文）。

## 2. 接口

### 2.1 请求

```http
POST /api/ai/chat
Authorization: Bearer <token>
Content-Type: multipart/form-data

description = 用户诉求（推荐字段；旧字段 query 仍兼容）
sessionId   = 上一轮响应里的 data.memorySessionId（首轮不传）
file        = 可选，素材文件（文本/图片会被转成附件提交给模型）
agent       = 可选，指定执行本次提问的 Agent；博客编辑器这类明确场景请固定传 blogAgent
```

### 2.1.1 `agent` 参数（强烈建议博客场景传）

| 传法 | 行为 |
|---|---|
| 不传 / 空串 | 走意图识别自动选 Agent（多一次大模型调用，且可能选错） |
| `agent=blogAgent` | **跳过意图识别**，直接由博客写作 Agent 处理；本次问答只花一次大模型调用 |
| `agent=不存在的名字` | 业务错误：HTTP 200 + `{"code":400,"message":"Agent 不存在: xxx，可用: [...]"}`，`data` 为 null |

> 为什么必须有这个参数：2026-09-16 事故里，前端把 1.4K 字的写作模板当提问发出，
> 意图识别模型直接替用户把文章写完（而不是输出路由 JSON），整轮降级到 `chatAgent`，
> 博客人设全部丢失、还多烧 16.6 秒。场景已经明确就别让模型去猜。
> 复盘见 [../TROUBLESHOOTING_INTENT_ROUTER_JSON.md](../troubleshooting/TROUBLESHOOTING_INTENT_ROUTER_JSON.md)。

博客场景建议的默认提问模板（前端「一键开始」按钮可直接填入，便于路由命中）：

```text
帮我写一篇博客：<主题>。读者是<目标读者>，篇幅 1500 字左右，先给候选标题和大纲，再写正文。
```

### 2.2 响应（统一三段式，业务数据全在 `data` 下）

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "intents": [
      {
        "intent": "write_blog",
        "confidence": 0.95,
        "targetAgent": "blogAgent",
        "toolHint": "httpGet",
        "message": ""
      }
    ],
    "answer": "### 候选标题\n1. …\n\n## 大纲\n…\n\n## 正文\n…\n\n摘要：…\n标签：…\n字数约 1620 字｜需要调篇幅、语气或展开某一节，直接说。",
    "model": "agnes-2.5-flash",
    "usage": { "promptTokens": 2410, "completionTokens": 1830, "totalTokens": 4240, "cachedTokens": 0 },
    "calls": [
      { "targetAgent": "__intent_router__", "result": { "model": "…", "usage": { } } },
      { "targetAgent": "blogAgent", "result": { "model": "…", "usage": { } } }
    ],
    "pendingToolCalls": [],
    "sessionId": null,
    "memorySessionId": "…"
  }
}
```

| 字段 | 前端怎么用 |
|---|---|
| `data.answer` | 主体内容，**Markdown**，直接进渲染器 |
| `data.intents[0].targetAgent` | `== "blogAgent"` 才按博客排版；否则按普通对话渲染 |
| `data.intents[0].confidence` | `< 0.6` 时给一条「可能不是想写博客」的提示，允许用户点「改走博客写作」重发 |
| `data.memorySessionId` | 下一轮请求作为 `sessionId` 回传，实现「继续改这篇」 |
| `data.usage` / `data.model` | 调试区/用量展示（可选） |
| `data.pendingToolCalls` | 博客场景一般为空；非空时按既有 FRONTEND 回喂流程处理 |

失败约定：HTTP 仍为 200，业务失败看 `code` + `message`（例：未登录 401、参数为空 400）。

## 3. 渲染要求

1. **必须支持 GFM**：表格、任务列表、围栏代码块（`java` / `bash` / `yaml` 等语言标注）。
   后端提示词强制小标题从 `##` 开始，所以前端标题层级按 `##` 起排，不要再套一层 `<h1>`。
2. 代码块要有「复制」按钮；长代码块默认折叠（成稿常含 30~60 行示例）。
3. 文末固定有「摘要」「标签与分类」「字数约 N 字」三段，建议前端做结构化提取，方便一键填进发布表单：
   * 标签：匹配以 `标签：` / `标签:` 开头的那一行，按 `、`、`,`、`#` 切分；
   * 摘要：匹配 `摘要：` / `摘要:` 开头到下一个空行；
   * 待补充清单：匹配含 `（待补充：` 的行，前端高亮成待办样式。
4. 正文常含 `（待补充：xxx）` 占位（后端被明确要求「没素材不许编数据」），
   请用醒目样式提示用户补全，不要当成错误。
5. 流式（SSE）目前后端未提供，按一次性返回处理；请求超时建议 ≥ 120s（长文生成 + 可能查资料）。

## 4. 交互流程

```text
[新建] 输入主题/粘贴素材 → POST /api/ai/chat（带 agent=blogAgent，不带 sessionId）
      → 渲染 answer（候选标题 + 大纲/正文）→ 保存 memorySessionId
[续写/改稿] 用户说「第 3 节展开、篇幅压到 1200 字」 → POST /api/ai/chat（带 agent=blogAgent + sessionId=memorySessionId）
[定稿] 「复制到编辑器」取整段 answer；「存入博客草稿」走既有 POST /api/blogs（需登录，见博客接口文档）
```

> 「存入博客草稿」这一步前端已具备能力（`/api/blogs`，字段 `title`/`content`/`status`），
> 本次不新增后端接口。建议默认存草稿（`publish=false`），由用户在编辑页确认后再发布。

## 5. 需要注意的后端行为

1. **命中方式有两种**：传 `agent=blogAgent` 直连（推荐）；不传则靠意图识别，
   `blogAgent` 的 `desc` 是「博客写作助手，专门写博客/技术文章/公众号推文…」，
   「帮我写篇文章」「整理成博客」「润色这段」应路由到它，「查天气」不会。
   不传参数时的历史事故与现在的兜底（催一次格式再降级）见复盘文档。
2. **它会调用只读工具 `httpGet` 查资料**：日志里能看到 `🔧 [httpGet] GET https://…`。
   工具被安全策略拦下时（内网/黑名单），模型会把「没查到」如实讲出来，属正常表现。
3. 博客 Agent 没有写数据的工具（`httpRequest` 不绑给它），不会替用户提交任何表单。

## 6. 待确认的后端增强（不在本次范围）

| 需求 | 说明 |
|---|---|
| ~~`POST /api/ai/chat` 支持 `agent=blogAgent` 强制指定~~ | **已实现（2026-09-16）**，见 2.1.1 |
| 返回结构化成稿 | 现在靠前端从 Markdown 里提取标题/摘要/标签；后端可让 blogAgent 直接返回 `{title, markdown, summary, tags}` |
| 一键转草稿 | 后端提供「把本轮 answer 存为当前用户博客草稿」的接口，省一次前端拼接 |

## 7. 自测清单（前端联调）

* [ ] 传 `agent=blogAgent` → 日志出现 `📌 指定 Agent 直连: blogAgent（跳过意图识别）`，且本轮只有一次大模型请求
* [ ] 不传 `agent`，只说「帮我写一篇讲清 Java 21 虚拟线程的博客」→ `intents[0].targetAgent == "blogAgent"`，返回含候选标题与 `## ` 小标题
* [ ] 传一个不存在的 `agent=abc` → `code=400` 且 message 里带可用 Agent 清单
* [ ] 追问「把第 2 节展开并给一段可运行代码」并带 `sessionId` → 内容延续，不重新问需求
* [ ] 代码块有语言、能复制；`（待补充：…）` 有高亮
* [ ] 上传一个 md 素材 + 一句「整理成博客」→ 正文基于素材，不编造数字
* [ ] `answer` 复制进发布表单后，标题/摘要/标签能自动填上
