# my-world 后台开发文档

> 版本:v0.1(设计稿)
> 前端:Next.js 16(App Router)+ Tailwind CSS v4,已支持 i18n(zh/en)与 PWA
> 现状:前端已用 `src/data/*.json` 模拟数据,API 路由位于 `src/app/api/**/route.ts`;本文档描述真实后台的设计与演进路径。

---

## 1. 项目概述

「I 的 世界」是一个个人数字世界应用,包含五大前端模块:

| 模块 | 路径 | 说明 | 付费点 |
|---|---|---|---|
| 博客 Blog | `/[locale]/blog` | 技术 + 生活双专栏,**支持在线编辑**,内容后台接口提供 | 无 |
| 开源项目 Projects | `/[locale]/projects` | 常用开源项目收藏 + 自研项目推荐,**含知识付费专栏** | 付费专栏 |
| 媒体 Media | `/[locale]/media` | 电影 / 剧集记录,后台提供数据接口 | 无 |
| 工具 Tools | `/[locale]/tools` | 日常小工具合集 | 部分工具高级功能付费 |
| 智能助手 Agent | `/[locale]/agent` | 站内内容搜索 + 大模型通用能力 | 高阶模型限会员 |

设计原则:**每个模块都是独立大功能**(可拆分为独立应用),因此后台采用"模块化服务 + 统一网关"的思路,模块间通过明确定义的接口通信,禁止直接跨模块读库。

---

## 2. 总体架构

### 2.1 演进路径

```
阶段一(当前)          阶段二(推荐)                阶段三(规模扩大后)
Next.js Route Handlers  →  Next.js BFF + 独立后端    →  按模块拆分微服务
+ src/data/*.json          (Node/NestJS 或 Go)          (blog / media / agent ...)
(mock 数据)               + PostgreSQL + Redis          + 消息队列 / 对象存储
```

- **阶段一**:所有 `/api/*` 由 Route Handlers 直接返回 JSON mock(已实现),前端联调零成本。
- **阶段二**:Route Handlers 退化为 BFF(鉴权、聚合、限流),业务与数据落入独立后端;前端只需改 `API_BASE_URL` 环境变量,**接口契约不变**。
- **阶段三**:模块独立部署,网关按 `/api/:module/*` 路由。

### 2.2 技术选型建议

| 层 | 推荐 | 备选 |
|---|---|---|
| 语言/框架 | Node.js + NestJS(模块化与 DDD 契合) | Go + Gin、Next.js Route Handlers(小规模) |
| 数据库 | PostgreSQL 16 | MySQL 8 |
| ORM | Prisma / Drizzle | GORM |
| 缓存 | Redis(会话、限流、热点列表) | — |
| 对象存储 | S3 兼容(博客图片、媒体海报) | Cloudflare R2 |
| 搜索 | PostgreSQL FTS 起步 → Meilisearch | Elasticsearch |
| LLM 接入 | OpenAI 兼容协议,模型可插拔 | — |
| 部署 | Docker + Vercel(前端)/ VPS(后端) | — |

---

## 3. 统一 API 规范

### 3.1 基础约定

- **Base URL**:`/api/v1`(BFF 透传保持 `/api/*` 不变,前端无感)
- **格式**:请求/响应均为 `application/json; charset=utf-8`;时间统一 ISO 8601 UTC
- **鉴权**:`Authorization: Bearer <session_token>`(与现有 `src/lib/auth.ts` 的 HMAC 签名 token 兼容,后期可换 JWT)
- **语言**:客户端通过 `Accept-Language: zh | en` 声明,影响错误消息与多语言字段
- **幂等**:所有非 GET 请求支持 `Idempotency-Key` 头(支付类接口必须)

### 3.2 统一响应结构

