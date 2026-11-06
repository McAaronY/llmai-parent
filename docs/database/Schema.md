# 数据库 Schema 说明（MySQL）

> 更新日期：2026-08-26
> 数据库：MySQL 8.x（兼容 TiDB Cloud，当前 `.env` 指向 TiDB）
> 库名：`llmai_serverhub`

---

## 一、表结构的唯一真源

**当前事实：表结构的真源是 Java 代码，不是 SQL 文件。**

```
llmai-common/src/main/java/com/yangyun/llmai/common/db/SchemaInitializer.java
  ├─ createTables()                  → 15 条 CREATE TABLE IF NOT EXISTS，应用启动时执行
  ├─ ensureRoleColumn()             → users.role 补列（旧库兼容）
  ├─ ensurePasswordVersionColumn()  → users.password_version 补列（旧库兼容）
  ├─ ensureBotsTokenUniqueIndex()   → bots.token 唯一索引（旧库兼容）
  └─ seedAdmin()                    → users 表为空时插入默认管理员
```

执行时机：`@PostConstruct`，在 Web 容器接受请求**之前**完成，消除并发建表竞态。
失败即 `throw IllegalStateException`，应用**启动失败**（不带着残缺 schema 对外服务）。

### 1.1 为什么不用 Flyway / Liquibase（已知缺陷，务必知情）

`app/pom.xml` **没有**任何数据库迁移依赖。选择 `CREATE TABLE IF NOT EXISTS` 的代价是：

| 变更类型 | 新库 | 老库 | 结论 |
|---|---|---|---|
| 加表 | ✅ 自动建 | ✅ 自动建 | 可用 |
| 加列 | ✅ | ❌ **静默不加** | 需手工写 `ensureXxxColumn()` |
| 改列类型/长度 | ✅ | ❌ **静默不改** | 需手工写 ALTER |
| 加索引 | ✅ | ❌ **静默不加** | 需手工写 `ensureXxxIndex()` |
| 删列/删表 | ✅ | ❌ **永不删除** | 需人工操作 |

**`SchemaInitializer` 里那三个 `ensureXxx()` 方法就是这个缺陷的补丁。**
每次改表结构，必须**同时**做两件事：改 `createTables()` 里的建表语句（新库用）+
新增一个 `ensureXxx()` 幂等补丁（老库用）。只改前者 = 线上报 `Unknown column`。

### 1.2 已知的脆弱点

`ensureBotsTokenUniqueIndex()` 用 `token(255)` 做前缀索引。`bots.token` 列类型是 `TEXT`，
若某天出现两条 token 前 255 字符相同，唯一索引会直接拒绝写入。当前 token 实际长度
（`<botId>:<secret>`）远小于 255，风险可接受，但**换库/换字符集时需复测索引长度上限**
（MySQL 8 单列索引上限 3072 字节，utf8mb4 下 255 字符 × 4 = 1020 字节，安全）。

---

## 二、表清单（15 张）

按业务域归类。`实体类` 指 `com.yangyun.llmai.common.db.entity` 下的 MyBatis-Plus Entity，
`Mapper` 指 `com.yangyun.llmai.common.db.mapper` 下的接口。

### 2.1 用户与认证域（3 张）

| 表名 | 用途 | 实体类 | Mapper | 状态 |
|---|---|---|---|---|
| `users` | 登录用户，密码 BCrypt 加密 | `UserEntity` | `UserMapper` | 活跃 |
| `t_users` | **旧版**用户表（Telegram 时代遗留） | `TUserEntity` | `TUserMapper` | ⚠️ 遗留，见 §4 |
| `user_message` | 用户消息记录（Telegram 时代遗留） | `UserMessageEntity` | `UserMessageMapper` | ⚠️ 遗留，见 §4 |

**`users` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `username` | VARCHAR(100) | 登录名，**无唯一索引**（依赖业务层校验） |
| `password` | VARCHAR(100) | BCrypt 哈希 |
| `role` | VARCHAR(20) NOT NULL DEFAULT 'user' | 角色：`user` / `admin` |
| `password_version` | INT NOT NULL DEFAULT 0 | 改密码时自增，用于让旧 JWT 失效（JWT 里带此 claim） |

> `password_version` 列由 `ensurePasswordVersionColumn()` 补，老库加列时同时把
> 历史 `NULL` 显式置 0，与新签发的 token claim 对齐。

---

