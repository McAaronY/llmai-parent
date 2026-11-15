# OA / MES 前端对接文档（接口 + 流程）

> 适用范围：`llmai-oa`（公告、考勤、请假）、`llmai-mes`（生产计划、工单、质量检验）。
> 本文与另外两份文档的关系见 [§0.3](#03-与已有文档的关系)。
> 最后核对：已逐个比对 Controller 与 Service 源码，字段名、校验规则、状态机均以代码为准。

---

## 0. 阅读须知

### 0.1 统一响应结构

所有接口返回 HTTP 200，业务结果看 `body.code`：

```json
{ "code": 200, "message": "ok", "data": { } }
```

| body.code | 含义 | 前端动作 |
|---|---|---|
| `200` | 成功 | 取 `data` |
| `400` | 参数或状态不合法 | 提示 `message`（**文案是后端写的，可直接展示**） |
| `401` | 未登录 / token 失效 | 跳登录页 |
| `403` | 权限不足 | 提示无权限 |
| `404` | 资源不存在 | 提示 `message`，通常是「XX不存在」 |
| `500` | 服务端异常 | 提示「服务器内部错误」|

> **401 / 403 是网关级错误**，由安全过滤器返回，body 未必带 `data` 字段，前端按 HTTP 状态判断更稳。
> **400 / 404 / 500 是 HTTP 200 + body.code**，必须按 body 判断，不能看 HTTP 状态。

失败时 `data` 为 `null`（字段保留，不省略）。

### 0.2 鉴权（重要，容易漏）

`SecurityConfig` 的规则是 `/api/**` 一律 `authenticated`。**OA 和 MES 没有任何一个接口开放匿名访问。**

- 不携带 `Authorization: Bearer <jwt>` → 所有 OA/MES 接口返回 **HTTP 401**
- 携带了 token 但账号没有额外权限 → 500/400 之类的业务错误，OA/MES **目前不区分角色**，只要登录就能调（`/api/admin/**`、`/api/bot/admin/**` 才要 ADMIN）

> 也就是说：OA/MES 现在是「登录即可用」，没有细粒度权限控制。
> 详见 `docs/review/OA_TECH_DEBT.md` D10。前端如果打算按角色隐藏按钮，**后端目前不会拦截**，
> 属于前端自觉，不能当安全边界用。

### 0.3 与已有文档的关系

| 文档 | 用途 |
|---|---|
| **本文** | 接口字段 + 业务流程 + 校验规则 + 已确认缺陷。开发照着写 |
| `OA_MES_Flowable_API_Requirement.md` | 接口清单（本文的 §2 覆盖它，且有修正）|
| `OA_MES_Flowable_API_Guide.md` | 前端工程架构建议（框架、路由、状态管理），与业务无关 |

**已有两份文档中的已知错误，本文已修正，请以本文为准：**

1. Requirement 文档包含 **Flowable（工作流）接口**。该引擎已于本次改动**默认关闭**，
   `/api/flowable/**` 全部不再注册，调用返回 **404**。详见 §5。
2. Requirement 文档说「DTO 字段定义请参考后端源码逆向推断」，且未列字段。本文 §2 给出完整字段表。
3. Requirement 文档未提及鉴权。实际**全部接口都需登录**，见 §0.2。
4. Requirement 文档未提及公告创建在异常情况下的 500 问题，见 §6.1。

---

## 1. 统一约定

### 1.1 分页请求参数

所有列表接口统一：

| 参数 | 类型 | 默认 | 说明 |
|---|---|---|---|
| `page` | int | `1` | 页码，从 1 开始 |
| `pageSize` | int | `20` | 每页条数 |

**后端会静默归一化，不会报错**（`PageQuery`）：

- `page < 1` → 按 `1` 处理
- `pageSize < 1` → 按 `1` 处理
- `pageSize > 100` → **按 100 处理**

> 前端注意：想一次拉 1000 条是拿不到的，只会拿到 100 条，且 `code` 仍是 200，不会提示。
> 分页器「每页条数」下拉建议只给 `10 / 20 / 50 / 100`。

### 1.2 分页响应结构

`data` 是 `PageResult` 对象：

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "records": [ /* 当前页记录 */ ],
    "total": 137,
    "current": 1,
    "size": 20,
    "pages": 7
  }
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| `records` | array | 当前页数据列表 |
| `total` | long | 总记录数 |
| `current` | long | 当前页码 |
| `size` | long | 每页条数（**归一化后的真实值**，非前端传值）|
| `pages` | long | 总页数 |

> 字段名是 `records`，不是 `list` / `rows` / `items`。
> `size` 返回后端实际用的值：前端传 1000 会收到 `size: 100`。

### 1.3 列表排序

所有列表接口**固定按 `createdAt` 倒序**（最新在前），且**不支持前端指定排序字段**。
传 `sort` / `order` 参数会被忽略。需要别的排序请前端自行对当前页数据排。

### 1.4 日期格式

后端字段类型是 `java.util.Date`，Jackson 序列化后是**时间戳（long 毫秒）**或 ISO 8601 字符串，
取决于全局 Jackson 配置。

**请求时**：查询参数里的日期（如 `startDateFrom`）建议传 ISO 8601（`2026-01-01T00:00:00Z`）
或 `yyyy-MM-dd HH:mm:ss`；请求体里的日期字段传 ISO 8601 字符串或毫秒时间戳。

> 前端务必在联调时用一个真实请求确认序列化格式，再统一写 dayjs 转换。
> 不要在没验证的情况下假定是 `"2026-01-01"` 这种纯日期串。

### 1.5 更新语义：部分更新（null 即忽略）

OA 和 MES 所有的 `PUT /{id}` 都是**部分更新**：请求体里为 `null` 的字段会被**忽略**，
保留数据库原值。不是整体覆盖。

```jsonc
// 只想改备注，其它字段不用传
PUT /api/mes/work-orders/12
{ "remark": "加急" }
```

> **副作用（需前端注意）**：无法通过 `PUT` 把某个字段**清空成 null**。
> 例如想把 `remark` 清空，传 `"remark": null` 会被当成「不修改」，原值保留；
> 传 `"remark": ""`（空串）才能清空。

