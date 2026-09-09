# Go Web 项目功能规格说明书（用于迁移至 Java）

> **文档目的**：本文档完整描述一个 Go（Gin）单体后端项目的全部功能，作为将其迁移到 Java 项目的唯一需求依据。文档按模块组织，AI 可按模块逐一实现。
>
> **源码对照**： 

| 源文件 | 职责 |
|---|---|
| `main.go` | 程序入口、优雅停机 |
| `internal/server/server.go` | Server 组装、配置加载 |
| `internal/server/routes.go` | 路由注册、中间件、登录/注册、日志配置 |
| `internal/server/tokenutils.go` | JWT 生成与解析 |
| `internal/database/database.go` | SQLite 连接、建表、通用查询 |
| `internal/utils/enToDe.go` | AES 加解密工具 |
| `internal/server/bot.go` | Telegram Bot 全部功能 |
| `internal/server/webSocket.go` | WebSocket 房间聊天 |

| `internal/server/file.go` | 本地文本文件查看/保存 |
| `internal/server/systemInfo.go` | 系统信息、命令执行、目录遍历、HTTP 工具 |

---

## 1. 项目概述

这是一个**个人服务器管理 + Telegram Bot 运营平台**，单进程单体应用，核心能力：

1. 用户体系：注册 / 登录（JWT 鉴权），区分 `admin` 与普通 `user` 角色。
2. Telegram Bot 管理：多 Bot 接入、Webhook 回调接收、粉丝消息记录、群发文本/模板公告/富媒体卡片消息。
3. WebSocket 房间：基于"房间"的实时消息广播与点对点私信。
4. 文件服务：服务器本地文本文件查看/保存、任意目录文件上传（ZIP 自动解压）、目录递归遍历。均有路径穿越防护。
5. 系统监控与运维：CPU/内存/主机/进程信息查询、管理员远程执行 Shell 命令、只读 SQL 查询。
6. HTTP 工具：股票行情代理转发、远端 URL 内容 Base64 解码。

**部署形态**：读取同目录 `.env` 配置；SQLite 单文件数据库；Docker 单容器运行；监听端口默认 `8081`。

---

## 2. 技术栈与 Java 迁移映射建议

| 能力 | Go 实现 | Java 迁移建议 |
|---|---|---|
| Web 框架 | Gin v1.10 | Spring Boot 3.x + Spring Web MVC |
| 数据库 | SQLite（go-sqlite3，WAL 模式） | SQLite JDBC（`org.xerial:sqlite-jdbc`）或按需换 MySQL；MyBatis-Plus / Spring Data JPA 均可 |
| 密码哈希 | bcrypt（golang.org/x/crypto） | spring-security-crypto 的 `BCryptPasswordEncoder`（与 Go bcrypt 哈希互相兼容） |
| JWT | golang-jwt/v5，HS256 | jjwt（`io.jsonwebtoken:jjwt`）或 nimbus-jose-jwt，HS256 |
| Telegram Bot | telegram-bot-api v4（长轮询库但实际只用 SetWebhook/Send） | 直接用 OkHttp/WebClient 调 Telegram Bot HTTP API（`https://api.telegram.org/bot{token}/…`），无需 SDK；或用 TelegramBots 库 |
| WebSocket | gorilla/websocket（原生 WS，非 STOMP） | Spring WebSocket（`TextWebSocketHandler`，原生 WS 端点，不用 STOMP 以保持行为一致） |
| Git 操作 | go-git v5（纯 Go 实现 clone/pull/commit/push） | Eclipse JGit（纯 Java，支持 clone/pull/commit/push 与 CredentialsProvider）；失败回滚逻辑用普通文件 IO 实现 |
| 系统信息 | gopsutil v3（cpu/mem/host/process） | oshi-core（`com.github.oshi:oshi`） |
| 日志 | logrus + file-rotatelogs + lfshook（按天切割、保留 7 天、双写控制台和文件） | Logback：`RollingFileAppender`（按天滚动 + `MaxHistory=7`）+ ConsoleAppender |
| CORS | gin-contrib/cors（白名单 + 允许凭证） | Spring `CorsConfiguration` 或 `WebMvcConfigurer` |
| 参数校验 | gin binding tag | `spring-boot-starter-validation`（JSR-380 注解） |
| 配置加载 | godotenv 自动加载 `.env` | `spring.config.import=optional:file:.env[.properties]` 或自定义 EnvironmentPostProcessor |

