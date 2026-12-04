# llmai-rag：Qdrant 向量 RAG 与 Agent 对接

## 1. 定位

`llmai-rag` 在 `llmai-agent` 之上补一层「可检索的外部知识」：

- **存储**：向量与切片正文放 Qdrant（外部向量库），知识库/文档元数据放 MySQL（`rag_knowledge_bases` / `rag_documents`）；
- **入库**：纯文本 / 上传纯文本文件 / 对象存储里的文件键 → 切片 → 向量化 → 写 Qdrant；
- **检索**：查询向量化 → 指定知识库（或全部）相似度检索 → 合并排序 → 返回带出处与相似度的片段；
- **对接 Agent**：两种方式同时提供
  1. **自动注入**：Agent 的 `rag-metadata.knowledge-bases` 里声明了知识库，每轮提问前先检索，把命中片段追加到 system 消息；
  2. **按需检索**：给该 Agent 自动绑定 `knowledgeSearch` 工具，让模型自己决定什么时候查。

> 关键取舍：**RAG 不可用不能把对话搞挂**。Qdrant 没起、embedding 没额度时，检索返回空并记 WARN，聊天链路照常工作。

## 2. 模块结构

```
llmai-rag
├── config/RagProperties.java          llm.rag.* 配置（qdrant / embedding / chunk / retrieval）
├── config/RagAutoConfiguration.java   自动装配（含配置不完整时退化本地哈希向量）
├── chunk/TextChunker.java             按段落装箱 + 超长段落窗口滑动切片（带 overlap、条数上限）
├── embedding/EmbeddingClient.java     向量化抽象
├── embedding/OpenAiEmbeddingClient.java  OpenAI 兼容 /v1/embeddings（OpenAI/硅基流动/通义/Ollama）
├── embedding/HashEmbeddingClient.java    本地哈希向量（零依赖，开发/测试用）
├── vector/QdrantClient.java           Qdrant REST（建集合/写点/检索/删点/删集合/统计/健康）
├── service/RagKnowledgeBaseService.java  知识库 CRUD（一个知识库 = 一个 Qdrant 集合）
├── service/RagDocumentService.java       文档入库（切片→向量→写库）与删除
├── service/RagRetriever.java             检索 + 上下文拼装 + rag-metadata 解析
├── agent/RagContextAugmenter.java        实现 llmai-agent 的 ContextAugmenter（自动注入）
├── agent/RagTools.java                   @AgentTool knowledgeSearch（按需检索）
└── agent/RagAgentToolBinder.java         启动时把 knowledgeSearch 绑到声明了知识库的 Agent
```

Agent 侧的扩展点是 `llmai-agent/.../ai/context/ContextAugmenter`：
`LlmChatClient.buildMessageList` 在「人设 → 技能目录」之后调用所有增强器，把返回文本拼进 system 消息。
这样 `llmai-agent` 不需要反向依赖向量库实现，后续接别的检索源（ES、数据库全文）加一个实现即可。

## 3. 配置

```yaml
llm:
  rag:
    enabled: true                 # 总开关；false = Agent 提示词与工具清单与接入前完全一致
    auto-inject: true             # 是否自动把检索片段拼进 system
    max-inject-chars: 2000        # 注入上限，防 prompt 爆炸
    qdrant:
      base-url: http://127.0.0.1:6333
      api-key: ""
      timeout-seconds: 10
      collection-prefix: llmai_kb_
      wait-on-write: true
    embedding:
      type: local                 # local（哈希，开发用）/ openai（OpenAI 兼容 /embeddings）
      base-url: ""                # 留空沿用 llm.base-url
      api-key: ""                 # 留空沿用 llm.api-key
      model: text-embedding-3-small
      input-type: ""                # NVIDIA 不对称模型（nemotron-3.5-embed-1b）传 passage/query，其余留空
      dimension: 0                # 0 = 以接口返回为准
      batch-size: 16
    chunk:
      size: 500                   # 单切片字符数
      overlap: 80
      max-chunks-per-doc: 500
      max-doc-chars: 500000
    retrieval:
      top-k: 4
      score-threshold: 0.0        # 0 = 不设阈值
      max-knowledge-bases: 5
      fail-fast: false            # false = 检索失败返回空，不阻断对话
```