### 1.6 创建接口响应

所有 `POST /` 创建接口只返回新建记录的 ID：

```json
{ "code": 200, "message": "ok", "data": { "id": 42 } }
```

要拿完整对象，创建后再调一次 `GET /{id}`。

---

## 2. 接口清单与字段定义

### 2.1 公告管理 `/api/oa/announcements`

#### 接口

| 方法 | 路径 | 说明 | 请求 | 响应 `data` |
|---|---|---|---|---|
| POST | `/api/oa/announcements` | 创建公告 | Body: Create 对象 | `{ "id": long }` |
| PUT | `/api/oa/announcements/{id}` | 更新公告 | Body: Update 对象 | `null`（只有 message）|
| DELETE | `/api/oa/announcements/{id}` | 删除公告 | — | `null` |
| GET | `/api/oa/announcements/{id}` | 详情 | — | Response 对象 |
| GET | `/api/oa/announcements` | 列表 | Query（见下）| `PageResult<Response>` |
| POST | `/api/oa/announcements/{id}/view` | 查看次数 +1 | — | `null` |

#### 列表查询参数

| 参数 | 类型 | 必填 | 默认 | 说明 |
|---|---|---|---|---|
| `page` | int | 否 | 1 | 页码 |
| `pageSize` | int | 否 | 20 | 每页条数（上限 100）|
| `type` | string | 否 | — | `normal` / `important` / `urgent` |
| `isTop` | int | 否 | — | `0` 不置顶，`1` 置顶 |
| `startTimeFrom` | date | 否 | — | 生效开始时间 ≥ |
| `startTimeTo` | date | 否 | — | 生效开始时间 ≤ |

#### 提交字段（Create / Update）

| 字段 | 类型 | Create | Update | 说明 |
|---|---|---|---|---|
| `title` | string | 有 | 有 | 标题 |
| `content` | string | 有 | 有 | 正文 |
| `type` | string | 有 | 有 | `normal` / `important` / `urgent` |
| `publisherId` | long | 有 | **无** | 创建时**由后端从登录态覆盖**，前端传了也没用 |
| `isTop` | int | 有 | 有 | `0` / `1` |
| `startTime` | date | 有 | 有 | 展示开始时间 |
| `endTime` | date | 有 | 有 | 展示结束时间 |

> `publisherId` 不在 Update 对象里，更新时无法改发布人。

#### 响应字段（AnnouncementResponse）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | long | 主键 |
| `title` | string | 标题 |
| `content` | string | 正文 |
| `type` | string | 类型 |
| `publisherId` | long | 发布人 ID |
| `isTop` | int | 是否置顶 |
| `startTime` / `endTime` | date | 生效区间 |
| `viewCount` | int | 查看次数 |
| `createdAt` / `updatedAt` | date | 创建 / 更新时间 |

#### 注意

- **`type` 取值后端不校验**，传 `abc` 也能存进去🍂。前端下拉框要用固定枚举，不要开放输入。
- `isTop` 同理不校验，建议用 0/1 单选。
- `POST /{id}/view` 是独立计数器接口，**不是幂等的**，每次调用都 +1。前端别在列表渲染时批量调用，会被刷。

---

### 2.2 考勤管理 `/api/oa/attendance`

#### 接口

| 方法 | 路径 | 说明 | 请求 | 响应 `data` |
|---|---|---|---|---|
| POST | `/api/oa/attendance` | 创建考勤记录 | Body: Create 对象 | `{ "id": long }` |
| PUT | `/api/oa/attendance/{id}` | 更新 | Body: Update 对象 | `null` |
| DELETE | `/api/oa/attendance/{id}` | 删除 | — | `null` |
| GET | `/api/oa/attendance/{id}` | 详情 | — | Response |
| GET | `/api/oa/attendance` | 列表 | Query（见下）| `PageResult<Response>` |
| POST | `/api/oa/attendance/clock-in` | 上班打卡 | Query: `userId`, `location`(可选) | `{ "id": long }` |
| POST | `/api/oa/attendance/clock-out` | 下班打卡 | Query: `userId`, `location`(可选) | `{ "id": long }` |
| GET | `/api/oa/attendance/today/{userId}` | 今日考勤 | — | Response **或 `null`** |

#### 列表查询参数

| 参数 | 类型 | 必填 | 默认 | 说明 |
|---|---|---|---|---|
| `page` | int | 否 | 1 | 页码 |
| `pageSize` | int | 否 | 20 | 每页条数 |
| `userId` | long | 否 | — | 按员工过滤 |
| `dateFrom` | date | 否 | — | 考勤日期 ≥ |
| `dateTo` | date | 否 | — | 考勤日期 ≤ |

#### 提交字段（Create）

| 字段 | 类型 | 说明 |
|---|---|---|
| `userId` | long | 员工 ID |
| `date` | date | 考勤日期，**仅日期部分有效**；不传则取今天 |
| `clockInTime` | date | 上班打卡时间 |
| `clockOutTime` | date | 下班打卡时间 |
| `clockInLocation` | string | 上班打卡地点 |
| `clockOutLocation` | string | 下班打卡地点 |
| `remark` | string | 备注 |

#### 提交字段（Update）

| 字段 | 类型 | 说明 |
|---|---|---|
| `clockInTime` / `clockOutTime` | date | 打卡时间 |
| `clockInLocation` / `clockOutLocation` | string | 打卡地点 |
| `isLate` | int | `0` 未迟到 / `1` 迟到 |
| `lateMinutes` | int | 迟到分钟数 |
| `isEarlyLeave` | int | `0` 未早退 / `1` 早退 |
| `earlyLeaveMinutes` | int | 早退分钟数 |
| `isAbsent` | int | `0` 未缺勤 / `1` 缺勤 |
| `remark` | string | 备注 |

#### 响应字段（AttendanceResponse）

包含上面 Update 的全部字段，外加 `id`、`userId`、`date`、`createdAt`、`updatedAt`。

#### 打卡判定规则（前端展示「迟到/早退」必须对齐）

服务端硬编码（`AttendanceService`），**不可配置**：