---

## 3. 环境变量清单

启动时从工作目录 `.env` 文件加载（不存在则使用进程环境变量）。**必须项缺失时应用应快速失败**：

| 变量名 | 必填 | 示例/默认值 | 用途 |
|---|---|---|---|
| `PORT` | 否 | `8081` | HTTP 监听端口 |
| `BLUEPRINT_DB_URL` | 否 | `./server.db` | SQLite 数据库文件路径 |
| `JWT_SECRET` | **是** | 长度 ≥ 32 的字符串 | JWT 签名密钥，不足 32 位时**启动即 panic** |
| `KEY` | **是**（Bot 功能依赖） | 任意字符串 | AES 加解密密钥（Bot token 落库加密用） |
| `webhookURL` | **是**（Bot 功能依赖） | `https://xxx/serverApi/public/hook/` | Telegram Webhook 地址前缀，实际地址 = 前缀 + 明文botToken |
| `REPO_NAME` | **是** | `my-cognition` | 目标仓库名；缺失时启动 panic |
| `STOCK_HTTP_URL` | 否 | 东方财富行情 API 完整 URL | 股票代理接口的上游地址 |
| `FILE_ROOT` | 否 | `./` | 文件服务的允许根目录（防穿越边界） |
| `ALLOWED_WS_ORIGIN` | 否 | 无 | 追加放行的 WebSocket Origin |

---

## 4. 数据库设计（SQLite）

连接参数：WAL 模式、`busy_timeout=5000ms`、**最大连接数 1**（单写者，避免锁竞争）。迁移到 Java 时若继续用 SQLite 应保持等效串行化策略；若换 MySQL 可去掉该限制。

### 4.1 表结构 DDL（建表语句幂等，启动时执行）

```sql
-- Telegram 用户绑定表（bot 的粉丝）
CREATE TABLE IF NOT EXISTS t_users (
    user_id       BIGINT PRIMARY KEY,      -- Telegram 用户ID（主键，upsert 冲突键）
    username      VARCHAR(100),
    chat_id       BIGINT,
    token         TEXT,                    -- 所属 bot token（AES加密后的密文hex）
    first_message DATETIME
);

-- 平台登录用户表
CREATE TABLE IF NOT EXISTS users (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT,
    password TEXT,                          -- bcrypt 哈希
    role     TEXT NOT NULL DEFAULT 'user'   -- 'user' | 'admin'
);

-- Bot 注册表
CREATE TABLE IF NOT EXISTS bots (
    id     INTEGER PRIMARY KEY AUTOINCREMENT,
    token  TEXT,                           -- AES加密后的密文hex（注意：库里存的是密文）
    active INTEGER NOT NULL DEFAULT 1      -- 1 启用 / 0 停用
);

-- Telegram 消息流水表
CREATE TABLE IF NOT EXISTS user_message (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    token        TEXT,
    user_id      INTEGER NOT NULL,
    message_id   INTEGER NOT NULL,
    video_id     INTEGER,
    file_name    TEXT,
    message_type TEXT,      -- text | photo | video | file | voice | callback | announcement | file(发送侧)
    content      TEXT,
    created_at   TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- 日志预留表（当前代码仅建表未使用）
CREATE TABLE IF NOT EXISTS logs (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    bot_token  TEXT,
    type       TEXT,
    content    TEXT,
    created_at TEXT
);
```

### 4.2 初始化逻辑（应用启动、路由注册前同步执行）

1. 执行上述建表语句。
2. 兼容旧库：检查 `users` 表是否有 `role` 列（PRAGMA table_info），没有则 `ALTER TABLE users ADD COLUMN role TEXT NOT NULL DEFAULT 'user'`。
3. 种子数据：若 `users` 表为空，插入默认管理员 `username=xiaoyang, password=bcrypt("admin"), role='admin'`。

### 4.3 敏感字段加密约定（重要）

- 存入 `bots.token`、`t_users.token`、`user_message.token` 的值一律是 **AES 加密后的十六进制密文**（见模块 C）。
- 内存中的 Bot 注册表以**明文 token** 为 key。因此业务流程中频繁出现「前端传密文 → 解密得明文 → 查内存 Map」的模式，Java 版必须保持一致（除非整体重新设计加密方案，但需同时迁移存量数据）。