环境变量（`.env.example` / `local.env`）：`QDRANT_URL`、`QDRANT_API_KEY`、`LLM_RAG_ENABLED`、
`LLM_RAG_AUTO_INJECT`、`EMBEDDING_TYPE`、`EMBEDDING_BASE_URL`、`EMBEDDING_API_KEY`、`EMBEDDING_MODEL`、
`EMBEDDING_DIMENSION`、`EMBEDDING_INPUT_TYPE`。

### 3.1 为什么默认 `type=local`

本地哈希向量（512 维，英文词 + 中文单字/二字切分 + L2 归一化）**零外部依赖**：
没配 embedding 额度也能把「入库 → 检索 → 拼 prompt」整条链路跑通、写测试。
它本质是词面匹配、**没有语义泛化**，生产必须切到 `openai`（任意 OpenAI 兼容 `/v1/embeddings`，如 BAAI/bge-m3）。

### 3.2 维度一致性

Qdrant 集合建好后维度不可更改：
- 建知识库时按当前 embedding 模型的实际维度建集合，并记录在 `rag_knowledge_bases.vector_size`；
- 集合已存在但维度不一致 → 直接报错（`llm.rag.embedding` 换模型必须删库重建），**不会自动重建**，避免误删向量。

### 3.3 NVIDIA nemotron 说明

`nvidia/nemotron-3.5-embed-1b`（`https://integrate.api.nvidia.com/v1`）是不对称模型，**必须传
`EMBEDDING_INPUT_TYPE=passage`**（入库/检索都用 passage），否则网关直接 422。实测文本返回 **2048 维**。
它能吞图片（传 base64 data URI），但生产级多模态检索建议开通 NVIDIA 视觉嵌入模型
（`llama-3.2-nemoretriever-1b-vlm-embed-v1` / `nvclip`，当前账号需单独授权，否则 404）。

## 4. 数据模型

### 4.1 MySQL（迁移脚本 `app/src/main/resources/sql/migrations/007_rag.sql`）

| 表 | 说明 |
|----|------|
| `rag_knowledge_bases` | 知识库：`code`（业务唯一，Agent 里写它）、`collection`（Qdrant 集合名）、`embedding_model`、`vector_size`、`status`、`deleted` |
| `rag_documents` | 文档：`kb_id`/`kb_code`、`title`、`source_type`（text/file/url）、`source_key`、`chunk_count`、`char_count`、`deleted` |

`code` 上有唯一索引：逻辑删除后再建同名知识库会**复用历史行**（置 `deleted=0`、`status=active`），
不会撞唯一键（这个坑在容器实测时踩过一次，已修复并加单测）。

### 4.2 Qdrant

- 集合名 = `llm.rag.qdrant.collection-prefix` + `code`（非法字符转 `_`）；
- 向量：`{size, distance: Cosine}`；
- 点 ID：`UUID.nameUUIDFromBytes(docId + ":" + chunkIndex)`（确定性，重复入库同文档会覆盖旧点）；
- payload：`doc_id`、`kb_code`、`title`、`chunk_index`、`content`。

检索兼容性：优先调新版 `POST /collections/{c}/points/query`（1.12+ 通用查询），
返回 404 时回退旧版 `POST /collections/{c}/points/search`，集合不存在则视为无命中（不报错）。

### 4.3 写入一致性

向量库与 MySQL 没有分布式事务，入库顺序是：
**先插 `rag_documents` 拿自增 ID → 再分批向量化 + 写 Qdrant → 失败则删掉已写向量并物理删掉记录**。
测试覆盖了这条补偿路径（`RagDocumentServiceTest.ingestCompensatesWhenVectorWriteFails`）。

## 5. Agent 对接

### 5.1 配置即生效