| 常量 | 值 | 作用 |
|---|---|---|
| `WORK_START_HOUR` | **9** | 打卡时间晚于 9:00 判为迟到 |
| `WORK_END_HOUR` | **18** | 下班打卡早于 18:00 判为早退 |

- `lateMinutes` = 打卡时刻距 09:00 的分钟数；`<= 9:00` 为 `0`
- `earlyLeaveMinutes` = `18:00` 距下班打卡时刻的分钟数；`>= 18:00` 为 `0`
- `isAbsent` = **上下班两次打卡都为 null** 才为 `1`

> **口径提醒（易错）**：
> 1. 09:00 **整**打卡，`lateMinutes` = 0，但 `isLate` 仍为 `1`。
>    因为判定是 `lateMinutes > 0`……实际 09:00:30 这类带秒的时间会算迟到。
>    前端展示「迟到 X 分钟」时，若拿到 `isLate=1` 且 `lateMinutes=0`，显示「迟到」不要显示「迟到 0 分钟」。
> 2. 只打上班卡、忘打下班卡 → `isAbsent=0`（**不算缺勤**），`isEarlyLeave` 为 0。
> 3. `createAttendance` 会**忽略**请求体里传的 `isLate`/`lateMinutes` 等字段，一律按打卡时间重算。
>    只有 `PUT` 才认这些字段（用于人工补录修正）。
> 4. 缺勤恒为 0 的历史缺陷已在本轮修复为「两次都没打才算缺勤」，
>    但 `createAttendance` 场景下客户端很难构造出两次都为 null，实际主要在「过期补录」时体现。

---

### 2.3 请假管理 `/api/oa/leave-requests`

#### 接口

| 方法 | 路径 | 说明 | 请求 | 响应 `data` |
|---|---|---|---|---|
| POST | `/api/oa/leave-requests` | 创建申请 | Body: Create | `{ "id": long }` |
| PUT | `/api/oa/leave-requests/{id}` | 更新 | Body: Update | `null` |
| DELETE | `/api/oa/leave-requests/{id}` | 删除 | — | `null` |
| GET | `/api/oa/leave-requests/{id}` | 详情 | — | Response |
| GET | `/api/oa/leave-requests` | 列表 | Query（见下）| `PageResult<Response>` |
| POST | `/api/oa/leave-requests/{id}/approve` | 批准 | Query: `approverId`, `comment`(可选)| `null` |
| POST | `/api/oa/leave-requests/{id}/reject` | 拒绝 | Query: `approverId`, `comment`玲(可选)| `null` |

#### 列表查询参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `page` / `pageSize` | int | 否 | 同上 |
| `applicantId` | long | 否 | 申请人过滤 |
| `status` | string | 否 | `pending` / `approved` / `rejected` / `cancelled` |
| `startTimeFrom` / `startTimeTo` | date | 否 | 请假开始时间区间 |

#### 提交字段（Create）

| 字段 | 类型 | 说明 |
|---|---|---|
| `applicantId` | long | 申请人 ID |
| `leaveType` | string | `sick` 病假 / `personal` 事假 / `vacation` 休假 / `other` 其他 |
| `startTime` | date | 请假开始 |
| `endTime` | date | 请假结束 |
| `days` | double | 请假天数（前端算好传，后端不按时间重算）|
| `reason` | string | 事由 |

#### 提交字段（Update）

| 字段 | 类型 | 说明 |
|---|---|---|
| `leaveType` | string | 同上 |
| `startTime` / `endTime` | date | 时间区间 |
| `days` | double | 天数 |
| `reason` | string | 事由 |
| `status` | string | `pending` / `approved` / `rejected` / `cancelled` |
| `approvalComment` | string | 审批意见 |

#### 响应字段（LeaveRequestResponse）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | long | 主键 |
| `applicantId` | long | 申请人 |
| `leaveType` | string | 请假类型 |
| `startTime` / `endTime` | date | 区间 |
| `days` | double | 天数 |
| `reason` | string | 事由 |
| `status` | string | 状态 |
| `approverId` | long | 审批人 |
| `approveTime` | date | 审批时间 |
| `approvalComment` | string | 审批意见 |
| `createdAt` / `updatedAt` | date | 时间戳 |

---

### 2.4 生产计划 `/api/mes/production-plans`

#### 接口

| 方法 | 路径 | 说明 | 请求 | 响应 `data` |
|---|---|---|---|---|
| POST | `/api/mes/production-plans` | 创建计划 | Body: Create | `{ "id": long }` |
| PUT | `/api/mes/production-plans/{id}` | 更新计划 | Body: Update | `null` |
| DELETE | `/api/mes/production-plans/{id}` | 删除计划 | — | `null` |
| GET | `/api/mes/production-plans/{id}` | 详情 | — | Response |
| GET | `/api/mes/production-plans` | 列表 | Query | `PageResult<Response>` |
| POST | `/api/mes/production-plans/{id}/approve` | 批准 | Query: `approverId`（**必填**）| `null` |
| POST | `/api/mes/production-plans/{id}/start` | 开始执行 | — | `null` |
| POST | `/api/mes/production-plans/{id}/complete` | 完成 | Query: `actualQuantity`（**可选**）| `null` |

#### 列表查询参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `page` / `pageSize` | int | 否 | 同上 |
| `status` | string | 否 | 状态过滤 |
| `startDateFrom` / `startDateTo` | date | 否 | 计划开始日期区间 |
| `productId` | string | 否 | 产品 ID 精确匹配 |

#### 提交字段（Create）

| 字段 | 类型 | 说明 |
|---|---|---|
| `planCode` | string | 计划编号 |
| `productId` | string | 产品 ID |
| `productName` | string | 产品名称 |
| `startDate` / `endDate` | date | 计划起止日期 |
| `plannedQuantity` | int | 计划产量 |
| `remark` | string | 备注 |

#### 提交字段（Update）

与 Create 相同，另加：

| 字段 | 类型 | 说明 |
|---|---|---|
| `status` | string | **只允许传 `cancelled`**，见 §4.1 |