---

## 5. 全局横切机制

### 5.1 统一响应约定（保持兼容）

- 大多数接口返回 JSON，携带 `code` 字段（200 成功 / 400 客户端错误 / 500 服务端错误），配合 `message`、`data`、`result` 等字段之一。
- 注意：原项目部分错误响应的 HTTP 状态码也是 200（尤其 Bot 模块），靠 body 里的 `code` 区分。Java 迁移时**建议保持一致以保证前端兼容**，或在文档中明确改造点。
- 认证失败：HTTP 401 + `{"code":401,"message":"..."}`；权限不足：HTTP 403 + `{"code":403,"message":"需要管理员权限"}`。

### 5.2 认证中间件（JWT Bearer）

对 `/api/**` 生效（`/public/**` 不鉴权）：

1. 取请求头 `Authorization`，缺失 → 401 `"Authorization header is required"`。
2. 必须为 `Bearer <token>` 格式 → 否则 401。
3. 用 HS256 + `JWT_SECRET` 验签解析，失败/过期 → 401 `"Invalid or expired token"`。
4. 校验 claims 中 `user_id != 0 && username != ""` → 否则 401 `"Invalid token claims"`。
5. **回查数据库**确认用户存在（`SELECT username, role FROM users WHERE username=?`），不存在 → 401 `"User does not exist"`；role 为空视为 `user`。
6. 将 `userID`、`username`、`role` 写入请求上下文，供后续 Handler 使用。
7. 鉴权之后挂**异常兜底中间件**：捕获一切未处理异常，记录堆栈日志，返回 `code=500, message="服务器内部错误"`。

### 5.3 管理员中间件

在认证中间件之后使用：上下文中 `role != "admin"` → 403 `"需要管理员权限"`。

### 5.4 CORS

- 放行 Origin：`http://localhost:3000`、`http://localhost`、`http://localhost:8081`
- Methods：GET、POST、PUT、DELETE、OPTIONS、PATCH
- Headers：Accept、Authorization、Content-Type
- AllowCredentials：true

### 5.5 日志

- 同时输出控制台与文件 `./logs/app.log`；按天切割（文件名带 `%Y%m%d` 后缀），最新文件软链到 `app.log`，保留 7 天。
- HTTP 访问日志格式：`yyyy-MM-dd HH:mm:ss [状态码] METHOD PATH 耗时 客户端IP`，写入日志文件。
- 时间格式统一 `yyyy-MM-dd HH:mm:ss`。

### 5.6 HTTP Server 参数与生命周期

- Multipart 内存上限：8MB。
- 超时：Read 10s / Write 30s / Idle 60s。
- 优雅停机：捕获 SIGINT/SIGTERM → 最长等 5 秒排空请求 → 退出。

### 5.7 启动流程顺序（必须遵守）

1. 加载配置（`JWT_SECRET` 校验、GitHub 三项校验，不满足即启动失败）。
2. 创建 GitService（构建带 OAuth Token 的 GitHub 客户端）。
3. 初始化数据库连接 + 同步执行建表/迁移/种子数据（必须在路由可用前完成，消除竞态）。
4. 注册路由与中间件，启动 HTTP 服务。
5. **异步**初始化 Bot（一次性）：查询
   ```sql
   SELECT DISTINCT t.token FROM t_users t INNER JOIN bots b ON t.token = b.token WHERE b.active = 1
   ```
   对每条密文 token：AES 解密 → 为空则跳过告警 → 调 Telegram `setWebhook`（URL=`{webhookURL}{明文token}`）→ 成功则放入内存 Bot 表。
   > 注意 JOIN 语义：只有**至少有一条 t_users 记录**且 active=1 的 bot 才会被初始化。

---

## 6. 模块 A：认证与用户管理

### 6.1 POST `/public/login`

- 请求体：`{"username": string(必填), "password": string(必填)}`
- 流程：
  1. 按 username 查 `users` 表取 `id, password, role`；查询出错 → 500 `"Failed to login"`；无记录 → 400 `"Invalid username or password"`。
  2. bcrypt 校验密码，失败 → 400 `"Invalid username or password"`。
  3. role 为空补 `'user'`。
  4. 生成 JWT（见下），返回：
  ```json
  {"token": "...", "expires": <now+2h 的 unix 秒>, "role": "user|admin", "code": 200}
  ```

