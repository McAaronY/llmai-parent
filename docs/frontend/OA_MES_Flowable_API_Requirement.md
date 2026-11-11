# OA、MES 和 Flowable 接口前端需求文档

本文档整合了办公自动化（OA）、制造执行系统（MES）和工作流引擎（Flowable）三大模块的所有 RESTful API 接口，为前端开发提供统一的接口规范说明。

所有接口遵循统一的响应格式：
```json
{
  "code": 200,
  "message": "ok",
  "data": { ... }   // 业务数据；失败时为 null
}
```

## 目录
- [OA（办公自动化）接口](#oa办公自动化接口)
  - [公告管理](#公告管理)
  - [考勤管理](#考勤管理)
  - [请假管理](#请假管理)
- [MES（制造执行系统）接口](#mes制造执行系统接口)
  - [生产计划管理](#生产计划管理)
  - [工单管理](#工单管理)
  - [质量检验管理](#质量检验管理)
- [Flowable（工作流引擎）接口](#flowable工作流引擎接口)
  - [流程管理](#流程管理)
  - [任务管理](#任务管理)

---

## OA（办公自动化）接口

### 公告管理
基础路径：`/api/oa/announcements`

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/` | 创建公告 | Body: `AnnouncementDtos.CreateAnnouncementRequest` | `{ "id": Long }` |
| PUT | `/{id}` | 更新公告 | Path: `id` (Long)<br>Body: `AnnouncementDtos.UpdateAnnouncementRequest` | 无数据（仅 message） |
| DELETE | `/{id}` | 删除公告 | Path: `id` (Long) | 无数据（仅 message） |
| GET | `/{id}` | 获取公告详情 | Path: `id` (Long) | `AnnouncementDtos.AnnouncementResponse` |
| GET | `/` | 查询公告列表 | Query:<br>- `page` (int, 默认 1)<br>- `pageSize` (int, 默认 20)<br>- `type` (String, 可选)<br>- `isTop` (Integer, 可选)<br>- `startTimeFrom` (Date, 可选)<br>- `startTimeTo` (Date, 可选) | `common.web.PageResult<AnnouncementDtos.AnnouncementResponse>` |
| POST | `/{id}/view` | 增加公告查看次数 | Path: `id` (Long) | 无数据（仅 message） |

### 考勤管理
基础路径：`/api/oa/attendance`

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/` | 创建考勤记录 | Body: `AttendanceDtos.CreateAttendanceRequest` | `{ "id": Long }` |
| PUT | `/{id}` | 更新考勤记录 | Path: `id` (Long)<br>Body: `AttendanceDtos.UpdateAttendanceRequest` | 无数据（仅 message） |
| DELETE | `/{id}` | 删除考勤记录 | Path: `id` (Long) | 无数据（仅 message） |
| GET | `/{id}` | 获取考勤记录详情 | Path: `id` (Long) | `AttendanceDtos.AttendanceResponse` |
| GET | `/` | 查询考勤记录列表 | Query:<br>- `page` (int, 默认 1)<br>- `pageSize` (int, 默认 20)<br>- `userId` (Long, 可选)<br>- `dateFrom` (Date, 可选)<br>- `dateTo` (Date, 可选) | `common.web.PageResult<AttendanceDtos.AttendanceResponse>` |
| POST | `/clock-in` | 上班打卡 | Query:<br>- `userId` (Long)<br>- `location` (String, 可选) | `{ "id": Long }` |
| POST | `/clock-out` | 下班打卡 | Query:<br>- `userId` (Long)<br>- `location` (String, 可选) | `{ "id": Long }` |
| GET | `/today/{userId}` | 获取今日考勤记录 | Path: `userId` (Long) | `AttendanceDtos.AttendanceResponse`；当天无记录时 `data` 为 `null` |

### 请假管理
基础路径：`/api/oa/leave-requests`

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/` | 创建请假申请 | Body: `LeaveRequestDtos.CreateLeaveRequestRequest` | `{ "id": Long }` |
| PUT | `/{id}` | 更新请假申请 | Path: `id` (Long)<br>Body: `LeaveRequestDtos.UpdateLeaveRequestRequest` | 无数据（仅 message） |
| DELETE | `/{id}` | 删除请假申请 | Path: `id` (Long) | 无数据（仅 message） |
| GET | `/{id}` | 获取请假申请详情 | Path: `id` (Long) | `LeaveRequestDtos.LeaveRequestResponse` |
| GET | `/` | 查询请假申请列表 | Query:<br>- `page` (int, 默认 1)<br>- `pageSize` (int, 默认 20)<br>- `applicantId` (Long, 可选)<br>- `status` (String, 可选)<br>- `startTimeFrom` (Date, 可选)<br>- `startTimeTo` (Date, 可选) | `common.web.PageResult<LeaveRequestDtos.LeaveRequestResponse>` |
| POST | `/{id}/approve` | 批准请假申请 | Path: `id` (Long)<br>Query:<br>- `approverId` (Long)<br>- `comment` (String, 可选) | 无数据（仅 message） |
| POST | `/{id}/reject` | 拒绝请假申请 | Path: `id` (Long)<br>Query:<br>- `approverId` (Long)<br>- `comment` (String, 可选) | 无数据（仅 message） |

**状态约定**

| 状态 | 含义 | 是否终态 |
|------|------|----------|
| `pending` | 待审批，创建后的初始值 | 否 |
| `approved` | 已批准 | 是 |
| `rejected` | 已拒绝 | 是 |
| `cancelled` | 已撤销 | 是 |

- 只有 `pending` 可以调用 `/approve` 或 `/reject`，否则返回 `code=400`。
- 终态不可再改回其他状态；通过 `PUT /{id}` 提交的 `status` 会校验，非法值返回 `code=400`。
- 前端如需「撤销」入口，向 `PUT /{id}` 提交 `status=cancelled`。

---

## MES（制造执行系统）接口

### 生产计划管理
基础路径：`/api/mes/production-plans`

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/` | 创建生产计划 | Body: `ProductionPlanDtos.CreateProductionPlanRequest` | `{ "id": Long }` |
| PUT | `/{id}` | 更新生产计划 | Path: `id` (Long)<>Body: `ProductionPlanDtos.UpdateProductionPlanRequest` | 无数据（仅 message） |
| DELETE | `/{id}` | 删除生产计划 | Path: `id` (Long) | 无数据（仅 message） |
| GET | `/{id}` | 获取生产计划详情 | Path: `id` (Long) | `ProductionPlanDtos.ProductionPlanResponse` |
| GET | `/` | 查询生产计划列表 | Query:<br>- `page` (int, 默认 1)<br>- `pageSize` (int, 默认 20)<br>- `status` (String, 可选)<br>- `startDateFrom` (Date, 可选)<br>- `startDateTo` (Date, 可选)<br>- `productId` (String, 可选) | `common.web.PageResult<ProductionPlanDtos.ProductionPlanResponse>` |
| POST | `/{id}/approve` | 批准生产计划 | Path: `id` (Long)<br>Query: `approverId` (Long) | 无数据（仅 message） |
| POST | `/{id}/start` | 开始执行生产计划 | Path: `id` (Long) | 无数据（仅 message） |
| POST | `/{id}/complete` | 完成生产计划 | Path: `id` (Long)<br>Query: `actualQuantity` (Integer) | 无数据（仅 message） |

### 工单管理
基础路径：`/api/mes/work-orders`

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/` | 创建工单 | Body: `WorkOrderDtos.CreateWorkOrderRequest` | `{ "id": Long }` |
| PUT | `/{id}` | 更新工单 | Path: `id` (Long)<br>Body: `WorkOrderDtos.UpdateWorkOrderRequest` | 无数据（仅 message） |
| DELETE | `/{id}` | 删除工单 | Path: `id` (Long) | 无数据（仅 message） |
| GET | `/{id}` | 获取工单详情 | Path: `id` (Long) | `WorkOrderDtos.WorkOrderResponse` |
| GET | `/` | 查询工单列表 | Query:<br>- `page` (int, 默认 1)<br>- `pageSize` (int, 默认 20)<br>- `planId` (Long, 可选)<br>- `status` (String, 可选)<br>- `workCenter` (String, 可选)<br>- `assigneeId` (Long, 可选)<br>- `plannedStartTimeFrom` (Date, 可选)<br>- `plannedStartTimeTo` (Date, 可选) | `common.web.PageResult<WorkOrderDtos.WorkOrderResponse>` |
| POST | `/{id}/release` | 下达工单 | Path: `id` (Long) | 无数据（仅 message） |
| POST | `/{id}/start` | 开始执行工单 | Path: `id` (Long) | 无数据（仅 message） |
| POST | `/{id}/pause` | 暂停工单 | Path: `id` (Long) | 无数据（仅 message） |
| POST | `/{id}/resume` | 恢复工单（paused → in_progress） | Path: `id` (Long) | 无数据（仅 message） |
| POST | `/{id}/complete` | 完成工单 | Path: `id` (Long)<br>Query:<br>- `actualQuantity` (Integer)<br>- `defectQuantity` (Integer) | 无数据（仅 message） |

### 质量检验管理
基础路径：`/api/mes/quality-inspections`

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/` | 创建质量检验记录 | Body: `QualityInspectionDtos.CreateQualityInspectionRequest` | `{ "id": Long }` |
| PUT | `/{id}` | 更新质量检验记录 | Path: `id` (Long)<br>Body: `QualityInspectionDtos.UpdateQualityInspectionRequest` | 无数据（仅 message） |
| DELETE | `/{id}` | 删除质量检验记录 | Path: `id` (Long) | 无数据（仅 message） |
| GET | `/{id}` | 获取质量检验记录详情 | Path: `id` (Long) | `QualityInspectionDtos.QualityInspectionResponse` |
| GET | `/` | 查询质量检验记录列表 | Query:<br>- `page` (int, 默认 1)<br>- `pageSize` (int, 默认 20)<br>- `workOrderId` (Long, 可选)<br>- `result` (String, 可选)<br>- `inspectionDateFrom` (Date, 可选)<br>- `inspectionDateTo` (Date, 可选) | `common.web.PageResult<QualityInspectionDtos.QualityInspectionResponse>` |
| POST | `/{id}/complete` | 完成质量检验 | Path: `id` (Long)<br>Query:<br>- `qualifiedQuantity` (Integer)<br>- `unqualifiedQuantity` (Integer)<br>- `result` (String)<br>- `defectDescription` (String, 可选)<br>- `handlingAdvice` (String, 可选) | 无数据（仅 message） |
| GET | `/summary/{workOrderId}` | 获取工单质量检验汇总 | Path: `workOrderId` (Long) | `QualityInspectionDtos.QualitySummaryResponse` |

---

## Flowable（工作流引擎）接口

基础路径：`/api/flowable`

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/deploy-demo` | 部署示例流程（硬编码简单 BPMN） | 无 | `Deployment` 对象 |
| POST | `/start/{processKey}` | 启动流程实例 | Path: `processKey` (String) | `ProcessInstance` 对象 |
| GET | `/tasks` | 获取任务列表 | Query: `assignee` (String) | `List<Task>` |
| POST | `/complete/{taskId}` | 完成任务 | Path: `taskId` (String) | 无数据（仅 message） |

---

## 响应格式说明

所有接口统一返回以下格式：
```json
{
  "code": 200,           // 业务状态码：200=成功；4xx=业务错误；5xx=系统错误
  "message": "ok",       // 人类可读提示
  "data": { ... }        // 业务数据，失败时为 null
}
```

错误响应示例：
```json
{
  "code": 400,
  "message": "参数不合法",
  "data": null
}
```

## 前端集成建议

1. **统一请求封装**：建议封装一个请求工具函数，自动处理统一响应格式
2. **错误处理**：根据 `code` 字段判断业务成功或失败，非 200 码均视为业务错误
3. **数据获取**：成功响应的业务数据均位于 `data` 字段中
4. **分页接口**：所有分页查询均返回 `PageResult` 类型，包含 `records`（列表数据）和 `total`（总条数）等字段
5. **日期格式**：后端使用 `java.util.Date`，前端建议统一使用 ISO 8601 格式（如 "2023-01-01T10:00:00Z"）
6. **枚举状态**：某些接口涉及状态字段（如 `status`、`result` 等），建议前端定义对应的枚举类型以提升代码可读性

## 数据传输对象（DTO）说明

虽然本文档未列出具体的 DTO 字段定义，但前端开发时需要注意：

1. **创建/更新请求 Body**：对应各模块下的 `*.dtos.*Create*Request` 和 `*.dtos.*Update*Request` 类
2. **响应数据**：对应各模块下的 `*.dtos.*Response` 类或分页结果 `*.dtos.PageResult<*.dtos.Response>`
3. **关键字段**：通常包括 id、名称、状态、时间戳、操作人等通用字段
4. **验证规则**：后端通过 `@Valid` 进行参数验证，前端也应实现对应的客户端验证以提升用户体验

> 注意：具体 DTO 字段定义请参考后端源码中的对应 DTO 类，或通过接口实际响应进行逆向推断。