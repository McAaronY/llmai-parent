# Redis 使用说明

> 更新日期：2026-08-26
> 连接配置：`spring.data.redis.*` ← `.env` 的 `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD`
> 用途定位：**并发协调与会话缓存**，非持久化数据库

---

## 一、Redis 在系统中的 4 个职责

| 职责 | 实现类 | 是否必需 | 数据丢失影响 |
|---|---|---|---|
| 工具循环会话暂存 | `RedisConversationSessionStore` | ⚠️ **必需**（多实例） | 用户需重新提问 |
| 语义记忆存储 | `RedisMemoryStore` | 可选（`memory-store=redis` 时） | 记忆丢失，DB 有兜底 |
| Telegram Bot 热数据 | `BotRedisRepository` | ⚠️ **必需**（bot 功能） | 缓存穿透/限流失效 |
| 管理后台操作面 | `RedisAdminService` | 可选（纯运维） | 无 |

---

## 二、Key 设计（按前缀分域，全库唯一约束在实例维度）

### 2.1 `llmai:conv:` —— 工具循环会话暂存

来源：`llmai-agent/.../session/RedisConversationSessionStore.java`

| Key | 类型 | TTL | 说明 |
|---|---|---|---|
| `llmai:conv:session:<sessionId>` | STRING (JSON) | **默认 5 分钟**，命中即续命 | LLM 工具循环的中间态 |

**存什么**：一次 `ask` 请求进行到一半、需要前端执行工具后回喂时的完整现场
（messages 历史、解析后的模型配置、本轮可用工具 schema、已用工具名、累计 usage、轮次号）。

**为什么用 Redis**：工具循环暂停后应用**不能持有内存态**——用户可能十分钟后才回喂，
期间实例可能重启，多实例部署下下次请求也大概率落到另一台。
存 Redis 是唯一能让"回喂"跨实例、跨重启成立的做法。

**TTL 续命语义**：`loadAndTouch()` 读一次就把 TTL 重置回 5 分钟。
即"只要用户还在交互就不会过期"，5 分钟是**两次操作的间隔上限**，不是总时长上限。

> 默认值常量：`ConversationSessionStore.DEFAULT_TTL_SECONDS = 5 * 60`。
> 调用方传 `ttlSeconds <= 0` 时回落到该默认值，**不会设为永久**。

### 2.2 `llmai:memory:` —— 语义记忆

来源：`llmai-agent/.../memory/RedisMemoryStore.java`
启用条件：`llm.memory-store=redis`（见 §4 的重要提醒）

| Key | 类型 | TTL | 说明 |
|---|---|---|---|
| `llmai:memory:record:<sessionId>\|<agentName>` | STRING (JSON) | `llm.memory-ttl-seconds`，默认 604800（7 天） | 某个会话中某 Agent 的记忆实体 |
| `llmai:memory:index:session:<sessionId>` | SET | 同上，每次写记录时刷新 | 该会话下出现过的 agentName 集合 |
| `llmai:memory:index:all` | SET | **无 TTL** | 全部 `sessionId\|agentName` 成员，**运维用** |

**key 设计**：`sessionId` 与 `agentName` 用竖线 `|` 拼接。sessionId 由调用方传入，
若其自身含 `|`，`index:all` 里反解会错位（`split("\\|")` 取前两段）。
当前 sessionId 由后端生成（UUID/`memorySessionId`），不含 `|`，**约束成立但无代码强制**。

**`index:all` 无 TTL 是一个累积风险**：它随会话数单调增长，永不回收。
清理入口是 `RedisAdminService`（运维手工）。若长期不清理，该 SET 会占满内存
导致 Redis `maxmemory` 淘汰策略生效——而打开淘汰策略后，被淘汰的可能是
`llmai:memory:record:*`，表现为"记忆随机丢失"。**上生产需配置清理巡检或定时任务。**

**熔断与降级**（`resilience4j`）：

| 场景 | 行为 |
|---|---|
| Redis 连续 5 次失败 | 熔断器打开，持续 30 秒，期间直接跳过 Redis 操作 |
| 熔断期间 | 不抛异常、不阻塞主线程，只记 WARN；读取返回 `null` 交上层兜底 |
| 半开 | 允许 1 次探测，成功即关闭熔断 |
| 写入失败 | 只记 warn，**不抛异常**（记忆不是强一致数据） |
| 读取失败 | 返回 `null`（上层回落内存/DB） |