### 2.2 Bot 域（2 张）

| 表名 | 用途 | 实体类 | Mapper | 状态 |
|---|---|---|---|---|
| `bots` | Telegram Bot Token 与启停 | `BotEntity` | `BotMapper` | 活跃 |
| `logs` | 系统日志 | **无** | **无** | 🔴 **纯占位，见 §4.2** |

**`bots` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `token` | TEXT | Telegram Bot API Token。⚠️ **明文存储** |
| `active` | INT NOT NULL DEFAULT 1 | 启停：`1` 启用 / `0` 禁用 |

**索引**：`uk_bots_token (token(255))` 唯一索引，由 `ensureBotsTokenUniqueIndex()` 补建，
保证 upsert（`ON DUPLICATE` 语义）幂等。

> ⚠️ 明文 token 是当前设计。若后续要脱敏，需改 `BotEntity` + `BotMapper` + 补一个
> `ensureBotsTokenEncrypted()`。注意唯一索引会因加密随机化失效（同 token 密文不同），
> 届时得换成单向哈希列做索引。**这是设计债，不建议临时改。**

---

### 2.3 博客域（2 张）

| 表名 | 用途 | 实体类 | Mapper | 状态 |
|---|---|---|---|---|
| `blogs` | 博客文章（Markdown） | `BlogEntity` | `BlogMapper` | 活跃 |
| `blog_comments` | 博客评论 | `BlogCommentEntity` | `BlogCommentMapper` | 活跃 |

**`blogs` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `author_id` | BIGINT NOT NULL | 作者用户 ID（逻辑外键 → `users.id`） |
| `title` | VARCHAR(255) NOT NULL | 文章标题 |
| `summary` | TEXT | 文章摘要（列表页展示） |
| `content_md` | MEDIUMTEXT NOT NULL | 正文，**Markdown 原文**（非 HTML） |
| `status` | VARCHAR(20) NOT NULL DEFAULT 'draft' | `draft` 草稿 / `published` 已发布 |
| `view_count` | INT NOT NULL DEFAULT 0 | 阅读量（读时自增） |
| `tags` | VARCHAR(500) | 标签，**逗号分隔字符串**（非关联表） |
| `created_at` | DATETIME DEFAULT CURRENT_TIMESTAMP | 创建时间 |
| `updated_at` | DATETIME ... ON UPDATE CURRENT_TIMESTAMP | 最后更新时间 |
| `published_at` | DATETIME NULL | 发布时间；未发布为 NULL |

**索引**：`idx_blogs_author (author_id)`、`idx_blogs_status_published (status, published_at)`
（后者服务于「已发布列表按时间倒序」这个唯一高频查询）。

**`blog_comments` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `blog_id` | BIGINT NOT NULL | 关联文章 ID（逻辑外键 → `blogs.id`） |
| `author_id` | BIGINT NOT NULL | 评论者用户 ID（逻辑外键 → `users.id`） |
| `content` | TEXT NOT NULL | 评论内容，**纯文本**（不支持 Markdown） |
| `created_at` | DATETIME DEFAULT CURRENT_TIMESTAMP | 创建时间 |

**索引**：`idx_blog_comments_blog (blog_id)`、`idx_blog_comments_author (author_id)`

> **全库无物理外键（FK）**。删除文章时 `blog_comments` 不会级联删除，是应用层负责还是
> 留孤儿数据，取决于 `BlogService` 的实现——**改删除逻辑前必须先确认这一点**，
> 否则会产生脏数据。

---

### 2.4 AI 对话域（2 张）

| 表名 | 用途 | 实体类 | Mapper | 状态 |
|---|---|---|---|---|
| `ai_chat_session` | 会话（与用户绑定） | `AiChatSessionEntity` | `AiChatSessionMapper` | 活跃 |
| `ai_chat_message` | 逐轮消息 | `AiChatMessageEntity` | `AiChatMessageMapper` | 活跃 |

**`ai_chat_session` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `session_id` | VARCHAR(64) NOT NULL | 会话唯一标识（业务 ID，非主键） |
| `user_id` | BIGINT NOT NULL | 归属用户 ID |
| `username` | VARCHAR(100) | 用户名**快照**（冗余存储，用户改名不影响历史） |
| `title` | VARCHAR(255) | 会话标题（列表展示用） |
| `message_count` | INT NOT NULL DEFAULT 0 | 消息条数（冗余计数，避免 count(*)） |
| `prompt_tokens` | INT NOT NULL DEFAULT 0 | 累计 Prompt token |
| `completion_tokens` | INT NOT NULL DEFAULT 0 | 累计 Completion token |
| `created_at` | DATETIME DEFAULT CURRENT_TIMESTAMP | 创建时间 |
| `updated_at` | DATETIME ... ON UPDATE CURRENT_TIMESTAMP | 最后活跃时间 |