```jsonc
// 成功
{ "code": 0, "message": "ok", "data": { /* ... */ } }

// 列表(游标或偏移分页)
{
  "code": 0, "message": "ok",
  "data": {
    "items": [ /* ... */ ],
    "total": 128,
    "page": 1,
    "pageSize": 20
  }
}

// 失败
{ "code": 40101, "message": "登录已过期", "details": null }
```

### 3.3 错误码表

| code | HTTP | 含义 |
|---|---|---|
| 0 | 200 | 成功 |
| 40001 | 400 | 参数校验失败(zod,`details` 返回字段级错误) |
| 40101 | 401 | 未登录 / token 无效或过期 |
| 40301 | 403 | 无权限(如访问付费内容未解锁) |
| 40401 | 404 | 资源不存在 |
| 40901 | 409 | 资源冲突(重复点赞、并发编辑) |
| 42901 | 429 | 触发限流 |
| 50001 | 500 | 服务器内部错误 |
| 50201 | 502 | 上游依赖失败(LLM / 支付渠道 / GitHub) |

### 3.4 限流策略(Redis 令牌桶)

| 范围 | 限制 |
|---|---|
| 匿名全局 | 60 req / min / IP |
| 认证用户 | 300 req / min / user |
| Agent 对话 | 10 msg / min / free,30 / min / supporter |
| 登录接口 | 5 次 / min / IP |

---

## 4. 权限模型

四种角色,按用户级存储,接口用装饰器/中间件声明:

| 角色 | 获得方式 | 权限 |
|---|---|---|
| `visitor` | 未登录 | 浏览公开内容、使用基础工具、Agent 免费模型(限额) |
| `user` | GitHub OAuth 登录 | + 在线评论、收藏、同步偏好、Agent 正常配额 |
| `supporter` | 购买会员(¥19/月) | + 知识付费专栏、付费工具高级功能、Agent 高阶模型 |
| `admin` | 白名单(GitHub ID) | + 全部内容的增删改、用户管理 |

> admin 判定:环境变量 `ADMIN_GITHUB_IDS=123,456`,与现有 OAuth 用户表关联。

---

## 5. 数据模型设计

### 5.1 ER 概览

```
users ─┬─< sessions
       ├─< subscriptions >─── plans
       ├─< orders            (支付流水)
       ├─< purchases          (单次购买:专栏/工具功能)
       └─< conversations ─< messages

posts ─< post_tags >── tags        (博客,category: tech|life)
projects ─< project_picks          (开源项目)
premium_columns ─< premium_articles (知识付费专栏)
media_items                        (电影/剧集)
tools ─< tool_features             (工具及付费功能点)
```

### 5.2 核心表结构