### 6.2 JWT 规范（tokenutils.go）

- 算法：HS256，密钥 = `JWT_SECRET` 字节（要求长度 ≥32，否则启动失败）。
- 自定义 Claims：
  - `user_id`: uint
  - `username`: string
  - `role`: string
  - 标准声明：`exp`=now+2h、`iat`=now、`nbf`=now、`iss="go-web-server"`、`sub=username`
- 解析验证：**只接受 HMAC 签名算法**（拒绝 alg 混淆攻击），其余按标准校验。
- Java 提示：jjwt 生成时设置相同 claim 名（`user_id`、`username`、`role`、`iss`、`sub`），保证旧 token 可平滑过渡。

### 6.3 POST `/public/register`

- 请求体：`{"username": 必填,min=3, "password": 必填,min=8}`
- 流程：查重（已存在 → 400 `"用户名已存在"`）→ bcrypt(DefaultCost≈10) 哈希 → 插入 `users(username, password)`（role 使用表默认 `'user'`）→ 200 `"User registered successfully"`。
- 错误：参数不合法 400（返回校验器错误信息）；DB 异常 500 `"Failed to register user"`。
---

## 7. 模块 B：加解密工具（utils/enToDe.go）

Bot 模块的强依赖，必须最先实现且**与 Go 版本二进制兼容**（存量密文要能解出来）。

### 7.1 加密 `Encrypt(plainText) -> hexString`

1. 密钥派生：`key = SHA-256(KEY环境变量)` 得 32 字节 AES-256 密钥（KEY 未配置报错）。
2. PKCS7 填充至 16 字节块大小。
3. 生成 16 字节**随机 IV**（每次加密不同）。
4. AES-CBC 加密。
5. 输出 = `hex(IV ‖ ciphertext)`（IV 在前）。
6. Java：`Cipher.getInstance("AES/CBC/PKCS5Padding")` + `SecureRandom` 生成 IV，结果 hex 小写编码。

### 7.2 解密 `Decrypt(hexString) -> plainText`

1. hex 解码。
2. **先尝试新格式**：前 16 字节为 IV，其余为密文，用 SHA256 派生密钥解密 + 去 PKCS7 填充；成功即返回。
3. 失败则回退**旧格式**（历史兼容）：直接把 `KEY` 原始字节当密钥（16/24/32 字节均可），取其**前 16 字节作 IV**，整段数据为密文，解密去填充。
4. 填充校验：padding 值 >16 或 >总长 → 报错 `"填充数据非法"`；空密文报错。
5. Java：需同样实现双格式回退，否则历史数据无法读取。

---

## 8. 模块 C：Telegram Bot 管理（bot.go）

### 8.1 内存 Bot 注册表

- 结构：`Map<明文token, BotClient>`，并发安全（读写锁）。操作：`get/set/delete`。
- `BotClient` 封装对该 token 的 Telegram API 调用能力（sendMessage、sendVideo、sendDocument、sendPhoto、answerCallbackQuery、setWebhook）。
- Java 建议：`ConcurrentHashMap<String, TelegramClient>`，client 可以只是持有 token 的轻量 HTTP 封装。

### 8.2 工具函数

- `isVideo(filename)`：扩展名 ∈ {`.mp4`, `.mov`, `.avi`, `.mkv`} → true。
- `replacePlaceholder(tpl, name, value)`：替换 `{{name}}` 占位符。
- `isValidURL(raw)`：可被 URL 解析，scheme ∈ {http, https, tg} 且 host 非空。

### 8.3 接口明细

#### POST `/api/bot/add` —— 添加 Bot

- 请求体：`{"token": "<AES密文hex>"}`（前端传的是加密形式）
- 流程：
  1. 解密得到明文 token；失败 → `{code:400,"Failed to decrypt token"}`。
  2. `DELETE FROM bots WHERE token = ?`（按密文删旧记录）。
  3. 若内存中不存在该明文 token：调 Telegram `setWebhook({webhookURL}{明文token})` 初始化；失败 → `{code:400,"bot init fail","output":err}`。
  4. upsert 入库：`INSERT INTO bots(token, active) VALUES(?,1) ON CONFLICT(token) DO UPDATE SET token=?, active=1`（bots.token 无唯一索引，冲突子句实际不生效，先删后插保证幂等）。
