# 知识库（RAG）前端开发需求文档

> 后端实现：`llmai-rag`（Qdrant 向量库 + MySQL 元数据）
> 接口文档：Swagger UI 分组 **「AI 知识库（RAG）」**（`/swagger-ui.html` → 顶部下拉选择）
> 统一响应：所有接口返回 `{ "code": 200, "message": "ok", "data": ... }`，前端只认 `code` 与 `data`，失败展示 `message`。

## 1. 角色与权限

| 能力 | 接口前缀 | 权限 |
|------|----------|------|
| 知识库检索 / 查看可用知识库 | `/api/rag/**` | 登录用户 |
| 知识库与文档管理 | `/api/admin/rag/**` | ADMIN（`ROLE_ADMIN`），普通用户访问返回 HTTP 403 |

前端入口建议：
- 聊天页：检索结果只用于调试/引用展示（Agent 对话时后端自动检索，无需前端调）；
- 管理后台 → 「AI 知识库」菜单：知识库列表 + 文档管理（仅管理员可见）。

## 2. 页面需求

### 2.1 知识库列表页（管理员）

字段：编码、名称、说明、文档数、向量数、嵌入模型、向量维度、状态（active/disabled）、创建时间、更新时间。

操作：
- 新建知识库（弹窗：编码 / 名称 / 说明）
  - **编码规则**：小写字母、数字、中划线，2~64 位，例如 `finance-glossary`；创建后不可修改。
  - 编码即 Agent 配置里 `rag-metadata.knowledge-bases` 的值，建议在弹窗里提示。
- 编辑（只能改名称、说明、状态）
- 删除（二次确认，文案提示：**同时删除该知识库的全部文档与向量，不可恢复**）
- 查看文档（跳 2.2）

状态说明：
- `active`：可检索、可写入；
- `disabled`：不参与检索、不能写入（列表仍然展示）。

### 2.2 文档管理页（管理员）

以知识库编码（`code`）为路由参数：`/admin/rag/{code}/documents`。

列表字段：ID、标题、来源类型（text/file/url）、来源标识、切片数、字符数、状态、入库人 ID、创建时间。

操作：
- **文本入库**：弹窗输入标题 + 正文（多行），提交后展示「切片数 / 字符数」；
- **上传文件入库**：选择 `.md/.txt/.csv/.json/.yml/.yaml/.xml/.sql/.log` 等纯文本，大小 ≤ 10MB；
  PDF/Word 前端应直接提示「请先转成 Markdown/纯文本」；
- **删除文档**：二次确认（后端会先删向量，再逻辑删除记录）；
- 分页：`page` 从 1 开始，`pageSize` 默认 20、最大 100。

### 2.3 检索调试页（可选，登录用户）

输入关键词 + 选择知识库（不选 = 全部启用知识库）+ topK，展示命中片段：相似度、知识库编码、文档标题、切片序号、正文。

用途：管理员验证「资料有没有被正确入库/检索到」，不需要真的发起一次 Agent 对话。

### 2.4 健康检查（管理员）

展示：RAG 是否启用、Qdrant 是否可达、Qdrant 地址、embedding 实现（local/openai）、模型名、向量维度、知识库数量、提示信息。

失败提示建议：
- `qdrantReachable=false` → 「向量库不可达，请检查 Qdrant 服务或 QDRANT_URL 配置」；
- `embeddingType=local` → 提示「当前使用本地哈希向量，仅适合开发验证，生产请配置 EMBEDDING_*」。

## 3. 接口清单

### 3.1 检索（登录用户）

#### POST `/api/rag/search`

请求：

```json
{
  "query": "市盈率怎么算",          // 必填，≤2000 字
  "knowledgeBases": ["finance-glossary"], // 可选，≤5 个；空 = 全部启用知识库
  "topK": 4,                        // 可选，1~20，默认取服务端配置
  "scoreThreshold": 0.0             // 可选，0~1，0 = 不设阈值
}
```

响应 `data`：

```json
{
  "query": "市盈率怎么算",
  "knowledgeBases": ["finance-glossary"],
  "total": 1,
  "elapsedMs": 49,
  "hits": [
    {
      "id": "81b206a8-9f89-35b1-923b-87606075c6a8",
      "knowledgeBase": "finance-glossary",
      "documentId": 1,
      "title": "市盈率与市净率",
      "chunkIndex": 0,
      "score": 0.2923,
      "content": "市盈率（PE）= 股价 / 每股收益……"
    }
  ]
}
```

前端展示：`score` 保留 3 位小数；`content` 可折叠（默认 3 行）。

#### GET `/api/rag/knowledge-bases`

响应 `data`：`[{ "id": 1, "code": "finance-glossary", "name": "金融术语库", "description": "..." }]`

用途：检索页/上传页的知识库下拉框（只返回 `active`）。

### 3.2 知识库管理（ADMIN）

#### POST `/api/admin/rag/knowledge-bases`

```json
{ "code": "finance-glossary", "name": "金融术语库", "description": "金融术语与指标解释" }
```

响应 `data`：

```json
{
  "id": 1,
  "code": "finance-glossary",
  "name": "金融术语库",
  "description": "金融术语与指标解释",
  "collection": "llmai_kb_finance-glossary",
  "embeddingModel": "local-hash-512",
  "vectorSize": 512,
  "status": "active",
  "documentCount": 0,
  "vectorCount": 0,
  "createdAt": "2026-12-04T06:43:48.720Z",
  "updatedAt": "2026-12-04T06:43:48.720Z"
}
```