#### 响应字段（ProductionPlanResponse）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | long | 主键 |
| `planCode` | string | 计划编号 |
| `productId` / `productName` | string | 产品 |
| `startDate` / `endDate` | date | 计划起止 |
| `plannedQuantity` | int | 计划产量 |
| `actualQuantity` | int | 实际产量（完工后写入）|
| `status` | string | 见 §4.1 |
| `plannerId` | long | 计划人 |
| `approverId` | long | 审批人（`approve` 时写入）|
| `remark` | string | 备注 |
| `createdAt` / `updatedAt` | date | 时间戳 |

---

### 2.5 工单 `/api/mes/work-orders`

#### 接口

| 方法 | 路径 | 说明 | 请求 | 响应 `data` |
|---|---|---|---|---|
| POST | `/api/mes/work-orders` | 创建工单 | Body: Create | `{ "id": long }` |
| PUT | `/api/mes/work-orders/{id}` | 更新工单 | Body: Update | `null` |
| DELETE | `/api/mes/work-orders/{id}` | 删除工单 | — | `null` |
| GET | `/api/mes/work-orders/{id}` | 详情 | — | Response |
| GET | `/api/mes/work-orders` | 列表 | Query | `PageResult<Response>` |
| POST | `/api/mes/work-orders/{id}/release` | 下达 | — | `null` |
| POST | `/api/mes/work-orders/{id}/start` | 开始执行 | — | `null` |
| POST | `/api/mes/work-orders/{id}/pause` | 暂停 | — | `null` |
| POST | `/api/mes/work-orders/{id}/resume` | 恢复 | — | `null` |
| POST | `/api/mes/work-orders/{id}/complete` | 完工 | Query: `actualQuantity`, `defectQuantity`（**均必填**）| `null` |

#### 列表查询参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `page` / `pageSize` | int | 否 | 同上 |
| `planId` | long | 否 | 所属生产计划 |
| `status` | string | 否 | 状态过滤 |
| `workCenter` | string | 否 | 工作中心 |
| `assigneeId` | long | 否 | 负责人 |
| `plannedStartTimeFrom` / `plannedStartTimeTo` | date | 否 | 计划开始时间区间 |

#### 提交字段（Create）

| 字段 | 类型 | 说明 |
|---|---|---|
| `workOrderCode` | string | 工单号 |
| `planId` | long | 关联生产计划 ID；**传了就必须存在**，否则 400 |
| `productId` / `productName` | string | 产品 |
| `processId` / `processName` | string | 工序 |
| `plannedStartTime` / `plannedEndTime` | date | 计划起止 |
| `plannedQuantity` | int | 计划数量 |
| `workCenter` | string | 工作中心 |
| `assigneeId` | long | 负责人 |
| `remark` | string | 备注 |

#### 提交字段（Update）

Create 的全部字段，外加：

| 字段 | 类型 | 说明 |
|---|---|---|
| `actualStartTime` / `actualEndTime` | date | 实际起止时间 |
| `actualQuantity` | int | 实际产量 |
| `defectQuantity` | int | 不良品数量 |
| `status` | string | **只允许传 `cancelled`**，见 § вмест4.2 |

> `Update` 里**没有** `createdAt` / `updatedAt`，这两个由后端维护。

#### 响应字段（WorkOrderResponse）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | long | 主键 |
| `workOrderCode` | string | 工单号 |
| `planId` | long | 所属生产计划 |
| `productId` / `productName` | string | 产品 |
| `processId` / `processName` | string | 工序 |
| `plannedStartTime` / `plannedEndTime` | date | 计划起止 |
| `actualStartTime` / `actualEndTime` | date | 实际起止（`start` / `complete` 时写入）|
| `plannedQuantity` | int | 计划数量 |
| `actualQuantity` | int | 实际产量 |
| `defectQuantity` | int | 不良品数量 |
| `status` | string | 见 §4.2 |
| `workCenter` | string | 工作中心 |
| `assigneeId` | long | 负责人 |
| `remark` | string | 备注 |
| `createdAt` / `updatedAt` | date | 时间戳 |

---

### 2.6 质量检验 `/api/mes/quality-inspections`

#### 接口

| 方法 | 路径 | 说明 | 请求 | 响应 `data` |
|---|---|---|---|---|
| POST | `/api/mes/quality-inspections` | 创建检验记录 | Body: Create | `{ "id": long }` |
| PUT | `/api/mes/quality-inspections/{id}` | 更新 | Body: Update | `null` |
| DELETE | `/api/mes/quality-inspections/{id}` | 删除 | — | `null` |
| GET | `/api/mes/quality-inspections/{id}` | 详情 | — | Response |
| GET | `/api/mes/quality-inspections` | 列表 | Query | `PageResult<Response>` |
| POST | `/api/mes/quality-inspections/{id}/complete` | 登记检验结论 | Query: 见下 | `null` |
| GET | `/api/mes/quality-inspections/summary/{workOrderId}` | 工单质量汇总 | — | `QualitySummaryResponse` |

#### 列表查询参数

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `page` / `pageSize` | int | 否 | 同上 |
| `workOrderId` | long | 否 | 工单过滤 |
| `result` | string | 否 | `pending` / `pass` / `fail` / `rework` |
| `inspectionDateFrom` / `inspectionDateTo` | date | 否 | 检验日期区间 |

#### 提交字段（Create）

| 字段 | 类型 | 说明 |
|---|---|---|
| `inspectionBatchNo` | string | 检验批次号 |
| `workOrderId` | long | 关联工单 ID |
| `productId` | string | 产品 |
| `inspectionItem` | string | 检验项 |
| `inspectionStandard` | string | 检验标准 |
| `inspectionQuantity` | int | 送检数量 |

> 创建时后端强制写入 `result="pending"`、`qualifiedQuantity=0`、`unqualifiedQuantity=0`、
> `inspectionDate=当前时间`，**前端传这些值会被忽略**。

#### 提交字段（Update）