- 成功：`{code:200,"Bot added successfully"}`。

#### GET `/api/bot/bots` —— Bot 列表

- `SELECT * FROM bots` → `{code:200,"data":[rows]}`；出错 `{code:400,"message":err}`。

#### POST `/api/bot/toggle` —— 启用/停用

- 请求体：`{"token":"<密文>", "active": bool}`
- 先 `UPDATE bots SET active=? WHERE token=?`（按密文）。
- active=true：解密 token → 新建 BotClient 校验 token 有效（无效 `{code:400,"Invalid bot token"}`）→ 放入内存表 → `"Bot enabled"`。
- active=false：从内存表移除 → `"Bot disabled"`。（注意：不删除 webhook。）

#### POST `/api/bot/delete` —— 删除 Bot

- 请求体：`{"token":"<密文>"}`。删除 DB 记录 + 移除内存实例。`{code:200,"Bot deleted"}`。

#### GET `/api/bot/userId?token=<密文>` —— 查询某 Bot 的用户

- token 为空 → `{code:400,"token is empty"}`；查 `t_users WHERE token=?` → `{code:200,"data":[rows]}`。

#### POST `/api/bot/sendMessage` —— 发送文本

- 请求体：`{"token":"<密文>", "user_id": int64, "text": string}`
- 流程：解密 → 取内存 Bot（无 → `"Bot not found"`）→ `SELECT chat_id FROM t_users WHERE user_id=?`（无/0 → `"ChatID not found"`）→ 发送文本 → 写入 `user_message(token,user_id,message_id,'text',content,now)`。
- ⚠️ **原代码 Bug**：该 INSERT 有 6 个占位符但只传了 5 个参数（漏传 token），导致消息记录实际总是失败（错误被忽略）。Java 版应修正：补齐 token 参数。
- 成功：`{code:200,"Message sent"}`。

#### POST `/api/bot/upload` —— 通过 Bot 发送文件

- multipart/form-data：`token`(密文)、`chat_id`(字符串转int64)、`file`。
- 流程：文件保存到 `./uploads/<原始文件名>` → 解密取 Bot → 判断 `isVideo` → 视频(`sendVideo`)否则文档(`sendDocument`) → 从响应提取 `file_id`（video/document 二选一）→ 写 `user_message(token,user_id=chat_id,message_id,'file',file_name=文件名,content=file_id,created_at)`。
- 成功：`{code:200,"File sent","file_id":"..."}`。

#### POST `/public/hook/{token}` —— Telegram Webhook 回调（公开接口！）

- 路径参数 token 为**明文** botToken；body 为 Telegram `Update` JSON。
- 内存中无此 token → `{code:400,"Bot not found"}`。
- **普通消息分支**（update.message ≠ null）：
  - 提取：userId=msg.from.id、username、chatId、messageId、text；
  - 类型判定优先级：photo（取数组最后一个元素的 file_id）＞ video（file_name=file_id, video_id=file_size）＞ document（file_name=文件名）＞ voice（file_name=file_id），默认 `text`；
  - upsert `t_users`：`INSERT(token密文,user_id,username,chat_id,first_message=now) ON CONFLICT(user_id) DO UPDATE SET chat_id=?, username=?`；
  - 插入 `user_message(token密文,user_id,message_id,message_type,file_name,video_id,content=text,created_at=now)`；
  - 两步 DB 失败仅记日志不影响响应。
- **回调按钮分支**（update.callback_query ≠ null）：插 `user_message(...,message_type='callback',content=cb.data)`，并调用 `answerCallbackQuery(cb.id, "✅ Received")`。
- 固定返回 `{code:200,"status":"ok"}`。

#### GET `/api/bot/getAllMessage`

- `SELECT * FROM user_message ORDER BY created_at DESC` → `{code:200,"data":[rows]}`。

#### POST `/api/bot/sendTemplate` —— 模板公告群发