常见错误：
- `code` 已存在 → `code=400`，`message="知识库编码已存在: xxx"`；
- Qdrant 不可达 → `code=500`，`message` 带 Qdrant 地址与「请确认向量库已启动」。

#### GET `/api/admin/rag/knowledge-bases`

响应 `data`：`KnowledgeBaseResponse[]`（同上结构）。

#### GET `/api/admin/rag/knowledge-bases/{code}`

响应 `data`：`KnowledgeBaseResponse`。

#### PUT `/api/admin/rag/knowledge-bases/{code}`

```json
{ "name": "金融术语库V2", "description": "术语、指标", "status": "active" }
```

三个字段都可选；`status` 只能是 `active` / `disabled`。响应同详情。

#### DELETE `/api/admin/rag/knowledge-bases/{code}`

响应 `data = null`，`message = "ok"`。不可恢复（集合与文档一起删）。

### 3.3 文档管理（ADMIN）

#### POST `/api/admin/rag/knowledge-bases/{code}/documents`

```json
{ "title": "市盈率定义", "content": "市盈率（PE）是股价与每股收益的比值……" }
```

响应 `data`：

```json
{ "documentId": 3, "kbCode": "finance-glossary", "chunkCount": 1, "charCount": 50 }
```

限制：正文 ≤ 500,000 字（服务端 `llm.rag.chunk.max-doc-chars`），切片数 ≤ 500。

#### POST `/api/admin/rag/knowledge-bases/{code}/documents/upload`

`multipart/form-data`：
- `file`（必填）：纯文本文件，≤10MB；
- `title`（可选）：不传则用文件名。

响应同文本入库。

错误示例：`code=400, message="暂不支持 .pdf 文件入库，请上传 Markdown/纯文本（csv/html/...）"`。

#### POST `/api/admin/rag/knowledge-bases/{code}/documents/images`

`multipart/form-data`：
- `file`（必填）：图片文件（png/jpeg/webp/gif/bmp），≤10MB；
- `title`（可选）：不传则用文件名。

整张图片按 **1 个切片**入库，向量基于图片本身的 base64 data URI（需多模态嵌入模型，如
`nvidia/nemotron-3.5-embed-1b`）。响应同文本入库。

#### POST `/api/admin/rag/knowledge-bases/{code}/documents/from-storage?fileKey=xxx&title=yyy`

把 `/api/storage/upload` 上传过的文件（纯文本）直接入库。`title` 可选。响应同文本入库。

#### GET `/api/admin/rag/knowledge-bases/{code}/documents?page=1&pageSize=20`

响应 `data`：

```json
{
  "records": [
    {
      "id": 1,
      "kbCode": "finance-glossary",
      "title": "市盈率与市净率",
      "sourceType": "text",
      "sourceKey": "",
      "chunkCount": 1,
      "charCount": 120,
      "status": "active",
      "createdBy": 1,
      "createdAt": "2026-12-04T06:43:53.000Z"
    }
  ],
  "total": 1,
  "current": 1,
  "size": 20,
  "pages": 1
}
```

#### DELETE `/api/admin/rag/documents/{id}`

响应 `data = null`。后端先删 Qdrant 向量，再逻辑删记录。

### 3.4 健康检查（ADMIN）

#### GET `/api/admin/rag/health`

```json
{
  "enabled": true,
  "qdrantReachable": true,
  "qdrantBaseUrl": "http://127.0.0.1:6333",
  "embeddingType": "local",
  "embeddingModel": "local-hash-512",
  "embeddingDimension": 512,
  "knowledgeBases": 0,
  "message": "ok"
}
```

`message` 会明确写出失败原因（未启用 / Qdrant 不可达 / embedding 不可用）。

## 4. 交互与文案约定

1. 所有删除操作必须二次确认，并写清「文档/向量一并删除，不可恢复」；
2. 入库是同步接口（几十毫秒~几秒），上传大文件时按钮置 loading，避免重复提交；
3. 错误统一走 toast：直接展示响应 `message`（后端文案已是中文可读）；
4. `code=401` → 跳登录；`code=403`（HTTP 403）→ 提示无权限；
5. 列表页在 Qdrant 不可达时仍能打开（`vectorCount` 会是 0），不要因为 `vectorCount=0` 判定「没有数据」。

## 5. 联调样例

```bash
# 1) 登录拿 token
TOKEN=$(curl -s -X POST http://127.0.0.1:8081/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"xiaoyang","password":"admin12345"}' \
  | jq -r '.data.token')

# 2) 建知识库
curl -s -X POST http://127.0.0.1:8081/api/admin/rag/knowledge-bases \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"code":"finance-glossary","name":"金融术语库","description":"金融术语"}'

# 3) 文本入库
curl -s -X POST http://127.0.0.1:8081/api/admin/rag/knowledge-bases/finance-glossary/documents \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"title":"市盈率定义","content":"市盈率（PE）= 股价 / 每股收益。"}'

# 4) 检索
curl -s -X POST http://127.0.0.1:8081/api/rag/search \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"query":"市盈率","topK":3}'
```