# llmai-bot 模块开发文档（v2 优化版）

> 本次优化五大项：① 热数据迁移 Redis；② 禁言与私聊；③ 内置游戏；
> ④ 接入 AI 管家；⑤ Bot 后台管理。全文含架构说明、Redis Key 设计、
> API 清单、日志埋点与测试指南。

---

## 1. 模块结构

```
llmai-bot/src/main/java/com/yangyun/llmai/bot/
├── BotService.java                 # 原有管理接口业务（列表增加 online/统计字段）
├── BotRegistry.java                # 内存 L1 + Redis L2 双写注册表（新增对账）
├── BotStartupInitializer.java      # 启动恢复 webhook + Redis 对账
├── SendMarkdownRequest.java        # 富媒体卡片请求体
├── ai/
│   └── AiButlerService.java        # AI 管家：桥接 llmai-agent，异步回复
├── admin/
│   └── BotAdminService.java        # 后台管理：状态/禁言/配置/排行/最近消息
├── chat/
│   └── PrivateChatService.java     # 私聊 AI 自动回复（开关存 Redis）
├── config/
│   └── BotModuleConfig.java        # 模块内部 Bean（Random 等）
├── game/
│   ├── GameSession.java            # 游戏会话 POJO（JSON 存 Redis）
│   └── GameService.java            # 猜数字 / 石头剪刀布 / 骰子 / 排行榜
├── mute/
│   └── MuteService.java            # 禁言：Redis TTL 自动解封
├── redis/
│   ├── RedisKeys.java              # 全部 key 设计与 TTL 常量
│   └── BotRedisRepository.java     # Redis 仓储（全操作降级保护）
├── support/
│   └── Tokens.java                 # sha256 脱敏哈希 / 尾号掩码 / 截断
├── telegram/
│   └── TelegramClient.java         # Telegram API 封装（新增 typing/dice/restrict）
└── update/
    ├── BotCommandRouter.java       # "/" 命令路由
    └── BotUpdateDispatcher.java    # Webhook 统一分发流水线
```

app 模块对应变化：
- `WebhookController` 瘦身为纯 HTTP 适配，逻辑下沉到 `BotUpdateDispatcher`；
- 新增 `BotAdminController`（`/api/bot/admin/**`）；
- `SecurityConfig`：`/api/bot/admin/**` 要求 ADMIN 角色；修复角色大小写归一化
  （`role=admin` → `ROLE_ADMIN`，此前 `/api/admin/**` 因 `ROLE_admin ≠ ROLE_ADMIN` 全部 403 的存量 Bug）。

---

## 2. Webhook 消息处理流水线

`BotUpdateDispatcher.handle(token, update)`：

```
收到 Update
 → ① 禁言检查（Redis TTL；命中即拦截，60s 限频提示一次，计入 muted_blocked 统计）
 → ② 每分钟限流（Redis INCR，30 条/分钟，超出静默丢弃 + WARN 日志）
 → ③ 命令路由（/help /status /guess /rps /dice /rank /stop /ai …）
 → ④ 游戏拦截（猜数字会话进行中时，数字消息视为作答）
 → ⑤ 私聊 AI 管家（chat.type=private 且 aiReplyEnabled 开启时异步回复）
 → ⑥ 落库 user_message + Redis 最近消息环形队列 + 当日统计
```

要点：
- **禁言/限流的消息不落库**（防止灌库），其余消息无论是否被命令/游戏/AI 消费都照常落库留痕；
- 固定返回 `{"code":200,"status":"ok"}`，内部异常仅记 ERROR 日志（Telegram 重试语义友好）；
- 所有 Redis 操作经降级包装：**Redis 故障只影响附加功能，不影响收发主流程**。

### 用户命令一览（Telegram 侧）