**索引**：
- `uk_ai_chat_session_user_sid (user_id, session_id)` 唯一 —— **会话按用户隔离**，防跨用户串话
- `idx_ai_chat_session_sid (session_id)` —— 按 sessionId 单查
- `idx_ai_chat_session_user (user_id, updated_at)` —— 用户会话列表按活跃时间倒序

**`ai_chat_message` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `session_id` | VARCHAR(64) NOT NULL | 所属会话 ID（逻辑外键） |
| `user_id` | BIGINT NOT NULL | 归属用户 ID（冗余，用于按用户直查省一次 join） |
| `role` | VARCHAR(16) NOT NULL | `system` / `user` / `assistant` |
| `content` | MEDIUMTEXT | 消息正文 |
| `attachments` | VARCHAR(500) | 附件 URL，**逗号分隔** |
| `agent_name` | VARCHAR(64) | 实际响应的 Agent 名（如 `financeAgent`） |
| `model_name` | VARCHAR(64) | 模型名（**对外口径**，即「YYL 模型」） |
| `model_real` | VARCHAR(128) | **真实模型标识**，仅供排障/成本核算 |
| `prompt_tokens` | INT NULL | 本轮 Prompt token；未知为 NULL |
| `completion_tokens` | INT NULL | 本轮 Completion token；未知为 NULL |
| `paused` | INT NOT NULL DEFAULT 0 | 是否停在等前端工具结果：`1` 是 / `0` 否 |
| `created_at` | DATETIME DEFAULT CURRENT_TIMESTAMP | 创建时间 |

**索引**：`idx_ai_chat_message_session (session_id, id)`（会话内正序翻页）、
`idx_ai_chat_message_user (user_id, id)`

> `model_name` 与 `model_real` 是**刻意分离**的两列：前者是给用户看的「YYL 模型」，
> 后者是真实模型。若把真实名写进 `model_name`，任何返回该列的接口都会泄露供应商信息。
> 对应代码约束见 `com.yangyun.llmai.ai.client.ModelNames`。

---

### 2.5 OA 域（3 张）

| 表名 | 用途 | 实体类 | Mapper | 状态 |
|---|---|---|---|---|
| `oa_announcements` | 公告通知 | `AnnouncementEntity` | `AnnouncementMapper` | 活跃 |
| `oa_leave_requests` | 请假申请 | `LeaveRequestEntity` | `LeaveRequestMapper` | 活跃 |
| `oa_attendance` | 考勤记录 | `AttendanceEntity` | `AttendanceMapper` | 活跃 |

**`oa_announcements` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `title` | VARCHAR(255) NOT NULL | 公告标题 |
| `content` | LONGTEXT NOT NULL | 公告正文 |
| `type` | VARCHAR(20) NOT NULL DEFAULT 'normal' | `normal` 普通 / `urgent` 紧急 |
| `publisher_id` | BIGINT NOT NULL | 发布人用户 ID |
| `is_top` | INT NOT NULL DEFAULT 0 | 是否置顶：`1` 是 / `0` 否 |
| `start_time` | DATETIME NULL | 生效开始时间；NULL = 立即生效 |
| `end_time` | DATETIME NULL | 生效结束时间；NULL = 不失效 |
| `view_count` | INT NOT NULL DEFAULT 0 | 浏览次数 |
| `created_at` / `updated_at` | DATETIME | 创建 / 更新时间 |

> **无索引**：查询依赖全表扫描。数据量小（公告通常几十条）可接受；
> 若按 `type + is_top + start_time/end_time` 做列表查询变慢，需补复合索引。