- 请求体：`{"token":"<密文>", "template": string, "date": string}`
- 流程：解密取 Bot → 查 `t_users WHERE token=?`（密文条件）逐行：
  1. 渲染模板：`{{name}}`→username，`{{date}}`→传入 date；
  2. 发送文本消息（单发失败仅记日志，继续下一个）；
  3. 写 `user_message(token密文, user_id, message_type='announcement', content=渲染后文本, created_at)`（此 INSERT 未写 message_id/file_name/video_id）。
- 成功：`{code:200,"Announcement sent"}`。

#### POST `/api/bot/sendMarkdown` —— 富媒体卡片消息

- 请求体：
```json
{
  "type": "text | img | video",
  "token": "<密文>",
  "template": "Markdown 正文/caption",
  "date": "",
  "buttons": [ {"buttons": [{"text":"iOS下载","url":"https://..."}]} ],  // 二维结构：行→按钮
  "photo_url": "",  
  "video_url": ""   
}
```
- 校验规则（任一失败 → `{code:400, message:"第 X 行第 Y 个按钮：..."}`）：
  1. 按钮 text 非空；
  2. 按钮 url 非空且 `isValidURL` 通过（http/https/tg）；
  3. **每行按钮 ≤ 3 个**（Telegram 限制）；
  4. **按钮总数 ≤ 10 个**。
- 收件人：`SELECT chat_id FROM t_users WHERE token=?`（密文）取第一行；无记录 → `"chat_Id 未找到（用户未绑定或 token 无效）"`；chat_id=0 → `"chat_Id not found"`。
- 按 type 发送（ParseMode 均为 `Markdown`，均附带 InlineKeyboardMarkup）：
  - `text`：纯文本消息；
  - `img`：sendPhoto(photo_url)，caption=template；
  - `video`：sendVideo(video_url)，caption=template。
- 成功：`{code:200,"发送成功"}`。

---

## 9. 模块 D：WebSocket 房间通信（webSocket.go）

### 9.1 连接端点

- `GET /public/ws?room={roomId}&clientId={clientId}`（公开、HTTP 升级为 WS）。
- Origin 白名单：`http://localhost:3000`、`http://localhost:8081` + 环境变量 `ALLOWED_WS_ORIGIN`（惰性初始化一次）；无 Origin 头（非浏览器）直接放行。
- 缺 `clientId` → 关闭连接。
- 缓冲区读写各 1024 字节；单条消息上限 **512KB**。

### 9.2 会话保活

- 每 30s 发一次 Ping（写入需串行化，防止并发写崩溃）。
- 读超时 60s，收到 Pong 或任何消息都重置读超时；写超时 10s。

### 9.3 房间模型

- `rooms: Map<roomID, Room>`；`Room{id, clients: Map<clientID, Client>}`；并发安全。
- 连接建立流程：
  1. getOrCreate(room)；
  2. 加入房间；
  3. 向新客户端发送 `{"type":"existing-users","from":"server","payload":[已有其他clientId列表]}`；
  4. 向房内其他人广播 `{"type":"user-joined","from":新clientId,"payload":null}`（排除自己）。
- 断开清理：广播 `{"type":"user-left","from":该id,"payload":null}` → 从房间移除 → 关闭连接；若房间变空则删除房间。

### 9.4 消息协议

```json
{"type": "string", "from": "string", "to": "string(可选)", "payload": any}
```
- 收到消息：`to` 非空 → 房内**点对点**转发给目标 clientId（不存在则丢弃）；`to` 为空 → **房间广播**（排除发送者）。服务端不修改消息内容，透传。

### 9.5 Java 实现要点

- Spring WebSocket `TextWebSocketHandler` + `HandshakeInterceptor` 做 Origin 校验；
- 用 `ConcurrentHashMap` 复刻 rooms 结构；
- 每连接单线程发送（或发送队列 + 锁）避免并发写；
- 用 `ScheduledExecutorService` 实现 Ping 保活与空闲断开（60s 无读则关）；
- Jackson 序列化同一 Message DTO。

---


## 11. 模块 F：本地文件服务（file.go）

### 11.1 根目录约束

- 根目录 = `FILE_ROOT` 环境变量的绝对路径（默认 `./`），进程启动时确定。
- `safeFilePath(input)`：Clean 去前导 `/` → 与根拼接 → 结果必须等于根或位于根之下，否则拒绝（`"文件路径越界，禁止访问"`）。**所有文件接口共用**。