| 命令 | 说明 |
|---|---|
| `/start` `/help` | 欢迎 + 全部指令 |
| `/status` | 查询自己的禁言状态与剩余时长 |
| `/guess [n]` | 猜数字（1~100）；不带参数开局，带参数直接作答 |
| （直接回复数字） | 有进行中会话时等价于作答 |
| `/rps 石头\|剪刀\|布` | 石头剪刀布，赢了上榜 |
| `/dice` | Telegram 原生骰子动画 |
| `/rank` | 胜场排行榜 Top10 |
| `/stop` | 放弃当前游戏 |
| `/ai 问题` | AI 管家问答（先回"正在思考"再异步回复） |
| 私聊直接发文本 | 触发 AI 管家（可后台关闭） |

---

## 3. 迁移点 1：数据迁移到 Redis

### 3.1 Key 设计（`{h}` = SHA-256(明文 token)，明文 token 不落 Redis）

| Key | 类型 | 用途 | TTL |
|---|---|---|---|
| `bot:active` | SET | 活跃 Bot 集合（重启恢复/多实例对账） | 无 |
| `bot:user:{h}:{userId}` | HASH | 用户热缓存 username/chatId | 7d |
| `bot:mute:{h}:{userId}` | STRING | 禁言原因 | = 禁言时长 |
| `bot:mutes:{h}` | SET | 禁言名单索引 | 无 |
| `bot:mutegate:{h}:{userId}` | STRING | 禁言提示限频闸门 | 60s |
| `bot:rl:{h}:{userId}:{bucket}` | STRING | 每分钟限流计数 | 120s |
| `bot:game:{h}:{userId}` | JSON | 猜数字会话 | 15min |
| `bot:rank:{h}` | ZSET | 胜场排行 member=userId | 无 |
| `bot:rankname:{h}` | HASH | userId→最新用户名 | 无 |
| `bot:cfg:{h}` | HASH | 运行配置 aiReplyEnabled/welcomeMessage | 无 |
| `bot:recent:{h}` | LIST | 最近消息环形队列（LTRIM 上限 200） | 24h |
| `bot:stat:{h}:{yyyyMMdd}` | HASH | 当日消息/拦截计数 | 7d |

### 3.2 双写与对账

- `BotRegistry.put/remove` 同步双写内存 Map 与 `bot:active`；
- `BotStartupInitializer` 启动恢复后调用 `reconcileWithRedis()`，
  以内存为准清理 Redis 陈旧条目；
- MySQL 仍是权威存储（bots/t_users/user_message 表不变），
  Redis 承载的是**热数据与会话态**。

### 3.3 降级策略

`BotRedisRepository` 所有方法 try/catch 包裹，失败记 WARN 并返回默认值
（空集合/0/false）。Redis 宕机时：命令、AI、落库全部正常，仅禁言/限流/排行暂时失效。

---

## 4. 迁移点 2：禁言与私聊

### 4.1 禁言（双层实现）

1. **业务级禁言**（默认）：`MuteService.mute(h, userId, minutes, reason)` 写入
   Redis 带 TTL 的 key，到期自动解封。Webhook 流水线第①步拦截被禁用户。
2. **Telegram 原生群禁言**（可选叠加）：后台接口传 `nativeRestrict=true` 时调用
   `restrictChatMember` 关闭发言权限（需 Bot 是群管理员；私聊场景 Telegram 不支持，
   失败仅告警不影响业务级禁言）。解禁用 `unrestrictChatMember`。

单次禁言上限 7 天（`MuteService.MAX_MINUTES`）。

### 4.2 私聊

- `chat.type == "private"` 的非命令文本 → `PrivateChatService.handle()`：
  - 开关 `aiReplyEnabled` 默认开启（存 `bot:cfg:{h}`）；
  - 开启则触发 AI 管家异步回复并返回 true（消息仍落库）；
  - 关闭则走默认落库流程，不回复。
- **群聊非命令消息不会触发 AI**（防刷屏）。

---

## 5. 迁移点 3：游戏功能

| 游戏 | 会话 | 计分 |
|---|---|---|
| 猜数字 | `GameSession`(type=guess) 存 Redis，TTL 15min | 猜中 +1 胜场 |
| 石头剪刀布 | 无会话，即问即答 | 赢 +1 胜场 |
| 骰子 | 无，调 Telegram sendDice | 不计分 |