```sql
-- 用户(与 GitHub OAuth 对齐,兼容现有 session payload)
users (
  id            BIGSERIAL PRIMARY KEY,
  github_id     BIGINT UNIQUE NOT NULL,
  login         TEXT UNIQUE NOT NULL,
  name          TEXT,
  email         TEXT,
  avatar_url    TEXT,
  role          TEXT NOT NULL DEFAULT 'user',   -- user|supporter|admin
  locale        TEXT NOT NULL DEFAULT 'zh',     -- 界面语言偏好
  created_at    TIMESTAMPTZ DEFAULT now(),
  updated_at    TIMESTAMPTZ DEFAULT now()
);

-- 博客文章
posts (
  id            BIGSERIAL PRIMARY KEY,
  slug          TEXT UNIQUE NOT NULL,           -- URL 友好标识
  category      TEXT NOT NULL CHECK (category IN ('tech','life')),
  title         TEXT NOT NULL,
  summary       TEXT,                           -- 列表页摘要
  content_md    TEXT NOT NULL,                  -- Markdown 原文
  status        TEXT NOT NULL DEFAULT 'draft',  -- draft|published
  cover_url     TEXT,
  view_count    INT DEFAULT 0,
  author_id     BIGINT REFERENCES users(id),
  published_at  TIMESTAMPTZ,
  created_at    TIMESTAMPTZ DEFAULT now(),
  updated_at    TIMESTAMPTZ DEFAULT now()       -- 在线编辑依赖乐观锁:前端带 If-Match
);

-- 开源项目
projects (
  id            BIGSERIAL PRIMARY KEY,
  name          TEXT NOT NULL,
  description   TEXT NOT NULL,
  repo_url      TEXT NOT NULL,
  star          INT DEFAULT 0,                  -- 定时任务从 GitHub API 同步
  is_own        BOOLEAN DEFAULT false,          -- 自研项目推荐位
  is_premium    BOOLEAN DEFAULT false,          -- 是否关联付费专栏
  sort_order    INT DEFAULT 0,
  created_at    TIMESTAMPTZ DEFAULT now()
);

-- 知识付费专栏 / 文章
premium_columns (
  id            BIGSERIAL PRIMARY KEY,
  title         TEXT NOT NULL,
  description   TEXT,
  price_cents   INT NOT NULL,                   -- 分为单位
  project_id    BIGINT REFERENCES projects(id), -- 可挂在某开源项目下
  created_at    TIMESTAMPTZ DEFAULT now()
);
premium_articles (
  id            BIGSERIAL PRIMARY KEY,
  column_id     BIGINT REFERENCES premium_columns(id),
  title         TEXT NOT NULL,
  content_md    TEXT NOT NULL,                  -- 仅已购用户可读(接口层裁剪)
  sort_order    INT DEFAULT 0,
  is_free_preview BOOLEAN DEFAULT false         -- 免费试读
);

-- 媒体(电影/剧集)
media_items (
  id            BIGSERIAL PRIMARY KEY,
  title         TEXT NOT NULL,
  type          TEXT NOT NULL CHECK (type IN ('movie','tv')),
  year          INT,
  season        INT,                            -- tv 专用
  rating        NUMERIC(3,1),
  platform      TEXT,                           -- Netflix / HBO / 爱奇艺...
  poster_url    TEXT,
  comment       TEXT,                           -- 个人短评
  watched_at    DATE,
  created_at    TIMESTAMPTZ DEFAULT now()
);

-- 工具
tools (
  id            BIGSERIAL PRIMARY KEY,
  name          TEXT NOT NULL,
  description   TEXT NOT NULL,
  entry_url     TEXT,                           -- 外链工具
  is_builtin    BOOLEAN DEFAULT false,          -- 站内实现的小工具
  sort_order    INT DEFAULT 0
);
tool_features (                                  -- 工具的付费功能点
  id            BIGSERIAL PRIMARY KEY,
  tool_id       BIGINT REFERENCES tools(id),
  name          TEXT NOT NULL,
  price_cents   INT NOT NULL,
  is_active     BOOLEAN DEFAULT true
);

-- 会员订阅 / 订单 / 单次购买
plans      (id, code TEXT UNIQUE, name, price_cents, duration_days, is_active)
orders     (id, user_id, plan_id NULL, sku TEXT, amount_cents, channel,  -- alipay|wechat|stripe
            channel_order_id, status,   -- pending|paid|refunded|failed
            paid_at, created_at)
purchases  (id, user_id, sku TEXT UNIQUE,       -- premium_column:12 / tool_feature:3
            order_id BIGINT REFERENCES orders(id), created_at)

-- Agent 会话
conversations (id, user_id, title, model, created_at, updated_at)
messages      (id, conversation_id, role,        -- user|assistant|tool
               content TEXT, tokens INT, tool_calls JSONB, created_at)
```

---

## 6. 模块 API 设计

### 6.1 认证模块 `/api/v1/auth`

沿用现有 GitHub OAuth 流程(`src/app/api/auth/github/**` 已实现,后台负责换发正式会话):