| 字段 | 类型 | 说明 |
|---|---|---|
| `inspectionBatchNo` | string | 批次号 |
| `workOrderId` | long | 工单 |
| `productId` | string | 产品 |
| `inspectionItem` | string | 检验项 |
| `inspectionStandard` | string | 检验标准 |
| `inspectionQuantity` | int | 送检数量 |
| `qualifiedQuantity` | int | 合格数｜ **仅 `pending` 时可改** |
| `unqualifiedQuantity` | int | 不合格数 **仅 `pending` 时可改** |
| `result` | string | 结论 **仅 `pending` 时可改** |
| `inspectorId` | long | 检验员 |
| `inspectionDate` | date | 检验日期 |
| `defectDescription` | string | 缺陷描述 |
| `handlingAdvice` | string | 处理建议（结论登记后**仍可**补录）|

#### 登记结论 `POST /{id}/complete`

全部通过 **Query 参数**传，不是 Body：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `qualifiedQuantity` | int | **是** | 合格数量，≥ 0 |
| `unqualifiedQuantity` | int | **是** | 不合格数量，≥ 0 |
| `result` | string | **是** | `pending` / `pass` / `fail` / `rework` |
| `defectDescription` | string | 否 | 缺陷描述 |
| `handlingAdvice` | string | 否 | 处理建议 |

> 只允许对 `result="pending"` 的记录调用，否则 400「只能完成待检验的质量检验记录」。
> 数量不做「合格 + 不合格 = 送检数」的强制校验（抽检、破坏性检验等场景合法），
> 前端如需提示请自行做**软提示**，不要拦死。

#### 响应字段（QualityInspectionResponse）

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | long | 主键 |
| `inspectionBatchNo` | string | 批次号 |
| `workOrderId` | long | 工单 ID |
| `productId` | string | 产品 |
| `inspectionItem` | string | 检验项 |
| `inspectionStandard` | string | 检验标准 |
| `inspectionQuantity` | int | 送检数量 |
| `qualifiedQuantity` | int | 合格数 |
| `unqualifiedQuantity` | int | 不合格数 |
| `result` | string | 结论 |
| `inspectorId` | long | 检验员 |
| `inspectionDate` | date | 检验日期 |
| `defectDescription` | string | 缺陷描述 |
| `handlingAdvice` | string | 处理建议 |
| `createdAt` / `updatedAt` | date | 时间戳 |

#### 质量汇总响应（QualitySummaryResponse）

`GET /api/mes/quality-inspections/summary/{workOrderId}` 返回：

| 字段 | 类型 | 说明 |
|---|---|---|
| `workOrderId` | long | 回显的工单 ID |
| `totalInspectionQuantity` | int | 所有记录送检数量之和 |
| `totalQualifiedQuantity` | int | 合格数量之和 |
| `totalUnqualifiedQuantity` | int | 不合格数量之和 |
| `qualifiedRate` | double | 合格率，**0.0 ~ 1.0 的小数** |
| `passCount` | int | 结论 `pass` 的记录条数 |
| `failCount` | int | 结论 `fail` 的记录条数 |
| `reworkCount` | int | 结论 `rework` 的记录条数 |
| `totalInspections` | int | 记录总条数 |

> **两个易错点**：
> 1. `qualifiedRate` 是 `0.8636` 这样的比例，**不是** `86.36`。
>    前端展示要 `* 100` 再 `toFixed(2)` + `%`。
> 2. **该工单没有任何检验记录时**，接口返回 `code=200` + 全 0 对象，
>    **不是 404**。前端不要写成「查不到就报错」，应展示空态。
>
> 另外 `totalInspectionQuantity` 是各记录 `inspectionQuantity` 之和，
> 与合格数、不合格数之间**不保证**满足 `合格 + 不合格 = 送检`（见上方软校验说明）。

---

## 3. 业务流程

### 3.1 MES 主流程总览

```
        ┌───────────────────────────────────────────────────────┐
        │                    生产计划 ProductionPlan              │
        │                                                       │
  POST 创建 ─▶ draft ─POST approve─▶ approved ─POST start─▶ in_progress
        │      草稿            已批准               进行中        │
        │                                                       │
        │           POST complete（可汇总工单实际产量）             │
        │                      ▼                                │
        │                 completed（终态）                      │
        │                                                       │
        │  PUT {status:"cancelled"} 可从任意非终态 ─▶ cancelled  │
        └───────────────────────────┬───────────────────────────┘
                                    │ planId 关联
                                    ▼
        ┌───────────────────────────────────────────────────────┐
        │                     工单 WorkOrder                     │
        │                                                       │
  POST 创建 ─▶ pending ─release─▶ released ─start─▶ in_progress   │
        │     待排程        已下达          已下达       进行中     │
        │                                    ▲          │       │
        │                                    │       pause      │
        │                                    │          ▼       │
        │                              resume ◀──  paused        │
        │                                    │     已暂停          │
        │                              complete（可从 in_progress 或 paused）
        │                                    ▼                   │
        │                               completed（终态）         │
        │                                                       │
        │  PUT {status:"cancelled"} 可从任意非终态 ─▶ cancelled   │
        └───────────────────────────┬───────────────────────────┘
                                    │ workOrderId 关联
                                    ▼
        ┌───────────────────────────────────────────────────────┐
        │               质量检验 QualityInspection                │
        │                                                       │
  POST 创建 ─▶ pending ─POST complete─▶ pass / fail / rework（终态）│
        │     待检验        登记结论        三种结论（不可回改）    │
        └───────────────────────────────────────────────────────┘
```

**关联关系**：生产计划 `1 — N` 工单（`workOrder.planId`）；工单 `1 — N` 质量检验记录（`inspection.workOrderId`）。
都是**普通外键字段，数据库层面没有外键约束**，靠服务层校验（工单创建时校验 `planId` 存在；
质检记录的 `workOrderId` **不校验**，详见 §6.3）。

### 3.2 生产计划状态机

```mermaid
stateDiagram-v2
    [*] --> draft: POST 创建（默认）
    draft --> approved: POST /{id}/approve\n写入 approverId
    draft --> cancelled: PUT status=cancelled
    approved --> in_progress: POST /{id}/start
    approved --> cancelled: PUT status=cancelled
    in_progress --> completed: POST /{id}/complete\n写入 actualQuantity
    in_progress --> cancelled: PUT status=cancelled
    completed --> [*]
    cancelled --> [*]
```