排行榜 ZSET member=userId score=胜场，`/rank` 取 Top10；
用户名映射存 `bot:rankname:{h}`（展示最新昵称）。

> 可测试性：`GameService` 注入 `java.util.Random` Bean，测试可用固定序列随机源。

---

## 6. 迁移点 4：AI 管家

`AiButlerService` 通过 `ObjectProvider<AiConversationService>` **弱依赖**
llmai-agent 模块：

```
用户提问 → AiButlerService.askAsync()
          ├─ sendChatAction(typing)           # "输入中"提示
          ├─ AiConversationService.ask(q)      # 意图路由 + Agent + 工具调用
          └─ sendMessage(answer)               # 异步推送最终回答
```

- 独立线程池 `bot-ai-butler-*`（核心 2 / 最大 4 / 队列 200 / CallerRuns），
  保证 Webhook 快速返回 200；
- agent 缺席时优雅降级："🤖 AI 管家尚未接入…"；
- Agent 抛异常返回兜底文案，不外抛；
- 会话 key：`bot:{h}:{userId}`（预留 per-user 记忆隔离的挂载点）。

---

## 7. 迁移点 5：Bot 后台管理

### 7.1 HTTP API（均需 Bearer JWT；`/api/bot/admin/**` 需 ADMIN 角色）

token 入参与旧接口一致，为 AES 密文 hex。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/bot/admin/status` | 运行总览：内存/Redis 注册数、JVM 时长 |
| GET | `/api/bot/admin/online` | 在线 Bot 列表（尾号脱敏 + 当日统计） |
| POST | `/api/bot/admin/mute` | `{token,userId,minutes,reason,nativeRestrict}` 禁言 |
| POST | `/api/bot/admin/unmute` | `{token,userId,nativeUnrestrict}` 解禁 |
| GET | `/api/bot/admin/mutes?token=` | 当前禁言名单（自动过滤过期） |
| GET | `/api/bot/admin/config?token=` | 读运行配置 |
| POST | `/api/bot/admin/config` | `{token,config:{aiReplyEnabled,welcomeMessage}}` 白名单键 |
| GET | `/api/bot/admin/rank?token=&topN=` | 游戏胜场排行 |
| GET | `/api/bot/admin/messages/recent?token=&limit=` | 最近消息流水（≤200） |
| GET | `/api/bot/admin/user?token=&userId=` | 用户档案（DB+缓存合并） |
| DELETE | `/api/bot/admin/user/cache?token=&userId=` | 清除用户缓存 |

### 7.2 既有接口增强

- `GET /api/bot/bots`：每行新增 `online`（运行时是否注册）与 `todayStat`
  （当日消息统计，来自 Redis）；
- 其余接口行为不变。

---

## 8. 日志埋点约定

关键路径均有结构化中文日志（`[前缀] 动要事实`）：

| 前缀 | 位置 | 内容 |
|---|---|---|
| `[Webhook]` | Dispatcher | 收到消息 type/user/chat/textLen；异常堆栈 |
| `[禁言]` | MuteService/Dispatcher | 生效/拦截/解封 + 剩余秒数 |
| `[限流]` | Dispatcher | 丢弃原因与本分钟计数 |
| `[Bot命令]` | Router | cmd/user/chat |
| `[游戏-*]` | GameService | 开局目标值/猜测方向/胜负/骰子点数 |
| `[私聊]` | PrivateChatService | 触发对象 + 问题截断(120字) |
| `[AI管家]` | AiButlerService | 提问截断、耗时 ms、回复长度、失败堆栈 |
| `[Registry]` | BotRegistry | 注册/移除（尾号脱敏）、对账结果 |
| `[Bot初始化]` | StartupInitializer | 待初始化数、成功/失败数、对账 |
| `[Redis]` | Repository | 降级 WARN（操作名 + 异常消息） |
| `[Telegram]` | TelegramClient | API 失败、原生禁言动作 |
| `[后台]` | BotAdminService | 管理动作审计 |

安全约定：日志与 Redis 一律不出现明文 botToken——只用 `Tokens.mask()`
（尾号 6 位）或 `Tokens.sha256()`。

---

## 9. 配置依赖

无新增必配环境变量。复用现有：

- `spring.data.redis.*`（dev 默认 localhost:6387）
- `hub.key` / `hub.webhook-url`（Bot 功能原有依赖）
- LLM 配置沿用 `llm.*` / `llm.agents.*`（llmai-agent 模块）

内置常量（代码内定义，如需调整改 `BotUpdateDispatcher`/`GameService`）：
限流 30 条/分钟、游戏 TTL 15 分钟、最近消息 200 条、禁言上限 7 天。

---

## 10. 测试指南

### 10.1 单元测试（55 个，无需外部环境）

```bash
mvn -pl llmai-bot test
```

| 测试类 | 覆盖 |
|---|---|
| `TokensTest` (6) | sha256 标准向量、确定性、mask 尾号、tail 截断 |
| `MuteServiceTest` (8) | TTL 写入、参数校验、上限收敛、名单过滤过期 |
| `GameServiceTest` (12) | 猜数字开局/高低提示/命中记分、RPS 胜负平、骰子解析、stop |
| `BotCommandRouterTest` (9) | help 内容、命令转发、/ai 降级、未知命令兜底 |
| `BotUpdateDispatcherTest` (10) | 五步流水线：禁言拦截/限流丢弃/命令消费/游戏消费/私聊 AI + 回调 |
| `AiButlerServiceTest` (6) | 弱依赖降级、同步问答、异步链路（typing→回答） |
| `BotRegistryTest` (4) | 双写一致性、null 安全、对账清理陈旧 |

技巧：`GameServiceTest` 用匿名 `Random` 子类固定随机序列；
`BotUpdateDispatcherTest` 用真实 Jackson 构造 Telegram Update 报文。

### 10.2 集成冒烟（需本地 docker-compose：MySQL@3307 / Redis@6387）

```bash
# 全量测试（含 app 上下文启动）
mvn test