| 方法 | 路径 | 说明 | 权限 |
|---|---|---|---|
| GET | `/auth/github` | 302 → GitHub 授权页,带 `state`(已实现) | 公开 |
| GET | `/auth/github/callback` | 换取 access_token,创建/更新用户,种会话 cookie(已实现) | 公开 |
| GET | `/auth/me` | 当前用户信息(含角色、会员状态) | 登录 |
| POST | `/auth/logout` | 登出,会话失效(已实现) | 登录 |
| PATCH | `/auth/me` | 更新偏好(locale、昵称) | 登录 |

`GET /auth/me` 响应示例:

```json
{
  "code": 0,
  "data": {
    "id": 1, "login": "yangyunli", "name": "Yunli",
    "avatar": "https://avatars.githubusercontent.com/u/1",
    "role": "supporter",
    "locale": "zh",
    "membership": { "plan": "supporter", "expiresAt": "2026-09-01T00:00:00Z" }
  }
}
```

### 6.2 博客模块 `/api/v1/blog`

对应 mock:`src/data/blog.json`(id/title/content/tags/date)。**在线编辑**为本模块核心:

| 方法 | 路径 | 说明 | 权限 |
|---|---|---|---|
| GET | `/blog/posts?category=tech|life&tag=&page=&pageSize=&q=` | 公开列表(仅 published,返回 summary 不返回全文) | 公开 |
| GET | `/blog/posts/:slug` | 文章详情(Markdown 全文),自动 +1 浏览数 | 公开 |
| GET | `/blog/posts/:slug/related` | 相关推荐(同标签) | 公开 |
| POST | `/blog/posts` | 创建文章(draft) | admin |
| PATCH | `/blog/posts/:id` | 在线编辑;`If-Match: <updated_at>` 乐观锁防并发覆盖 | admin |
| POST | `/blog/posts/:id/publish` | 发布 / 撤回 | admin |
| POST | `/blog/posts/:id/cover` | 封面上传(multipart → 对象存储) | admin |
| GET | `/blog/tags` | 标签云 | 公开 |

> 前端在线编辑器保存即调 `PATCH`,失败 40901 时提示"内容已被更新,请刷新合并"。

### 6.3 开源项目模块 `/api/v1/projects`

对应 mock:`src/data/projects.json`(含一条 `type: "premium"` 记录,即付费专栏雏形):

| 方法 | 路径 | 说明 | 权限 |
|---|---|---|---|
| GET | `/projects?own=true|false&page=` | 项目列表;`own=true` 返回自研推荐位 | 公开 |
| GET | `/projects/:id` | 详情;若 `isPremium` 附带专栏摘要与试读 | 公开 |
| GET | `/projects/:id/column` | 关联付费专栏(文章目录 + is_free_preview 标记) | 公开 |
| GET | `/premium/columns/:id` | 专栏详情 | 公开 |
| GET | `/premium/columns/:id/articles/:articleId` | 文章全文;**未购买返回 40301 + 摘要** | 购买后 |
| POST | `/premium/columns/:id/purchase` | 创建购买订单 → 走 6.7 支付 | 登录 |
| POST | `/projects/sync` | 手动触发 GitHub Star 数同步(定时任务每日执行) | admin |

### 6.4 媒体模块 `/api/v1/media`

对应 mock:`src/data/media.json`(title/type/year/rating/platform):

| 方法 | 路径 | 说明 | 权限 |
|---|---|---|---|
| GET | `/media?type=movie|tv&platform=&year=&sort=rating|year&page=` | 列表(海报走 CDN) | 公开 |
| GET | `/media/:id` | 详情 + 个人短评 | 公开 |
| GET | `/media/stats` | 统计:年度观影数、类型分布、平均分 | 公开 |
| POST | `/media` | 新增记录(可先从 TMDB 搜索回填) | admin |
| PATCH | `/media/:id` | 更新评分/短评/观看进度 | admin |
| GET | `/media/search?keyword=` | TMDB 代理搜索(避免前端暴露 API Key) | 登录 |

