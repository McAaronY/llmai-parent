# llmai-oa 模块开发文档

> 办公自动化（OA）模块：公告、考勤、请假三块业务。
> 本文说明职责边界、代码结构、接口清单、状态机与已知约束，
> 前端契约另见 [`../frontend/OA_MES_Flowable_API_Requirement.md`](../frontend/OA_MES_Flowable_API_Requirement.md)。

---

## 1. 模块结构

OA 的代码**刻意分散在四处**，不是放在一个模块里：

```
llmai-oa/                                     ← 业务层（本模块）
└── src/main/java/com/yangyun/llmai/oa/
    ├── dto/
    │   ├── AnnouncementDtos.java              # 公告 请求/响应/分页
    │   ├── AttendanceDtos.java                # 考勤 请求/响应/分页
    │   └── LeaveRequestDtos.java              # 请假 请求/响应/分页
    └── service/
        ├── AnnouncementService.java           # 公告：CRUD + 浏览量
        ├── AttendanceService.java             # 考勤：CRUD + 打卡 + 迟到早退旷工计算
        └── LeaveRequestService.java           # 请假：CRUD + 审批状态流转

llmai-common/src/main/java/com/yangyun/llmai/common/db/
├── entity/oa/                                 # 实体（@TableName 映射）
│   ├── AnnouncementEntity.java                → oa_announcements
│   ├── AttendanceEntity.java                  → oa_attendance
│   └── LeaveRequestEntity.java                → oa_leave_requests
└── mapper/oa/                                 # Mapper（全部继承 BaseMapper，无自定义 SQL）
    ├── AnnouncementMapper.java
    ├── AttendanceMapper.java
    └── LeaveRequestMapper.java

app/src/main/java/com/yangyun/app/controller/oa/  ← HTTP 层（不在本模块内）
├── AnnouncementController.java
├── AttendanceController.java
└── LeaveRequestController.java
```

### 1.1 为什么 Controller 不在 llmai-oa

`llmai-oa/pom.xml` 中只有 `llmai-common` + `spring-boot-starter`，**没有 Web 依赖**。
OA 是纯业务契约模块：DTO 与 Service 可被任何传输层（REST / WebSocket / Agent 工具链）
复用，Controller 统一放在 `app` 模块做 HTTP 适配。

同理，`llmai-mes` 也遵循该约定（Flowable 的 Controller 例外，
它自带 `FlowableController`）。

### 1.2 为什么 Entity / Mapper 不在 llmai-oa

`llmai-common` 是唯一声明 MyBatis-Plus 与数据源配置的模块；
把映射类放回 `common.db.entity.oa` / `common.db.mapper.oa` 可以避免
`llmai-oa` 引入 `mybatis-plus` 依赖，也让数据库结构一目了然（见 `docs/database/Schema.md`）。

---

## 2. 功能子模块

### 2.1 公告管理 Announcement

- **前缀**：`/api/oa/announcements`
- **Swagger 分组**：`OA 公告管理`
- **专属字段**
  - `type`：`normal` 普通 / `important` 重要 / `urgent` 紧急（前端按此着色）
  - `isTop`：置顶标志 `1` / `0`
  - `startTime` / `endTime`：生效区间，NULL 表示立即生效 / 不失效
  - `viewCount`：浏览次数，`POST /{id}/view` 自增
- **发布人来源**：`publisherId` **由后端从登录态覆盖**
  （`SecurityUtils.getCurrentUserId()`），前端传什么都会被忽略。
  未登录时该方法返回 `"anonymous"`，`Long.valueOf` 会抛 `NumberFormatException`，
  因此该接口必须挂在需要鉴权的路径下。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/` | 创建公告 |
| PUT | `/{id}` | 更新公告（仅非 null 字段生效） |
| DELETE | `/{id}` | 删除公告 |
| GET | `/{id}` | 公告详情 |
| GET | `/` | 分页列表（`type` / `isTop` / `startTimeFrom` / `startTimeTo` 可选） |
| POST | `/{id}/view` | 浏览数 +1 |

### 2.2 考勤管理 Attendance

- **前缀**：`/api/oa/attendance`
- **Swagger 分组**：`OA 考勤管理`
- **核心规则**：同一员工同一天只有一条记录。`clock-in` / `clock-out`
  先按 `(userId, date)` 查，存在则更新、不存在则插入。
- **自动判定**：迟到 / 早退 / 缺勤在写入时计算，`remark` 与判定结果均由服务层决定，
  不接受前端伪造。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/` | 手工创建考勤记录 |