**`oa_leave_requests` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `applicant_id` | BIGINT NOT NULL | 申请人用户 ID |
| `leave_type` | VARCHAR(20) NOT NULL | 请假类型：`sick` 病假 / `personal` 事假 / `vacation` 休假 |
| `start_time` | DATETIME NOT NULL | 请假开始时间 |
| `end_time` | DATETIME NOT NULL | 请假结束时间 |
| `days` | DOUBLE NOT NULL | 请假天数（**支持 0.5 天**，故用浮点非整数） |
| `reason` | LONGTEXT NOT NULL | 请假原因 |
| `status` | VARCHAR(20) NOT NULL DEFAULT 'pending' | `pending` 待审 / `approved` 通过 / `rejected` 驳回 |
| `approver_id` | BIGINT NULL | 审批人用户 ID；未审批为 NULL |
| `approve_time` | DATETIME NULL | 审批时间；未审批为 NULL |
| `approval_comment` | LONGTEXT NULL | 审批意见 |
| `created_at` / `updated_at` | DATETIME | 创建 / 更新时间 |

> **无索引**：按 `applicant_id` / `status` 查审批列表会全表扫描，量大后需补。
> `days` 用 `DOUBLE` 存天数存在浮点累加误差（0.1+0.2≠0.3），做年度额度汇总时
> 应在应用层按 `BigDecimal` 或「半天数 × 2」整数换算，**不要直接 SUM 后比较等值**。

**`oa_attendance` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `user_id` | BIGINT NOT NULL | 员工用户 ID |
| `date` | DATETIME NOT NULL | 考勤日期（**datetime 非 date**，实际只用到日期部分） |
| `clock_in_time` | DATETIME NULL | 签到时间；未签到为 NULL |
| `clock_out_time` | DATETIME NULL | 签退时间；未签退为 NULL |
| `clock_in_location` | VARCHAR(255) NULL | 签到地点（文本，无地理索引） |
| `clock_out_location` | VARCHAR(255) NULL | 签退地点 |
| `is_late` | INT NOT NULL DEFAULT 0 | 是否迟到：`1` 是 / `0` 否 |
| `late_minutes` | INT NOT NULL DEFAULT 0 | 迟到分钟数 |
| `is_early_leave` | INT NOT NULL DEFAULT 0 | 是否早退：`1` 是 / `0` 否 |
| `early_leave_minutes` | INT NOT NULL DEFAULT 0 | 早退分钟数 |
| `is_absent` | INT NOT NULL DEFAULT 0 | 是否缺勤：`1` 是 / `0` 否 |
| `remark` | LONGTEXT NULL | 备注 |
| `created_at` / `updated_at` | DATETIME | 创建 / 更新时间 |

> **无索引、且 `date` 是 DATETIME**：按「某员工某天」查考勤必须全表扫描。
> 若 `(user_id, date)` 本应唯一（一人一天一条）却未建唯一索引，**并发签到会产生重复记录**。
> 这是当前 OA 模块最可能踩的坑，上线前建议补
> `UNIQUE KEY uk_oa_attendance_user_date (user_id, date)`。

---

### 2.6 MES 域（3 张）

| 表名 | 用途 | 实体类 | Mapper | 状态 |
|---|---|---|---|---|
| `mes_production_plans` | 生产计划 | `ProductionPlanEntity` | `ProductionPlanMapper` | 活跃 |
| `mes_work_orders` | 生产工单 | `WorkOrderEntity` | `WorkOrderMapper` | 活跃 |
| `mes_quality_inspections` | 质量检验记录 | `QualityInspectionEntity` | `QualityInspectionMapper` | 活跃 |

**`mes_production_plans` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `plan_code` | VARCHAR(100) NOT NULL | 计划编号 |
| `product_id` | VARCHAR(100) NOT NULL | 产品 ID（**字符串**，非数值） |
| `product_name` | VARCHAR(255) NOT NULL | 产品名称（**冗余快照**） |
| `start_date` / `end_date` | DATETIME NOT NULL | 计划起止时间 |
| `planned_quantity` | INT NOT NULL | 计划产量 |
| `actual_quantity` | INT NOT NULL DEFAULT 0 | 实际产量 |
| `status` | VARCHAR(20) NOT NULL DEFAULT 'draft' | `draft` 草稿 / `approved` 已审 / `completed` 完成 |
| `planner_id` | BIGINT NOT NULL | 计划员用户 ID |
| `approver_id` | BIGINT NULL | 审批人用户 ID |
| `remark` | LONGTEXT NULL | 备注 |
| `created_at` / `updated_at` | DATETIME | 创建 / 更新时间 |