### 6.5 工具模块 `/api/v1/tools`

对应 mock:`src/data/tools.json`(name/description/url)。站内工具(`is_builtin`)的功能点可付费:

| 方法 | 路径 | 说明 | 权限 |
|---|---|---|---|
| GET | `/tools` | 工具列表,含 `features[]` 及每个功能点的 `locked`(根据当前用户判定) | 公开 |
| GET | `/tools/:id` | 详情 | 公开 |
| POST | `/tools/:id/features/:featureId/purchase` | 解锁付费功能 → 走 6.7 支付 | 登录 |
| POST | `/tools/:id/invoke` | 站内工具服务端执行(如格式化、转换);付费功能点校验权限 | 按功能点 |

### 6.6 Agent 模块 `/api/v1/agent`

对应 mock:`src/data/agent.json`(搜索助手 / 模型洞察两个能力)。前端 `agent-view.tsx` 已有会话列表、模型选择、Token 统计,接口需完整支撑:

| 方法 | 路径 | 说明 | 权限 |
|---|---|---|---|
| GET | `/agent/models` | 可用模型列表(free/supporter 可见不同档位) | 公开 |
| GET | `/agent/conversations` | 会话列表 | 登录 |
| POST | `/agent/conversations` | 新建会话(指定 model) | 登录 |
| DELETE | `/agent/conversations/:id` | 删除会话 | 登录(属主) |
| GET | `/agent/conversations/:id/messages?before=` | 历史消息(游标分页) | 登录(属主) |
| POST | `/agent/chat` | **发送消息,SSE 流式返回**;见下方协议 | 登录 |
| GET | `/agent/usage?month=` | Token 用量统计(前端已展示) | 登录 |

**`POST /agent/chat` 请求:**

```json
{ "conversationId": 42, "content": "推荐一篇关于 Next.js 的博客", "model": "world-4" }
```

**SSE 响应事件流(`text/event-stream`):**

```jsonc
event: delta        // 增量文本
data: {"content":"推荐"}

event: tool_call    // 服务端工具调用过程(前端可展示"正在搜索...")
data: {"tool":"search_site","args":{"q":"Next.js"}}

event: usage        // 结束前推送本次用量
data: {"tokens": 356}

event: done
data: {"messageId": 1024}
```

**服务端工具(Tool Calling):**

| 工具 | 功能 | 实现 |
|---|---|---|
| `search_site` | 站内搜索(博客/项目/媒体/工具聚合) | Meilisearch 多索引查询 |
| `get_media_list` | 查询媒体库 | 直查 media_items |
| `web_search` | 联网搜索 | 第三方搜索 API |
| `model_qa` | 纯大模型问答 | LLM 直连 |

配额:free 10 msg/min、supporter 30 msg/min;高阶模型(`world-pro`)仅 supporter 可选,free 请求时返回 40301。

### 6.7 会员与支付模块 `/api/v1/billing`

支撑三类付费:会员订阅(¥19/月)、知识付费专栏(单次)、工具功能点(单次):

| 方法 | 路径 | 说明 | 权限 |
|---|---|---|---|
| GET | `/billing/plans` | 会员套餐列表 | 公开 |
| POST | `/billing/orders` | 创建订单 `{sku}` → 返回收银台参数(二维码/跳转链接) | 登录 |
| GET | `/billing/orders/:id` | 订单状态(前端轮询) | 登录(属主) |
| POST | `/billing/webhooks/:channel` | 支付渠道回调(验签 → 订单 paid → 发放权益,幂等) | 渠道签名 |
| GET | `/billing/purchases` | 我的已购(专栏/功能点) | 登录 |
| POST | `/billing/subscription/cancel` | 取消续订(当期保留) | supporter |

**权益发放规则**:订单 `paid` 后在事务内写入 `purchases` / 更新 `users.role=supporter`(含 `expiresAt`);所有内容接口读取权限时以 `purchases` 表为准,不冗余判断。