# 手动验证后台接口
PORT=8091 mvn -pl app spring-boot:run -DskipTests
TOKEN=$(curl -s -X POST :8091/auth/login -H 'Content-Type: application/json' \
        -d '{"username":"xiaoyang","password":"admin"}' | jq -r .token)
curl -s :8091/api/bot/admin/status -H "Authorization: Bearer $TOKEN"
```

已验证场景：
1. 管理员访问 status/online/bots → 200；
2. 普通用户访问 `/api/bot/admin/**` → 403；
3. 未带 token → 401；
4. Redis 断连时 Bot 收发主流程不受影响（仓储层降级）。

### 10.3 真机联调（需真实 Bot Token）

```bash
# 1. 后台添加 Bot（token 先 AES 加密或走前端）
curl -X POST :8091/api/bot/add -H "Authorization: Bearer $TOKEN" \
     -H 'Content-Type: application/json' -d '{"token":"<密文>"}'
# 2. Telegram 里给 Bot 发送：/help → /guess → 50 → /rps 石头 → /dice → /rank
# 3. 私聊发一句"帮我写首诗"观察 AI 异步回复
# 4. 后台禁言自己后再发消息，应收到限频提示且不落库
redis-cli -p 6387 keys 'bot:*'   # 观察 Redis 键
```

---

## 11. 已知边界与后续建议

- `welcomeMessage` 配置项已入库但 /start 暂未渲染（预留）；
- AI 会话记忆目前由 llmai-agent 全局 memory 承载，`sessionKey` 已预留隔离挂载点；
- 多实例部署时 webhook 由启动器幂等设置，游戏/禁言/限流天然共享 Redis，可直接水平扩展；
- `user_message.message_id` 为 NOT NULL，callback/announcement 插入 null 属存量问题，
  建议后续改为允许 NULL 或默认 0。