| PUT | `/{id}` | 更新考勤记录 |
| DELETE | `/{id}` | 删除考勤记录 |
| GET | `/{id}` | 考勤详情 |
| GET | `/` | 分页列表（`userId` / `dateFrom` / `dateTo` 可选） |
| POST | `/clock-in` | 上班打卡（`userId`、`location`） |
| POST | `/clock-out` | 下班打卡（`userId`、`location`） |
| GET | `/today/{userId}` | 今日考勤记录，无记录时 `data` 为 null |

### 2.3 请假管理 LeaveRequest

- **前缀**：`/api/oa/leave-requests`
- **Swagger 分组**：`OA 请假管理`
- **状态机**

```
                 approve()
   pending  ────────────────►  approved
      │  ▲
      │  └──── reject() ────►  rejected
      │
      └──── cancelled（撤销，业务字段表达，无独立接口）

     approved / rejected 为终态，再次审批返回 400
```

- **约束**：`approve` / `reject` 只接受 `pending` 记录，否则抛
  `BusinessException.badRequest`；审批时一并写入 `approverId`、`approveTime`、
  `approvalComment`。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/` | 创建请假申请（初始 `pending`） |
| PUT | `/{id}` | 更新申请 / 审批结果 |
| DELETE | `/{id}` | 删除申请 |
| GET | `/{id}` | 申请详情 |
| GET | `/` | 分页列表（`applicantId` / `status` / `startTimeFrom` / `startTimeTo` 可选） |
| POST | `/{id}/approve` | 批准（`approverId`、`comment`） |
| POST | `/{id}/reject` | 拒绝（`approverId`、`comment`） |

---

## 3. 数据表

三张表均为 `InnoDB` + `utf8mb4`，无外键（用户 ID 由 `users.id` 逻辑关联）。
字段级说明与索引建议见 [`../database/Schema.md`](../database/Schema.md) §2.5，
建表语句见 `app/src/main/resources/sql/schema.sql`。

| 表名 | 行粒度 |
|---|---|
| `oa_announcements` | 一条公告 |
| `oa_leave_requests` | 一份请假单 |
| `oa_attendance` | 一个员工的一天 |

---

## 4. 响应约定

全部走统一三段式（见根 `AGENTS.md` §6 / [`../frontend/OA_MES_Flowable_API_Requirement.md`](../frontend/OA_MES_Flowable_API_Requirement.md)）：

```json
{ "code": 200, "message": "ok", "data": { ... } }
```

- 分页数据统一形如 `data.records / total / current / size / pages`
- 缺失资源 → `BusinessException.notFound` → `code=404`
- 状态非法 → `BusinessException.badRequest` → `code=400`

---

## 5. 测试

`llmai-oa/src/test/java/com/yangyun/llmai/oa/service/` 下按 Service 分文件，
使用 Mockito mock Mapper，不启动 Spring 容器：

| 测试类 | 关注点 |
|---|---|
| `AttendanceServiceTest` | 日期归零与落库、打卡幂等、迟到/早退/缺勤计算 |
| `LeaveRequestServiceTest` | 状态机流转、非 pending 审批拦截、审批字段写入 |
| `AnnouncementServiceTest` | CRUD、浏览量自增、分页参数归一化 |

运行：

```bash
mvn -pl llmai-oa test
```

---

## 6. 已知约束

1. **考勤判定时间点硬编码**：上班 `09:00`、下班 `18:00`，写在
   `AttendanceService` 的常量里，未接班表 / 配置中心。多班次组织需改造。
2. **`oa_attendance` 的 `date` 是 DATETIME**：存储值统一为当天 `00:00:00`，
   当日查询必须用同样的归零值，否则等值匹配失败。
3. **无唯一索引兜底**：`(user_id, date)` 没有 `UNIQUE` 约束，并发打卡靠「先查后写」
   去重，极端并发下可能产生两条记录。高并发场景需补唯一索引并转为 `INSERT ... ON DUPLICATE KEY UPDATE`。
4. **请假审批人来自请求参数**：当前 `approverId` 由前端传入，尚未与登录态绑定，
   适合单组织内网部署；对外暴露前应改为从 `SecurityUtils` 取。
5. **报销模块未实现**：`llmai-oa/pom.xml` 的 description 提到"报销"，但代码与表均不存在，
   属历史描述遗留。

> 以上 5 条只是"当前是什么样"。每一条的**成因、影响、建议方案、改动面、判定标准**，
> 以及另外 5 条本轮才发现的问题（唯一索引缺失、`days` 浮点精度、缺勤判定缺口、
> 无鉴权与数据归属校验、`getToday` 空值契约），统一见
> [`../review/OA_TECH_DEBT.md`](../review/OA_TECH_DEBT.md)（编号 D1–D10）。
> 该文件状态为**待决策、未执行**。