```yaml
llm:
  agents:
    financeAgent:
      # ... 其它配置
      rag-metadata:
        knowledge-bases:
          - finance-glossary      # 与 rag_knowledge_bases.code 一致
          - annual-reports
        auto-inject: true         # 可选，false = 只绑工具、不自动注入
```

启动日志会打印：

```
🔗 绑定 knowledgeSearch -> Agent financeAgent（知识库: [finance-glossary, annual-reports]）
✅ RAG 工具绑定完成: 1 个 Agent = [financeAgent]
```

> 顺带修掉一个既有缺陷：`AgentBootstrap` 以前只把 `desc/tools/route-example/...` 搬到 Agent 上，
> **`rag-metadata` 被丢掉**（只有 `FinanceAgentBootstrap` 手工读），导致 yml 里配的知识库对其它 Agent 无效。
> 现在 `AgentBuilder.ragMetadata(instance.getRagMetadata())` 已补上。
>
> 另一个坑：YAML 数组绑定到 `Map<String,Object>` 字段时是 `{0=xxx, 1=yyy}` 的索引键形式，
> `RagRetriever.knowledgeBasesOf` 已同时支持 `Collection` / `Map` / 逗号字符串三种形态。

### 5.2 自动注入长什么样

注入块追加在 system 消息里（人设、技能目录之后，语义记忆协议之前）：

```
【知识库资料 · 向量检索结果】
下面是从企业知识库检索到的资料片段，请优先依据它们回答；资料没有覆盖的内容要明确说「知识库里没有」，
不要编造；引用时标注出处（知识库/文档标题）。
1. [finance-glossary｜市盈率定义] 相似度 0.362
市盈率（PE）是股价与每股收益的比值，用于衡量估值高低。……
```

未命中时**不注入任何内容**（不往 prompt 里塞「没有资料」的噪声）。

### 5.3 knowledgeSearch 工具回喂文案

| 场景 | 前缀 | 后续指令 |
|------|------|----------|
| 命中 | `【知识库检索结果】` | 只依据资料回答并标注出处 |
| 无命中 | `【知识库无结果】` | 换更短的关键词再试，仍没有就直说没有 |
| 失败/未启用 | `【知识库检索失败】` | 说明原因，基于通用知识回答 |

`【知识库检索失败】` 已加入 `llm.tool-cache.exclude-result-prefixes` 默认值，失败结论不会被缓存 5 分钟。

## 6. 接口

Swagger 分组「AI 知识库（RAG）」（`ragApi`，路径 `/api/rag/**` 与 `/api/admin/rag/**`）。

| 方法 | 路径 | 权限 | 说明 |
|------|------|------|------|
| POST | `/api/rag/search` | 登录 | 向量检索，`knowledgeBases` 空 = 全部启用知识库 |
| GET | `/api/rag/knowledge-bases` | 登录 | 可检索知识库清单（下拉框） |
| POST | `/api/admin/rag/knowledge-bases` | ADMIN | 新建知识库（同时建 Qdrant 集合） |
| GET | `/api/admin/rag/knowledge-bases` | ADMIN | 知识库列表（含文档数、向量数） |
| GET | `/api/admin/rag/knowledge-bases/{code}` | ADMIN | 详情 |
| PUT | `/api/admin/rag/knowledge-bases/{code}` | ADMIN | 改名称/说明/状态 |
| DELETE | `/api/admin/rag/knowledge-bases/{code}` | ADMIN | 删集合 + 逻辑删文档与知识库 |
| POST | `/api/admin/rag/knowledge-bases/{code}/documents` | ADMIN | 文本入库 |
| POST | `/api/admin/rag/knowledge-bases/{code}/documents/upload` | ADMIN | 上传纯文本文件入库（≤10MB） |
| POST | `/api/admin/rag/knowledge-bases/{code}/documents/from-storage` | ADMIN | 按对象存储 key 入库 |
| GET | `/api/admin/rag/knowledge-bases/{code}/documents` | ADMIN | 文档分页 |
| DELETE | `/api/admin/rag/documents/{id}` | ADMIN | 删除文档（先删向量） |
| GET | `/api/admin/rag/health` | ADMIN | Qdrant 连通性 + 当前 embedding 实现/维度 |