### 11.2 文本文件判定 `isTextFile(path)`（启发式）

- 只读前 4KB：
  1. 空文件 → 文本；
  2. UTF-8 BOM (`EF BB BF`) / UTF-16 LE (`FF FE`) / UTF-16 BE (`FE FF`) → 文本；
  3. 逐字节统计"不可打印字符"（非 32~126、非 `\n\r\t`、且 <128 视为不可打印；≥128 视为多字节文本字符）：
     - 连续不可打印 ≥ 10 → 立即判二进制；
     - 总占比 > 0.3 → 二进制；
  4. 其余为文本。

### 11.3 接口

#### GET `/api/file/view?filename=<相对路径>`

- filename 空 → 400 `"filename is required"`；越界 → 400；不存在 → 404 `"文件不存在"`；
- 是二进制 → 400 `"文件为二进制文件或不可读文本，无法查看"`；
- 成功：`{"code":200,"filename":<绝对路径>,"content":<全文文本>}`。

#### POST `/api/file/save`

- 请求体：`{"content":必填, "filename":必填}`
- 越界 → 400 `"文件路径越界..."`；文件名空 → 400 `"文件名不能为空"`；
- 已存在文件必须是文本才允许覆盖（二进制 → 400 `"文件为二进制文件，禁止覆盖保存"`）；
- 自动创建父目录（0755）→ 覆盖/创建写入（0644）；
- 成功：`{"code":200,"message":"文件更新保存成功"|"文件创建并保存成功","filename":<绝对路径>}`。

#### POST `/api/sendFile`（上传，位于系统模块但同属文件域）

- multipart/form-data：`file` + `targetDir`（相对 FILE_ROOT）。
- targetDir 空 → 400；越界 → 400；创建目录失败 → 500。
- 保存到 `targetDir/<basename(file.Filename)>`（basename 防上传文件名路径穿越）。
- 若扩展名为 `.zip`（忽略大小写）：调用系统命令 `unzip -o <dist> -d <dir>` 解压；解压失败 → `{code:400,"file unzip failed","cmd":<命令输出>}`。
- 成功：`{code:200,"File uploaded successfully"}`。
- Java 提示：可用 `ProcessBuilder("unzip","-o",...)` 保持行为一致，或改用 ZipInputStream 并注明差异。

#### GET `/api/system-walkdir?dir=<相对路径>`

- dir 默认 `.`；经 safeFilePath 校验（越界/不存在 → `{code:400,"message":...,"files":null}`）；
- 递归遍历，**只收集文件**（跳过目录），遇权限错误终止并报 `"遍历目录失败"`；
- 成功：`{"code":200,"message":"成功获取 N 个文件路径","files":[全路径...]}`。

---

## 12. 模块 G：系统信息与运维（systemInfo.go）

基于 gopsutil（Java 用 oshi 等价实现），均为 GET、需登录：

| 接口 | 返回 |
|---|---|
| `GET /admin/api/system-info` | `{"code":200,"cpus":[CPU信息列表]}` |
| `GET /admin/api/system-mem` | `{"code":200,"memInfo":{total,available,used,usedPercent,...}}` |
| `GET /admin/api/system-host` | `{"code":200,"hostInfo":{hostname,os,platform,kernelArch,...}}` |
| `GET /admin/api/system-process` | `{"code":200,"procInfo":[{"Pid","Name","Cmdline","Cwd","Exe","ProcHash"(恒空),"CpuPercent","MemPercent"}]}`（全量进程） |

#### POST `/api/admin/system-cmd`（admin 专属）

- 请求体：`{"cmd": "shell命令字符串"}`；缺 cmd / 非字符串 / 空 → 400。
- 执行逻辑：先 `bash -c <cmd>`，失败再降级 `sh -c <cmd>`；两者都失败 → `{code:400,"message":<sh的合并输出>}`；成功 → `{code:200,"message":"执行成功","output":<stdout+stderr 合并输出>}`。
- Java：`ProcessBuilder("/bin/bash","-c",cmd)` 重定向合并流读取。

#### GET `/api/httputils-stock`（股票行情代理）

- GET 上游 `STOCK_HTTP_URL`，解析为 JSON 后原样返回 `{"code":200,"data":<上游JSON对象>}`。
- 上游为东方财富行情接口（字段 f43 当前价、f51 最高、f52 最低、f58 名称等，服务端只做透传）。
- Java 建议：直接把上游 body 作为 JSON 树透传，无需建模上百个字段。