| 当前状态 | 允许动作 | 接口 | 非法时的提示 |
|---|---|---|---|
| `draft` | 批准 | `POST /{id}/approve?approverId=` | 只能批准草稿状态的生产计划 |
| `draft` | 取消 | `PUT` `{"status":"cancelled"}` | — |
| `approved` | 开始 | `POST /{id}/start` | 只能开始已批准的生产计划 |
| `approved` | 取消 | `PUT` `{"status":"cancelled"}` | — |
| `in_progress` | 完成 | `POST /{id}/complete` | 只能完成进行中的生产计划 |
| `in_progress` | 取消 | `PUT` `{"status":"cancelled"}` | — |
| `completed` | **无** | — | 生产计划已是终态 completed，不能改为 X |
| `cancelled` | **无** | — | 生产计划已是终态 cancelled，不能改为 X |

**关键约束**：

1. **`PUT` 只能用于取消。** 想通过 `PUT /{id}` 提交 `{"status":"approved"}` 推进流程，
   会收到 400「更新接口只支持取消（status=cancelled），改为 approved 请调用对应的操作接口」。
   批准、开始、完成必须调各自的 `POST` 接口。
2. 原因：批准要写 `approverId`，完成要写 `actualQuantity` 和 `actualEndTime`，
   `PUT` 绕过去会让这些字段静默为空，导致后续统计断档。
3. `PUT` 传**与当前相同的** `status` 是允许的（无副作用的 no-op），不会报错。
4. 终态 `completed` / `cancelled` 之后，`PUT` 任何 `status` 都报 400。

### 3.3 工单状态机

```mermaid
stateDiagram-v2
    [*] --> pending: POST 创建（默认）
    pending --> released: POST /{id}/release\n「下达工单」
    released --> in_progress: POST /{id}/start\n写入 actualStartTime
    in_progress --> paused: POST /{id}/pause
    paused --> in_progress: POST /{id}/resume
    in_progress --> completed: POST /{id}/complete\n写入 actualEndTime / 数量
    paused --> completed: POST /{id}/complete
    pending --> cancelled: PUT status=cancelled
    released --> cancelled: PUT status=cancelled
    in_progress --> cancelled: PUT status=cancelled
    paused --> cancelled: PUT status=cancelled
    completed --> [*]
    cancelled --> [*]
```

| 当前状态 | 允许动作 | 接口 | 非法时的提示 |
|---|---|---|---|
| `pending` | 下达 | `POST /{id}/release` | 只能下达待排程的工单 |
| `pending` | 取消 | `PUT` `{"status":"cancelled"}` | — |
| `released` | 开始 | `POST /{id}/start` | 只能开始已下达的工单 |
| `released` | 取消 | `PUT` `{"status":"cancelled"}` | — |
| `in_progress` | 暂停 | `POST /{id}/pause` | 只能暂停进行中的工单 |
| `in_progress` | 完工 | `POST /{id}/complete?actualQuantity=&defectQuantity=` | — |
| `in_progress` | 取消 | `PUT` `{"status":"cancelled"}` | — |
| `paused` | 恢复 | `POST /{id}/resume` | 只能恢复已暂停的工单 |
| `paused` | 完工 | `POST /{id}/complete?...` | — |
| `paused` | 取消 | `PUT` `{"status":"cancelled"}` | — |
| `completed` | **无** | — | 工单已是终态 completed，不能改为 X |
| `cancelled` | **无** | — | 工单已是终态 cancelled，不能改为 X |

**关键约束**：

1. `pending` **不能**直接 `start`，必须先 `release`。这是两道手续：下达 = 派工确认，开始 = 实际开工。
2. `paused` **不能** `pause`，`in_progress` **不能** `resume`，会 400。
3. `completed` / `cancelled` 之后不能再 `release` / `start` / `pause` / `resume` / `complete`，全部 400。
4. **`resume` 不重置 `actualStartTime`**：恢复只在首次 `start` 写开工时刻，暂停再恢复沿用原值，
   这样工时统计（`actualEndTime - actualStartTime`）不会被暂停时间污染。
5. `complete` 的入参校验：
   - `actualQuantity`、`defectQuantity` **必填**，缺失 → 400「请求参数不合法」
   - 任一为负数 → 400「实际产量必须为非负整数」/「不良品数量必须为非负整数」
   - `defectQuantity > actualQuantity` → 400「不良品数量不能大于实际产量」
6. 工单创建时若传了 `planId`，该计划**必须存在**，否则 400「生产计划不存在：{id}」。

### 3.4 质量检验状态机

```mermaid
stateDiagram-v2
    [*] --> pending: POST 创建（强制）
    pending --> pass: POST /{id}/complete\nresult=pass
    pending --> fail: POST /{id}/complete\nresult=fail
    pending --> rework: POST /{id}/complete\nresult=rework
    pass --> [*]
    fail --> [*]
    rework --> [*]
```

| 当前状态 | 允许动作 | 说明 |
|---|---|---|
| `pending` | `PUT` 改任意字段 | 包括 `result`、合格数、不合格数 |
| `pending` | `POST /{id}/complete` | 登记结论，进入终态 |
| `pass` / `fail` / `rework` | `PUT` 改**说明类**字段 | 仅 `defectDescription`、`handlingAdvice`、`inspectorId`、`inspectionDate` 等 |
| `pass` / `fail` / `rework` | `PUT` 改 `result` / 数量 | 400，见下 |
| `pass` / `fail` / `rework` | `POST /{id}/complete` | 400「只能完成待检验的质量检验记录」|

**终态锁定规则**（`requirePendingFor`）：

已登记结论的记录，再 `PUT` 以下字段会返回 400：

- `result`
- `qualifiedQuantity`
- `unqualifiedQuantity`

提示文案：

```
检验结果已登记为 pass，不能再修改检验结果；如需修正请新建检验记录
检验结果已登记为 pass，不能再修改合格/不合格数量；如需修正请新建检验记录
```