**`mes_work_orders` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `work_order_code` | VARCHAR(100) NOT NULL | 工单编号 |
| `plan_id` | BIGINT NOT NULL | 关联生产计划 ID（逻辑外键） |
| `product_id` / `product_name` | VARCHAR(100) NOT NULL / VARCHAR(255) NOT NULL | 产品 ID 与名称（冗余快照） |
| `process_id` / `process_name` | VARCHAR(100) NOT NULL / VARCHAR(255) NOT NULL | 工序 ID 与名称（冗余快照） |
| `planned_start_time` / `planned_end_time` | DATETIME NOT NULL | 计划起止时间 |
| `actual_start_time` / `actual_end_time` | DATETIME NULL | 实际起止时间；未开工/未完工为 NULL |
| `planned_quantity` | INT NOT NULL | 计划数量 |
| `actual_quantity` | INT NOT NULL DEFAULT 0 | 实际数量 |
| `defect_quantity` | INT NOT NULL DEFAULT 0 | 不良品数量 |
| `status` | VARCHAR(20) NOT NULL DEFAULT 'pending' | `pending` 待产 / `running` 生产中 / `completed` 完成 |
| `work_center` | VARCHAR(255) NULL | 工作中心 |
| `assignee_id` | BIGINT NULL | 负责人用户 ID |
| `remark` | LONGTEXT NULL | 备注 |
| `created_at` / `updated_at` | DATETIME | 创建 / 更新时间 |

**`mes_quality_inspections` 字段说明**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | BIGINT PK AUTO_INCREMENT | 主键 |
| `inspection_batch_no` | VARCHAR(100) NOT NULL | 检验批次号 |
| `work_order_id` | BIGINT NOT NULL | 关联工单 ID（逻辑外键） |
| `product_id` | VARCHAR(100) NOT NULL | 产品 ID |
| `inspection_item` | VARCHAR(255) NOT NULL | 检验项目 |
| `inspection_standard` | VARCHAR(255) NOT NULL | 检验标准 |
| `inspection_quantity` | INT NOT NULL | 检验数量 |
| `qualified_quantity` | INT NOT NULL DEFAULT 0 | 合格数量 |
| `unqualified_quantity` | INT NOT NULL DEFAULT 0 | 不合格数量 |
| `result` | VARCHAR(20) NOT NULL DEFAULT 'pass' | `pass` 合格 / `fail` 不合格 |
| `inspector_id` | BIGINT NOT NULL | 检验员用户 ID |
| `inspection_date` | DATETIME NOT NULL | 检验日期 |
| `defect_description` | LONGTEXT NULL | 缺陷描述 |
| `handling_advice` | LONGTEXT NULL | 处理建议 |
| `created_at` / `updated_at` | DATETIME | 创建 / 更新时间 |

> **MES 三张表均无索引**。`mes_work_orders.plan_id`、`mes_quality_inspections.work_order_id`
> 是典型的关联查询入口，无索引会导致父表一有记录、子表查询就全表扫描（N+1 放大）。
> 当前数据量小看不出问题，**接入真实 MES 数据前必须补**。

---

## 三、索引总览

| 表 | 索引 | 来源 |
|---|---|---|
| `bots` | `uk_bots_token (token(255))` UNIQUE | `ensureBotsTokenUniqueIndex()` 补建 |
| `blogs` | `idx_blogs_author (author_id)` | 建表语句 |
| `blogs` | `idx_blogs_status_published (status, published_at)` | 建表语句 |
| `blog_comments` | `idx_blog_comments_blog (blog_id)` | 建表语句 |
| `blog_comments` | `idx_blog_comments_author (author_id)` | 建表语句 |
| `ai_chat_session` | `uk_ai_chat_session_user_sid (user_id, session_id)` UNIQUE | 建表语句 |
| `ai_chat_session` | `idx_ai_chat_session_sid (session_id)` | 建表语句 |
| `ai_chat_session` | `idx_ai_chat_session_user (user_id, updated_at)` | 建表语句 |
| `ai_chat_message` | `idx_ai_chat_message_session (session_id, id)` | 建表语句 |
| `ai_chat_message` | `idx_ai_chat_message_user (user_id, id)` | 建表语句 |
| `users` | **无**（`username` 连唯一索引都没有） | — |
| `t_users` / `user_message` / `logs` | **无** | — |
| OA 三表 | **无** | — |
| MES 三表 | **无** | — |