---

## 7. 非功能需求

### 7.1 缓存策略(配合 PWA)

| 数据 | 策略 |
|---|---|
| 博客列表/详情 | CDN Cache-Control: `s-maxage=300, stale-while-revalidate=3600` |
| 媒体/项目列表 | `s-maxage=3600`(低频更新) |
| 工具列表 | `s-maxage=86400` |
| Agent 接口 | `no-store`(SSE 不可缓存) |
| 用户态接口 | `private, no-store` |

前端 Service Worker(`public/sw.js`)对 GET 内容接口采用 stale-while-revalidate,保证离线可浏览最近内容;`/api/agent`、`/api/billing` 永不缓存。

### 7.2 安全

- 输入校验:所有请求体用 zod schema 校验(与前端共享类型可放 `packages/shared`)
- SQL 注入:ORM 参数化;XSS:Markdown 渲染统一 sanitize(前端 react-markdown 已处理,后端存储前二次过滤)
- CSRF:会话 cookie `SameSite=Lax` + 状态变更接口校验 `Origin`
- 支付回调:验签 + `Idempotency-Key` 幂等,金额以服务端订单为准
- 密钥管理:`GITHUB_CLIENT_SECRET`、`AUTH_SECRET`、LLM Key、支付渠道密钥仅存服务端环境变量
- 审计:admin 写操作、支付事件记录审计日志表

### 7.3 i18n

- 错误消息按 `Accept-Language` 返回对应语言;错误码为稳定契约,前端字典兜底
- 内容多语言(如文章双语版):预留 `translations(resource_id, locale, fields JSONB)` 表,阶段二实现

### 7.4 可观测性

- 结构化日志(JSON)+ request_id 贯穿 BFF → 后端
- 指标:QPS、P95 延迟、LLM token 消耗、支付成功率
- 告警:5xx 率 > 1%、支付回调失败、LLM 供应商超时

---

## 8. 环境变量

```bash
# 认证(前端已在用)
GITHUB_CLIENT_ID=
GITHUB_CLIENT_SECRET=
AUTH_SECRET=                # session 签名密钥,生产必改
ADMIN_GITHUB_IDS=           # 逗号分隔的 GitHub ID

# 数据层
DATABASE_URL=postgresql://...
REDIS_URL=redis://...

# LLM
LLM_API_BASE_URL=           # OpenAI 兼容端点
LLM_API_KEY=
LLM_MODELS=world-mini,world-4,world-pro

# 支付
PAY_ALIPAY_APP_ID= / PAY_WECHAT_MCH_ID= / PAY_STRIPE_KEY=

# 第三方
TMDB_API_KEY=               # 媒体模块
SEARCH_API_KEY=             # Meilisearch / 联网搜索
```

---

## 9. 开发里程碑

| 阶段 | 内容 | 前端配合 |
|---|---|---|
| M1(1 周) | 认证 + 用户表 + 统一响应/错误码 + 部署骨架;博客只读接口 | 前端 blog 列表/详情页接真实数据 |
| M2(1-2 周) | 博客在线编辑(admin)+ 媒体 + 项目模块接口 | dashboard 聚合数据接入 |
| M3(2 周) | Agent:会话存储 + SSE + 站内搜索工具 | agent-view 对接 SSE(现有 UI 已具备) |
| M4(2 周) | 支付:会员订阅 + 专栏购买 + 工具功能点 | 定价页/付费墙 UI |
| M5(持续) | 搜索优化(Meilisearch)、多语言内容、PWA 离线策略调优 | SW 缓存策略联调 |

**Mock → 真实切换原则**:接口路径与响应 `data` 结构保持与 `src/data/*.json` 字段兼容(字段名一致、新增字段向后兼容),前端仅需将 fetch 指向 BFF,并处理 `code !== 0` 的错误分支。