> 设计意图：记忆是"锦上添花"，Redis 挂掉时应**降级成无记忆对话**，
> 而不是让整个聊天接口 500爱岗。这一点与 `BotRedisRepository` 同一原则。

### 2.3 `bot:` —— Telegram Bot 热数据

来源：`llmai-bot/.../redis/RedisKeys.java`（key 集中定义，勿在业务代码里拼字符串）
`{h}` = `sha256(明文 botToken)` 的十六进制，**避免明文 token 落到 Redis key 里**
（Redis key 会被 `KEYS`/监控/日志/管理后台高亮展示，是我们能看到的）。

| Key 格式 | 类型 | TTL | 说明 |
|---|---|---|---|
| `bot:active` | SET | 无 | 活跃 Bot 集合（重启恢复、多实例对账） |
| `bot:user:{h}:{userId}` | HASH | 7 天 | 用户热字段缓存：`username` / `chatId` |
| `bot:mute:{h}:{userId}` | STRING | **= 禁言时长** | 禁言原因；到期自动解封（靠 TTL，无解封定时任务） |
| `bot:mutes:{h}` | SET | 无 | 该 Bot 下被禁言用户索引 |
| `bot:mutegate:{h}:{userId}` | STRING | 60 秒 | 禁言提示的限频闸门，防刷屏 |
| `bot:rl:{h}:{userId}:{bucket}` | STRING | 120 秒 | 每分钟消息限流计数（`bucket` = 分钟桶） |
| `bot:game:{h}:{userId}` | STRING (JSON) | 15 分钟 | 游戏会话（猜数字） |
| `bot:rank:{h}` | ZSET | 无 | 游戏胜场排行，member=userId，score=胜场 |
| `bot:rankname:{h}` | HASH | 无 | 排行榜 userId → 最新用户名 |
| `bot:cfg:{h}` | HASH | 无 | Bot 运行配置：`aiReplyEnabled` / `welcomeMessage` |
| `bot:recent:{h}` | LIST | 24 小时 | 最近消息环形队列(JSON)，**上限 200 条**（LPUSH + LTRIM） |
| `bot:stat:{h}:{yyyyMMdd}` | HASH | 7 天 | 当日消息数/禁言拦截数等计数 |

**`{h}` 为什么必须哈希**：`bots.token` 在 DB 里是明文，若 Redis key 也用明文，
则任何能看到 Redis key 的人（`RedisAdminService` 后台、监控、`MONITOR` 命令输出）
都直接拿到了 Bot Token，等同于拿到这个 Bot 的完全控制权。
`sha256` 让 key 只能用于定位、不能反推出凭据。

**限流 key 的 `{bucket}` 取值**：`rateLimitKey(h, userId, minuteBucket)` 的第三参是
"分钟桶"（`epoch 分钟数`），因此每分钟一个 key、TTL 120 秒。让 key 自然过期，
而不是"先 INCR 再判断是否超限后 EXPIRE"——后者在进程崩溃时会留下永不过期的计数器，
把用户永久锁死（经典限流实现错误）。

> `bot:rl` 的 TTL（120s）刻意大于桶宽（60s）：60s 到期瞬间可能有请求还在
> 读旧桶（同分钟末毫秒差），给 60s 余量避免"读到已过期 key 得到 0 计数"导致限流失效。

**`bot:recent` 的 200 上限**：`LPUSH` + `LTRIM 0 199`。不用 `LLEN` 判断再删——
`LPUSH`/`LTRIM`/`LLEN` 三段在并发下会产生窗口期超长。`LTRIM` 是原子的截断，天然无竞态。

### 2.4 管理后台

`RedisAdminController` + `RedisAdminService` 提供 `/api/admin/redis/**`：
实例信息、SCAN 遍历（**不用 KEYS**）、key 类型/TTL/内容查看、删除。

> 安全约束：`SCAN` 必须带 `COUNT` 且循环上限封顶，否则百万 key 的实例上一次
> 后台浏览就能打满单线程 Redis。该约束需在 `RedisAdminService` 内实现，
> **不是靠前端分页保证**。