> 这是**有意的**：检验结论是质量凭证，事后静默改数字等同于篡改。
> 需要修正就新建一条记录，保留原始记录可追溯。
>
> 前端做法：对已出结论的记录，详情页这三个字段设为**只读**并加说明；
> 「处理建议」「缺陷描述」仍可编辑保存。

**创建时的强制覆盖**：`POST` 传 `result`、`qualifiedQuantity`、`unqualifiedQuantity`
不会生效，后端一律写 `pending / 0 / 0`。前端创建表单不要放这三个字段。

---

## 4. 状态枚举速查表

### 4.1 生产计划 `status`

| 值 | 中文 | 终态 | 可取消 |
|---|---|---|---|
| `draft` | 草稿 | 否 | ✅ |
| `approved` | 已批准 | 否 | ✅ |
| `in_progress` | 进行中 | 否 | ✅ |
| `completed` | 已完成 | **是** | ❌ |
| `cancelled` | 已取消 | **是** | — |

> 非法值（如 `DRAFT` 大写、`done`、拼写错误）→ 400「非法的生产计划状态：xxx」
> **大小写敏感**，必须小写。

### 4.2 工单 `status`

| 值 | 中文 | 终态 | 可取消 |
|---|---|---|---|
| `pending` | 待排程 | 否 | ✅ |
| `released` | 已下达 | 否 | ✅ |
| `in_progress` | 进行中 | 否 | ✅ |
| `paused` | 已暂停 | 否 | ✅ |
| `completed` | 已完成 | **是** | ❌ |
| `cancelled` | 已取消 | **是** | — |

> 非法值 → 400「非法的工单状态：xxx」

### 4.3 质量检验 `result`

| 值 | 中文 | 说明 |
|---|---|---|
| `pending` | 待检验 | 创建时的初始值，**不是**终态 |
| `pass` | 合格 | 终态 |
| `fail` | 不合格 | 终态 |
| `rework` | 需返修 | 终态 |

> 非法值 → 400「非法的检验结果：xxx」
> 数据库 `result` 列默认值已改为 `'pending'`（`schema.sql`）。

### 4.4 请假 `status`

| 值 | 中文 | 终态 | 可审批 |
|---|---|---|---|
| `pending` | 待审批 | 否 | ✅ |
| `approved` | 已批准 | **是** | ❌ |
| `rejected` | 已拒绝 | **是** | ❌ |
| `cancelled` | 已撤销 | **是** | ❌ |

> 非法值 → 400「非法请假状态：xxx」
> 终态后经 `PUT` 改状态 → 400「请假申请已结束，状态不可再变更」
> 非 `pending` 调 `/approve` 或 `/reject` → 400「只能批准/拒绝待审批的请假申请」

> **注意与 MES 的语义差异**：请假状态可以**通过 `PUT` 直接改**（含改成 `approved`），
> 不强制走 `/approve` 接口；而 MES 的生产计划/工单**只能通过 `PUT` 取消**，
> 其它迁移必须走专用接口。两边不一致是历史原因（OA 先做），前端不要互相套。

### 4.5 公告 `type`

| 值 | 中文 |
|---|---|
| `normal` | 普通 |
| `important` | 重要 |
| `urgent` | 紧急 |

> 此枚举**后端不校验**，见 §2.1。

### 4.6 请假 `leaveType`

| 值 | 中文 |
|---|---|
| `sick` | 病假 |
| `personal` | 事假 |
| `vacation` | 休假 |
| `other` | 其他 |

---

## 5. Flowable（工作流）—— 当前不可用

**`/api/flowable/**` 已全部下线，调用返回 HTTP 404。**

原因：工作流模块尚未进入开发，引擎每次启动都会自动建表（`ACT_*` 约 30 张）
并拉起异步执行器，属于空转开销。已在 `llmai-flowable/pom.xml`
移除 `flowable-spring-boot-starter-process` 自动配置，并给相关 Bean 加了开关，
默认关闭。

**前端处理**：菜单里「工作流 / 审批流」入口**先隐藏或置灰**，不要联调。
原 `OA_MES_Flowable_API_Requirement.md` 中的 4 个 Flowable 接口（部署示例流程、启动流程例、
任务列表、完成任务）**当前全部不可用**，不要照着实现。

需要恢复时（后续开发工作流模块），后端把 `application.yml` 的
`llmai.flowable.enabled` 改为 `true` 并加回 starter 依赖即可，接口路径与原文档一致。

---

## 6. 已知问题（前端请规避，勿当需求实现）

以下是核对代码时**确认存在**的缺陷，不是设计意图。修好前前端需绕开。

### 6.1 公告：登录态缺失时会 500 而非 401

`AnnouncementController.create` 第一行是：

```java
Long currentUserId = Long.valueOf(SecurityUtils.getCurrentUserId());
```

`SecurityUtils.getCurrentUserId()` 在「拿不到 JWT」时返回字符串 `"anonymous"`，
于是 `Long.valueOf("anonymous")` 抛 `NumberFormatException`。
该异常没有被专门映射，落进 `GlobalExceptionHandler` 的 `Exception` 兜底，
返回 **`code=500`「服务器内部错误」**。

- 正常情况下 `/api/**` 被 Security 拦住，未登录不会走到这里（返回 401）
- 但若 Security 与 MVC 的过滤链对某些路径（如转发、错误页、特定 CORS 预检）处理不一致，
  或将来有人调整放行规则，就会出现「未登录创建公告 → 500」，**看起来像服务端崩了，实际是未登录**

**前端规避**：公告创建的 500 错误，先检查 `localStorage` 里 token 是否还在、是否过期，
不要一律提示「系统异常，请联系管理员」。

### 6.2 鉴权覆盖不完整

- OA / MES 共 6 个 Controller、46 个接口，`@PreAuthorize` 出现次数为 0，也没有数据归属校验
- 意味着任何登录用户都能：
  - 删掉任意 ID 的公告、考勤记录、请假申请、生产计划、工单、质检记录
  - 批准任意人的请假（`approverId` 由前端传，可伪造）
  - 改任意工单的 `assigneeId`

**前端注意**：`approverId`、`inspectorId`、`plannerId` 这类字段**目前后端信任前端传值**。
前端应从当前登录用户信息里取，不要做成可自由选择的下拉框。