#### GET `/api/httputils-remoteExchange?url=<...>`（远端 Base64 解码）

- url 必填；仅允许 `http://` / `https://` 前缀（防 file:// SSRF）；
- GET 该 URL，**最多读 10MB**（防内存耗尽）；
- 将响应当作 Base64 文本解码，返回 `{"code":200,"data":<解码后文本>}`；解码失败 → 400 `"Base64 解码失败"`。

---


---

## 14. 完整路由总表

### 公开接口 `/public`（无鉴权）

| 方法 | 路径 | Handler | 说明 |
|---|---|---|---|
| POST | `/public/login` | Login | 登录签发 JWT |
| POST | `/public/register` | Register | 注册 |
| GET | `/public/health` | healthHandler | 健康检查 |
| GET | `/public/ws` | handleWebSocket | WebSocket 升级（query: room, clientId） |
| POST | `/public/hook/:token` | webhookHandler | Telegram 回调（token=明文） |

### 登录接口 `/api`（Bearer JWT）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `adminapi/sendFile` | 上传文件（targetDir 下，zip 自动解压） |
| GET | `admin/api/system-info` / `admin/api/system-mem` / `/admin/api/system-host` / `admin/api/system-process` | 系统信息四件套 |
| GET | `/api/system-walkdir?dir=` | 递归列文件 |
| GET | `/api/file/view?filename=` | 查看文本文件 |
| POST | `/api/file/save` | 保存文本文件 |
| GET | `/api/httputils-stock` | 行情代理 |
| GET | `/api/httputils-remoteExchange?url=` | 远端内容 Base64 解码 |
| POST | `/api/bot/add` · `/api/bot/toggle` · `/api/bot/delete` | Bot 增/启停/删 |
| GET | `/api/bot/bots` · `/api/bot/userId?token=` · `/api/bot/getAllMessage` | Bot/用户/消息查询 |
| POST | `/api/bot/upload` · `/api/bot/sendMessage` · `/api/bot/sendTemplate` · `/api/bot/sendMarkdown` | 发送文件/文本/模板公告/卡片 |
仓库保存推送 / 强制刷新 |

## 15. 迁移注意事项与已知问题清单

迁移时需要决策是否修复的原版行为/Bug：

1. **`/api/bot/sendMessage` 消息入库 SQL 参数个数不匹配**（6 占位符 5 参数），导致发送成功但记录必然失败。→ Java 版应修复（补 token）。
2. **`bots.token` 无唯一约束**，`ON CONFLICT(token)` 子句永不生效；现靠"先 DELETE 后 INSERT"保证不重复。Java 版建议给 token 加唯一索引并改为真正的 upsert。
3. **大量 Bot 接口 HTTP 状态码恒为 200**，错误靠 body.code 表达；前端已依赖此约定，迁移需保持或全局改造。
4. **`sendMarkdown` 的收件人只取该 token 下第一条 t_users 记录**（QueryRow 语义），并非群发——如需真群发要在需求层面确认。
5. **启动强依赖 GitHub 三项环境变量**（缺失直接 panic），即使不用仓库功能也无法启动；Java 版可选择延迟校验。
6. **Bot 初始化 JOIN t_users**：没有粉丝的活跃 Bot 不会被恢复 webhook，重启后会失联，属隐性坑。
7. `toggleBot` 停用时不删除 Telegram 侧 webhook；再次启用会新建 client 但不重设 webhook。
8. `uploadFile` 保存路径 `uploads/<filename>` 未做路径清洗（filename 来自 multipart），存在理论上的目录穿越风险；Java 版应做 basename 清洗。
9. `HelloWorldHandler` 为死代码，可不迁移。
10. `logs` 表只建未用，可保留占位。
11. AES 解密的"新/旧双格式回退"是为了兼容历史密文，**Java 必须实现同样的回退链**，否则存量 bot token 无法解密。
12. SQLite 单连接（MaxOpenConns=1）是为规避 SQLITE_BUSY；换 MySQL/PG 后可移除，但要注意原项目隐含的"写串行"假设（Git 操作另有显式互斥锁，需保留）。