---

## 三、序列化

### 3.1 `RedisTemplate<String, Object>`（`llmai-agent` / 业务对象）

配置在 `app/.../config/RedisConfig.java`，要点：

| 项 | 值 | 原因 |
|---|---|---|
| key 序列化 | `StringRedisSerializer` | key 在 `redis-cli` 里可读 |
| value 序列化 | `GenericJacksonJsonRedisSerializer` | JSON，跨语言可读、可人工排障 |
| 类型标记 | `@class` 字段（`enableDefaultTyping`） | 反序列化需还原多态类型（`MemoryRecord` 等接口/抽象类实例） |
| 时间格式 | ISO 字符串（`disable(WRITE_DATES_AS_TIMESTAMPS)`） | `redis-cli GET` 能直接看懂时间 |
| `java.util.Date` | `yyyy-MM-dd HH:mm:ss` | 统一可读格式 |
| 私有字段 | 参与序列化（`Visibility.ANY`） | lombok `@Data` / record 组件正常读写 |
| 多态白名单 | `com.yangyun.` / `java.util.` / `java.lang.` / `java.time.` | **防反序列化 RCE**，不能放开成 `Object.class` 无限制 |

> **升级注意**：Spring Data Redis 4 起 `GenericJackson2JsonRedisSerializer` 废弃，
> 已切到 `GenericJacksonJsonRedisSerializer`（Jackson 3）。两者写出的 JSON 结构一致
> （都是 `@class` + 字段），**Redis 里的历史数据无需迁移**。但若将来回退到 Spring Data Redis 3，
> 旧数据可读、新数据不可读。升级时不可随意回滚。
>
> 白名单一旦收窄（如移除 `java.util.`），历史数据反序列化会立刻 `InvalidTypeIdException`。
> **改白名单前必须确认线上存量 key 的类型**，或先做数据清理。

### 3.2 `StringRedisTemplate`（`llmai-bot`）

`BotRedisRepository` 用 `StringRedisTemplate` + 手工 `ObjectMapper`，
**不经过上面的 `RedisTemplate` bean** World。原因是 `@class` 类型标记会让
`redis-cli` 里看到脏数据、也让 `INCR` / `EXPIRE` / `ZADD` 等原生操作与 JSON 包装打架。

> 两套并存是刻意的：业务对象走 JSON 带类型；纯计数/集合/字符串走原生。
> **新增 bot 侧代码请沿 `StringRedisTemplate`**，不要为了"统一"去改 `RedisConfig`，
> 否则 `llmai:memory:*` 的历史数据会读不出来。

---

## 四、配置项与"注释与默认值不一致"的两个坑

### 4.1 `llm.memory-store`：注释说 redis，默认值是 memory

```yaml
# application-prod.yml
# 记忆存储：生产用 redis，保证多实例共享同一份语义记忆
memory-store: ${LLM_MEMORY_STORE:memory}
#                                             ↑ 默认 memory，不是 redis
```

**后果**：生产环境若忘记在 `.env` 里设 `LLM_MEMORY_STORE=redis`，
应用会静默使用**进程内内存记忆**。单实例看不出问题，
一旦扩到多实例，用户在 A 实例建立的会话上下文在 B 实例完全不存在，
表现为"聊两句就失忆"、"换个节点就重复问同样的问题"。

这不会报错、不会告警、日志也不会提示，**是最难查的一类线上问题**。

**处置**：上线检查表里必须显式包含这条。部署脚本 `deploy/deploy.sh` 会对
`SPRING_PROFILES_ACTIVE=prod` 且 `LLM_MEMORY_STORE != redis` 的情况发出**显式警告**。
（为什么是警告而非启动失败：`memory` 在单实例生产下是合法的，不能一刀切拦住。）

### 4.2 `LLM_MEMORY_TTL_SECONDS` 在 prod 无默认值

```yaml
memory-ttl-seconds: ${LLM_MEMORY_TTL_SECONDS}   # 无 :默认值
```

`${...}` 不带默认值时，若环境变量缺失，占位符会被解析成字面量字符串 `"${LLM_MEMORY_TTL_SECONDS}"`，
绑定到 `long` 字段上**启动即报转换异常**（`IllegalArgumentException` / `TypeMismatchException`）。