### 6.3 质检记录不校验工单存在

`QualityInspectionService.createQualityInspection` 不检查 `workOrderId` 是否存在，
可以创建指向不存在工单的检验记录，这类记录在按工单汇总时永远查不到。

> 对比：工单创建**会**校验 `planId`（§3.3）。

**前端规避**：质检记录表单的 `workOrderId` 必须从已存在的工单里选，用下拉 + 搜索，不要开自由输入。

### 6.4 业务编码无唯一索引

`plan_code`、`work_order_code`、`inspection_batch_no` **都没有唯一索引**，
服务端也不查重。并发创建可能产生重复编号，列表里出现两条同编号记录。

**前端规避**：不要假设这三者唯一。详情页请用 `id` 做路由参数，不要用编码。

### 6.5 缺失的字段写入

- `ProductionPlanEntity.plannerId` **创建接口不写**（`CreateProductionPlanRequest` 里没有该字段）
- `QualityInspectionEntity.inspectorId` **创建接口不写**（只能通过 `PUT` 传）

如果数据库这两列是 `NOT NULL` 且无默认值，创建会直接 500。
**联调时若创建计划/检验记录报 500，先查这两列约束**。

---

## 7. 前端实现清单

### 7.1 请求封装

```typescript
// 统一响应
interface Result<T> {
  code: number;
  message: string;
  data: T | null;
}

// 分页载荷
interface PageResult<T> {
  records: T[];
  total: number;
  current: number;
  size: number;
  pages: number;
}
```

响应拦截器要点：

1. **先看 HTTP 状态**：`401` 跳登录，`403` 提示无权限（这两个走 HTTP 状态，不是 body.code）
2. **再看 `body.code`**：`200` 取 `data`；非 200 提示 `body.message` 并 reject
3. **`message` 直接展示**：后端文案已是中文且面向用户（如「不良品数量不能大于实际产量」）
4. **分页接口的 `data` 可能为 `null`**（异常时），取值要兜底 `?? { records: [], total: 0 }`

### 7.2 页面-接口对照

| 页面 | 主要接口 |
|---|---|
| 公告列表 | `GET /api/oa/announcements` |
| 公告详情 | `GET /api/oa/announcements/{id}` + `POST /{id}/view` |
| 公告编辑 | `POST` / `PUT /{id}` / `DELETE /{id}` |
| 考勤日历 | `GET /api/oa/attendance`（`userId` + `dateFrom/dateTo`）|
| 今日打卡 | `GET /api/oa/attendance/today/{userId}` + `POST /clock-in` / `/clock-out` |
| 请假列表 | `GET /api/oa/leave-requests` |
| 请假审批 | `POST /{id}/approve` / `POST /{id}/reject` |
| 生产计划看板 | `GET /api/mes/production-plans` |
| 计划审批 | `POST /api/mes/production-plans/{id}/approve?approverId=` |
| 工单排程 | `GET /api/mes/work-orders?planId=` |
| 工单执行 | `POST /work-orders/{id}/release` → `/start` → `/pause` → `/resume` → `/complete` |
| 质检登记 | `GET /api/mes/quality-inspections?workOrderId=` + `POST /{id}/complete` |
| 质量看板 | `GET /api/mes/quality-inspections/summary/{workOrderId}` |

### 7.3 按钮显隐规则（按状态）

**生产计划**：

| 状态 | 批准 | 开始 | 完成 | 取消 | 编辑 |
|---|---|---|---|---|---|
| draft | ✅ | ❌ | ❌ | ✅ | ✅ |
| approved | ❌ | ✅ | ❌ | ✅ | ✅ |
| in_progress | ❌ | ❌ | ✅ | ✅ | ✅ |
| completed | ❌ | ❌ | ❌ | ❌ | 只读 |
| cancelled | ❌ | ❌ | ❌ | ❌ | 只读 |

**工单**：

| 状态 | 下达 | 开始 | 暂停 | 恢复 | 完工 | 取消 | 编辑 |
|---|---|---|---|---|---|---|---|
| pending | ✅ | ❌ | ❌ | ❌ | ❌ | ✅ | ✅ |
| released | ❌ | ✅ | ❌ | ❌ | ❌ | ✅ | ✅ |
| in_progress | ❌ | ❌ | ✅ | ❌ | ✅ | ✅ | ✅ |
| paused | ❌ | ❌ | ❌ | ✅ | ✅ | ✅ | ✅ |
| completed | ❌ | ❌ | ❌ | ❌ | ❌ | ❌ | 只读 |
| cancelled | ❌ | ❌ | ❌ | ❌ | ❌ | ❌ | 只读 |

**质量检验**：

| 状态 | 登记结论 | 编辑说明类字段 | 编辑结论/数量 |
|---|---|---|---|---|
| pending | ✅ | ✅ | ✅ |
| pass / fail / rework | ❌ | ✅ | ❌（只读）|

> 即使前端把按钮藏了，后端一样会 400。**前端隐藏只是体验，不是安全边界**，
> 每次操作仍要处理失败返回。

---

## 8. 联调自检清单

- [ ] 登录后 token 是否放进 `Authorization: Bearer`（不带则全 401）
- [ ] 是否按 `body.code` 判断业务结果（而不是 HTTP 状态）
- [ ] `pageSize` 是否限制在 100 内并在 UI 上如实反馈
- [ ] 列表是否读的 `data.records`
- [ ] 创建接口是否取 `data.id` 后再 `GET` 详情
- [ ] `PUT` 未传的字段是否保持原值、不会被误清空
- [ ] 公告/请假 `PUT` 传 `status` 是否只走预期分支（MES 只允许 `cancelled`）
- [ ] `qualifiedRate` 是否 `* 100` 显示
- [ ] 质检汇总「无记录」是否当空态处理（不是 404）
- [ ] 已出结论的质检记录，结论与数量是否只读
- [ ] 工单「开始」按钮是否只在 `released` 出现（`pending` 要先「下达」）
- [ ] 工作流菜单是否已隐藏
- [ ] 创建公告返回 500 时是否有「登录已失效」的兜底提示