所有接口统一三段式 `{code, message, data}`，错误由 `BusinessException` 走全局异常处理器。

## 7. 部署

Qdrant 单机（本地镜像 `docker.1ms.run/qdrant/qdrant:latest`，已存在无需联网安装）：

```bash
docker run -d --name llmai-qdrant -p 6333:6333 -p 6334:6334 \
  -v "$PWD/qdrant_storage:/qdrant/storage" docker.1ms.run/qdrant/qdrant:latest
```

应用侧只需 `QDRANT_URL=http://127.0.0.1:6333`（容器内互访时写 `http://qdrant:6333`）。

## 8. 测试

`llmai-rag` 共 55 个用例（全部通过）：

| 测试 | 覆盖点 |
|------|--------|
| `TextChunkerTest` | 空文本、段落装箱、超长段落重叠硬切、条数截断、非法参数 |
| `HashEmbeddingClientTest` | 确定性、归一化、相关文本相似度更高、批量顺序 |
| `OpenAiEmbeddingClientTest` | 请求体/鉴权头、维度懒探测、维度不一致报错、HTTP 失败、连接失败（本地 HttpServer 打桩） |
| `QdrantClientTest` | 建集合、维度校验、写点/删点 payload、新版 query 接口、老接口回退、集合缺失返回空、健康检查 |
| `RagKnowledgeBaseServiceTest` | 集合命名、建库、重复编码拒绝、逻辑删除后重建复用历史行、删库联动、Qdrant 故障降级 |
| `RagDocumentServiceTest` | 入库成功、写向量失败补偿、非法输入、删文档、二进制文件拒绝 |
| `RagRetrieverTest` | rag-metadata 解析（列表/Map/逗号串）、合并排序、topK、关闭开关、失败降级、上下文拼装与截断 |
| `RagToolsTest` | 工具四种回喂文案 |
| `RagContextAugmenterTest` | 注入、无知识库跳过、`auto-inject: false`、全局关闭、异常吞掉 |

Agent 侧接线测试：`llmai-agent/src/test/java/com/yangyun/llmai/ai/context/ContextAugmenterTest`（增强内容进入 system 消息、异常不影响对话、按 order 排序）。

### 8.1 容器实测结论（2026-12）

- Qdrant 起容器后：`/api/admin/rag/health` → `{enabled:true, qdrantReachable:true, embeddingType:local, embeddingDimension:512}`；
- 建库 → Qdrant 集合 `llmai_kb_finance-glossary`（size=512 / Cosine）自动创建；
- 文本入库 → `chunkCount=1`，Qdrant `points_count=1`；
- 检索「市盈率怎么算」→ 命中正确切片（score 0.29）；
- 上传 Markdown → 命中「员工年假制度」（score 0.506），PDF 上传被 400 拒绝；
- 删文档 → Qdrant 点数下降；删知识库 → 集合消失；
- 普通用户访问 `/api/admin/rag/**` → 403，`/api/rag/search` → 200；
- `POST /api/ai/chat?agent=financeAgent` 问「市盈率是什么」→ 日志 `📎 Agent[financeAgent] 注入 RAG 上下文`，
  发给模型的 system 消息里含检索片段，`knowledgeSearch` 已在 tools 清单里，最终回答引用了知识库原文。

## 9. 已知边界

1. 只解析纯文本（`.md/.txt/.csv/.json/.yml/.yaml/.xml/.sql/.log` 等）；PDF/Word 需先转文本（未引入解析库，符合「不擅自安装软件」）。
2. 单文档 500k 字符 / 500 切片上限，超出截断并在最后一块标注「已截断」。
3 不支持 payload 过滤（按知识库分集合实现隔离）；权限模型只到「登录可查 / ADMIN 可管」。
4. 未做增量重建：换 embedding 模型必须删库重建。