> 这实际上起到了 fail-fast 作用（宁可启动失败也不带错误配置运行），
> 属于**可以接受的设计**239，但必须写进 `.env` 模板，否则新环境部署必踩。
>
> 对比同文件的 `LLM_MEMORY_STORE:memory` 是有默认值的——**同一份配置里两种风格并存**，
> 会让部署者误以为"都有默认值"。这是本文档存在的直接原因。

---

## 五、部署清单（Redis 侧）

```properties
# .env 必填
REDIS_HOST=           # 如 127.0.0.1 / 云实例域名
REDIS_PORT=6379
REDIS_PASSWORD=       # 云 Redis 通常必填；本地无密码留空

# 生产必显式设置，否则静默退化为进程内记忆（见 §4.1）
LLM_MEMORY_STORE=redis
LLM_MEMORY_TTL_SECONDS=604800
```

**连通性自检**（部署后、启动前）：

```bash
redis-cli -h "$REDIS_HOST" -p "$REDIS_PORT" -a "$REDIS_PASSWORD" --no-auth-warning PING
# 期望 PONG

# 确认不是只读副本（云 Redis 常见坑）
redis-cli -h "$REDIS_HOST" -p "$REDIS_PORT" -a "$REDIS_PASSWORD" --no-auth-warning SET llmai:probe ok
redis-cli -h "$REDIS_HOST" -p "$REDIS_PORT" -a "$REDIS_PASSWORD" --no-auth-warning DEL llmai:probe
```

**TLS 提醒**：`application.yml` 中 MySQL 连接串带 `sslMode=VERIFY_IDENTITY`，
Redis 侧则**未配置 TLS**。若用云 Redis（如 RedisLabs）且其强制 `rediss://`，
`spring.data.redis` 默认的明文连接会被拒。此时需加
`spring.data.redis.ssl.enabled=true`。**当前配置未包含此项，属于已知待确认点**，
首次接入云 Redis 时以实际连通结果为准。

---

## 六、容量与淘汰策略

Redis 侧无 TTL 的 key（`bot:active`、`bot:mutes:*`、`bot:rank:*`、`bot:rankname:*`、
`bot:cfg:*`、`llmai:memory:index:all`）会持续增长，其中 `llmai:memory:index:all`
和 `bot:rank*` 是主要的长期增长项。

**建议**：
- 不将 Redis 用作强烈持久化存储（`bot:cfg` 是真配置，应在 MySQL 侧也有源头，若目前只有 Redis 一份，则是单点故障风险，需单独评估）
- 配置 `maxmemory-policy` 时**不要**用 `allkeys-lru`：它会无差别淘汰，可能把 `bot:cfg`（配置）
  和 `llmai:conv:session:*`（进行中的会话）一起淘汰掉，表现为"配置莫名丢失"、"回喂时
  session 不存在"。
  更稳的取值是 `noeviction` + 靠业务 TTL 和巡检清理，或 `volatile-lru`
  （只淘汰**设置了 TTL 的** key）——后者需确保无 TTL 的 key 不会无限增长，即上面 §2.2 的巡检。

**运维巡检项**（未自动化，当前为手工）：

```bash
# 无 TTL 的 key 有多少（数量应稳定，不应单调增长）
redis-cli -h "$REDIS_HOST" -p "$REDIS_PORT" -a "$REDIS_PASSWORD" --no-auth-warning \
  --scan --pattern '*' | while read k; do
    t=$(redis-cli -h "$REDIS_HOST" -p "$REDIS_PORT" -a "$REDIS_PASSWORD" --no-auth-warning TTL "$k")
    [ "$t" = "-1" ] && echo "$k"
  done | wc -l

# 内存占用
redis-cli -h "$REDIS_HOST" -p "$REDIS_PORT" -a "$REDIS_PASSWORD" --no-auth-warning INFO memory
```

> 巡检基线：无 TTL key 数应保持在**几十**量级。破百说明 `llmai:memory:index:all` 或 `bot:rank*`
> 在无界增长，需先清理、再补 TTL/巡检机制，**不要直接加 `volatile-lru` 掩盖**。
