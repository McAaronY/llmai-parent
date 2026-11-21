# 前端开发需求文档：Agent 图片生成能力（文生图 / 图生图）

> 面向前端。后端已实现并自测通过（2026-09）。
> 关键词：**一句话/一张图 → 生成新图**；图片走 `GET /api/ai/images/{fileName}` 直接渲染；
> 对外模型名永远只显示「**YYL 模型**」。

---

## 1. 功能是什么

给大模型 Agent 加了两个**后端工具**（functionCall，由模型在对话中自动调用，前端不需要直接调）：

| 工具 | 作用 | 什么时候被模型调用 |
|---|---|---|
| `generateImage` | 文生图：按文字描述生成图片 | 用户明确要求「画一张…」「生成…图片」 |
| `generateImageFromImage` | 图生图：拿一张参考图 + 描述，改风格/背景重绘 | 用户上传了图 + 说「把它改成…」，或想改上一轮生成的图 |

这两个工具是 **BACKEND 执行**（不走 `pendingToolCalls`/`sessionId` 那套 FRONTEND 回喂流程），
并绑定在专门的 **`imageAgent`** 上。「画图/改图」类问题会被意图识别路由到 imageAgent 出图，
通用聊天仍走 chatAgent（chatAgent 不再持有出图工具，避免路由把画图请求和普通聊天混在一起）。

模型调完工具后，会把它拿到的结果组织进 **`answer` 文本**返回给前端——所以前端**只需照旧调用
`POST /api/ai/chat`，然后从 `data.answer` 里渲染 Markdown**。

---

## 2. 前端要做什么（最少改动）

1. **渲染 Markdown 图片**：`data.answer` 里会包含形如
   `![YYL 模型生成的图片](/api/ai/images/img_20260101_120000000_a1.png)` 的内容。
   如果你用 Markdown 渲染器，直接就能显示；如果自己拼 DOM，请把 `![](url)` 还原成 `<img src="url">`。

2. **图片 URL 相对路径**：`/api/ai/images/img_….png` 请求时要带上登录 JWT
   （`Authorization: Bearer <token>`）。`<img>` 标签默认不带该头，常见做法：
   - 前端先把图用 `fetch` 拉成 blob URL（带鉴权头），再丢给 `<img>`；或
   - 图片接口改成 cookie 鉴权（需要后端配合，本次未做）；或
   - 短期方案：给 `<img>` 拼一个一次性 token 查询参数（后端需单独支持，本次未做）。
   推荐第 1 种（fetch → `URL.createObjectURL`）。

3. **模型名显示**：气泡左下角/头像旁的模型名，继续用接口里返回的 `model`（恒为 `YYL 模型`），
   **不要**写死任何真实模型名。

4. **历史回看**：图片链接就在 `data.answer` 文本里，历史接口
   `GET /api/chat/sessions/{id}/messages` 返回的 `content` 里同样包含这段 Markdown，
   前端照常渲染即可（无需为图片单开字段）。

---

## 3. 图片访问接口（只读，需登录）

```
GET /api/ai/images/{fileName}
```

- 鉴权：`bearerAuth`（未登录 401）。
- 响应：**二进制图片流**，`Content-Type` 为 `image/png | image/jpeg | image/webp`，
  **不套 `{code,message,data}` 三段式**（项目规范 6.6：二进制流不做 JSON 包装）。
- 缓存：带 `Cache-Control: private, max-age=86400`（文件名含时间戳、内容不可变，可缓存一天）。
- 文件名白名单：只接受 `img_<时间戳>_<随机>.<png|jpg|jpeg|webp>` 这一种格式，
  其它一律 404（防路径穿越）。前端拿到根目录外的图片地址应视为无效。

---

## 4. 配置（运维/后端，前端了解即可）

真实出图模型配置在 `llm.image.*`（详见 `application.yml` / `application-dev.yml`）：

```yaml
llm:
  image:
    enabled: true
    model: ${IMAGE_LLM_MODEL:}        # 真实出图模型名，留空 = 功能未启用
    base-url: ${IMAGE_LLM_BASE_URL:}  # 空 = 沿用 llm.base-url
    api-key: ${IMAGE_LLM_API_KEY:}    # 空 = 沿用 llm.api-key
    endpoint: /images/generations
    response-format: b64_json
    save-dir: ai_image_files
    public-url-prefix: /api/ai/images
    default-size: 1024x1024
    allowed-sizes: [512x512, 1024x1024, 1024x1536, 1536x1024, 768x1024, 1024x768]
    max-images-per-call: 2

    # ==== 图生图的两条链路（换供应商时按需切换）====
    edits-endpoint: /images/edits     # OpenAI 官方形态
    edits-multipart: false            # false=走 /images/generations 的 image 数组（当前 agnes 用它，已真连验证）
                                      # true =走 /images/edits 的 multipart 表单（参考图以文件字节提交）
```

**关键点：`model` 留空时，工具不会去调接口**，而是让模型回一句
「现在还不能出图，需要管理员配置出图模型」——不会白烧一次请求、也不会报 500。
所以上线前一定要确认 `IMAGE_LLM_MODEL` 已填。

---

## 5. 失败时用户会看到什么（后端已兜底，前端不用处理）

| 场景 | 模型回复给用户的含义 |
|---|---|
| 出图未配置（model 空 / 未开启） | 现在不能出图，等管理员配置 |
| 提示词太长 / 尺寸不对 / 参考图缺失 | 让用户精简描述、换尺寸、补参考图 |
| 内容审核 / 供应商 4xx | 请用户换一种画面描述 |
| 供应商 5xx / 网络抖动 | 稍后再试 |
| 图片保存失败（磁盘、超大图） | 图生成了但没存下来，稍后重试 |

> 这些分支返回的是**人话文案**，不是 Java 异常信息；模型看到后会转述给用户。
> 真实模型名、密钥、服务器本地路径**不会**出现在任何给用户的文案里。

---

## 6. 端到端示例（文案级）

用户：「帮我画一只戴宇航员头盔的柴犬」

后端数据处理流程（前端无感）：
`/api/ai/chat` → 意图识别 → chatAgent → 调用 `generateImage(prompt=…, size=1024x1024)`
→ 调用 `POST {base-url}/images/generations` → 返回 base64 图片 → 存 `ai_image_files/img_….png`
→ 组装进 `answer`：

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "answer": "已经画好了。\n\n![YYL 模型生成的图片](/api/ai/images/img_20260101_120000000_a1.png)\n\n一只戴着宇航员头盔的柴犬，深蓝星空背景。",
    "model": "YYL 模型",
    "usage": { "promptTokens": 1234, "completionTokens": 56, "totalTokens": 1290, "cachedTokens": 0 },
    "memorySessionId": "…"
  }
}
```

前端把 `data.answer` 渲染为 Markdown，并把 `/api/ai/images/img_….png` 带上鉴权头加载为图片即可。

---

## 7. Swagger

新增分组：**「AI 图片」**——`GET /api/ai/images/{fileName}`。
两个工具 `generateImage` / `generateImageFromImage` 会出现在 `/api/tools`（函数工厂列表）里，
属于管理接口，不直接给前端调用。