> **`users.username` 无唯一索引**是当前最需要警觉的一条：靠业务层校验重名，
> 一旦跳过校验的写入路径（脚本、并发请求、未来新接口）出现，就会有同名账号，
> 登录时按 username 查到的第一行决定身份——**可能登进别人的账号**。

---

## 四、遗留与占位表（不要在这上面做新功能）

### 4.1 `t_users` / `user_message` —— 已废弃，勿删勿用

这两张表与 `TUserMapper` / `UserMessageMapper` 一起，是 **Telegram Bot 时代**的产物：

```java
// SchemaInitializer.createTables()
COMMENT='用户表（旧版）'      // t_users
COMMENT='用户消息记录表'      // user_message
```

`user_message` 的字段还带着 `bot_token` / `video_id` / `message_id`（Telegram 消息 ID）这类
Telegram 专有语义，与当前基于 `ai_chat_session` 的 Web 会话体系**不是一回事**。

**处置建议：保留，不删。** 删表属于不可逆的生产变更，风险不在"有没有人用"，
而在"有没有人还在读历史数据"——这一点光看代码无法确认。
真正要下线时，走独立的、有备份的清理流程，不要混在代码整理里。

### 4.2 `logs` —— 纯占位，从未有任何代码使用

建表语句上方代码注释是事实：

```java
// 日志预留表（当前仅建表未使用，保留占位）
```

全仓 `rg` 确认：**无 Entity、无 Mapper、无任何 SQL 引用**。
新日志请走 `logback-spring.xml` 落文件，不要往这张表里写——它连索引和字段规划都没有。

---

## 五、种子数据

`seedAdmin()` 逻辑：**`users` 表完全为空**时插入默认管理员。

| 项 | 值 |
|---|---|
| 用户名 | `xiaoyang` |
| 初始密码 | 见 `SchemaInitializer#seedAdmin`（BCrypt 加密后入库） |
| 角色 | `admin` |

⚠️ **两条必须知道的风险**：

1. **只要表里有任意一行，就不会再建管理员。** 若你手工插了一个普通用户后才发现没有管理员，
   重启**不会**救回来，会永久锁死管理入口。
2. **默认密码是弱密码，且写在源码里。** 生产环境首次启动后，**请立刻登录并修改密码**
   （改密会自增 `password_version`，顶掉所有旧 JWT）。

生产部署时建议把初始密码改为从环境变量读取，而不是硬编码在源码中——**这是一个待办项，
当前版本尚未实现**，部署文档 `docs/deploy/DEPLOY.md` 已将其列为上线检查项。

---

## 六、连接池预算

| 环境 | `maximum-pool-size` | `minimum-idle` | 依据 |
|---|---|---|---|
| dev | 10 | 2 | 本地开发 |
| prod | 5 | 1 | 迁移规格 §3「低配服务器 1C1G」 |

**MySQL 侧 `max_connections` 必须 ≥ 所有实例的 `maximum-pool-size` 之和 + 留量**
（应用之外还有运维连接、mysqldump、监控）。按 3 个实例部署算，
`max_connections` 至少 3×5 + 5 = **20**，建议设 100。

单实例 pool=5 时，**并发请求上限实际被压到 5 个左右的 DB 操作**。慢查询会立刻排队并
导致接口超时，因此 §3 里那些"无索引"的表在扩容前必须先把索引补上。

---

## 七、改表结构的正确流程（照做，勿跳步）

1. 改 `SchemaInitializer.createTables()` 里对应表的 `CREATE TABLE`（只影响新库）
2. **新增**一个 `ensureXxx()` 私有方法：查 `information_schema` 确认目标列/索引不存在 → 执行 ALTER
3. 在 `init()` 的 `createTables()` 之后调用它（顺序在 `seedAdmin()` 之前）
4. 同步更新本文档 §2 / §3
5. 用**已有数据的旧库**跑一次启动，确认日志打出「已为 xxx 补充 yyy」且不报错
6. 用**空库**跑一次启动，确认建表成功（证明第 1 步也生效）
7. 两条路径都过，才能合并

> 只做第 1 步是本项目最常见的事故来源：本地空库（dev 的 `createDatabaseIfNotExist=true`）
> 一路正常，生产旧库直接 `Unknown column`。

长期建议：引入 Flyway（`spring-boot-starter-flyway` + `V1__init.sql`），
把上述手工双轨变成版本化单轨。**此项未实施，需单独排期与评审**（涉及历史库 baseline，不能直接上）。
