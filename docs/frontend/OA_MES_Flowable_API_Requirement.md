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

> 总开关：`llmai.flowable.enabled`（默认关闭）。关闭时以下接口均 404/403，前端需容错。
> 节点标识约定：`nodeKey = processDefinitionKey:activityId`（如 `leaveRequest:approve`），
> 路径中含冒号，前端拼接 URL 时注意不要对冒号做 percent-encoding 以外的额外处理。

### 部署与查询

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/deploy` | 部署流程（JSON，来自流程编辑器） | Body: `DeployRequest`（`xml` 必填；`processKey`/`processName` 可选，缺省取 XML 内第一个流程） | `DeployResponse`（`id`/`name`） |
| POST | `/deploy`（multipart） | 部署流程（文件上传） | `file`（.bpmn/.xml）+ 可选 `processKey`/`processName` | `DeployResponse` |
| GET | `/process-definitions` | 流程定义列表（每 key 最新） | 无 | `List<ProcessDefinitionResponse>`（`id`/`key`/`name`/`version`/`deploymentId`） |
| GET | `/process-definitions/{definitionId}/diagram` | 流程定义图 | Path | `DiagramResponse`（`xml` + `activeActivityIds=[]`） |
| GET | `/process-instances/{instanceId}/diagram` | 流程实例图（高亮当前节点） | Path | `DiagramResponse`（`xml` + `activeActivityIds`） |
| DELETE | `/process-definitions/{definitionId}` | 删除流程定义版本 | Path | `DeleteDefinitionResponse`（`definitionId`/`deploymentId`/`processKey`/`deleted`） |
| DELETE | `/deployments/{deploymentId}` | 删除整个部署（含全部版本） | Path | `DeleteDeploymentResponse`（`deploymentId`/`name`/`deletedDefinitionCount`/`deleted`） |

> **流程名称**：`deploy` 传入的 `processName` 会在部署时写入 BPMN 的 `<process name>`，
> 因此 `GET /process-definitions` 返回的 `name` 即为该名称（不再为 null）。

> **删除保护**：待删定义/部署下存在运行中实例时返回 `code=400`，需先终止实例再删，
> 避免静默杀死业务实例或断开实例与定义的关联。

> 流程图接口返回 BPMN XML（`data.xml`），前端用现有 bpmn-js 只读查看器渲染；
> 实例模式下 `activeActivityIds` 用于高亮当前活动节点。

### 流程实例

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/start` | 启动流程（可带变量） | Body: `StartProcessRequest`（`processKey` 必填；`businessKey`/`variables` 可选） | `ProcessInstanceResponse` |
| POST | `/start/{processKey}` | 启动流程（兼容旧接口，无变量） | Path | `ProcessInstance` |
| GET | `/process-instances/{instanceId}` | 实例状态（含已结束） | Path | `ProcessInstanceResponse`（`finished`/`activityIds`/`activityNames`） |
| POST | `/process-instances/{instanceId}/terminate` | **终止流程实例** | Path + Body: `TerminateRequest`（`reason` 可选） | `TerminateResponse`（`processInstanceId`/`reason`/`finished`） |
| POST | `/process-instances/{instanceId}/move` | **节点自由跳转** | Path + Body: `MoveRequest` | `MoveResponse` |
| POST | `/process-instances/{instanceId}/receive` | **触发接收任务**（receiveTask） | Path + Body: `ReceiveTriggerRequest`（可空） | `ReceiveTriggerResponse` |
| GET | `/process-instances/{instanceId}/adhoc/activities` | **特设子流程可执行活动** | Path | `AdhocActivitiesResponse` |
| POST | `/process-instances/{instanceId}/adhoc/execute` | **执行特设子流程内活动** | Path + Body: `AdhocExecuteRequest`（`activityId` 必填） | `AdhocOperationResponse` |
| POST | `/process-instances/{instanceId}/adhoc/complete` | **完成特设子流程** | Path | `AdhocOperationResponse` |

**终止权限**：流程发起人或 `admin`；终止为引擎级删除（历史记录保留）。
实例已结束时返回 `code=404`。

**跳转请求 `MoveRequest`**：
```json
{
  "sourceActivityId": "approve",   // 可选，源节点；缺省取当前活动节点，多节点时必须指定
  "targetActivityId": "hr",        // 必填，目标节点 activityId
  "comment": "特殊审批，跳过主管"   // 可选，记入引擎评论
}
```

**接收任务（receiveTask）触发**：`receiveTask` 是 BPMN 的「等待型」节点，流程进入后原地暂停，
不会生成任务，必须由外部显式触发才继续。调用 `/receive` 会一次性触发该实例下**所有**等待中的
receiveTask，并可选写入流程变量：

```json
{
  "variables": { "signalApproved": true },  // 可选，触发时写入流程变量
  "comment": "外部信号到达"                  // 可选，仅审计日志
}
```

响应 ` ReceiveTriggerResponse`：`processInstanceId` / `triggeredActivityIds`（被触发的节点） /
`processFinished`（触发后是否结束）/ `activeActivityIds`。
实例当前没有等待中的 receiveTask 时返回 `code=400`，实例不存在或已结束返回 `code=404`。

**特设子流程（adHocSubProcess）**：与普通子流程不同，内部节点之间没有顺序流，进入子流程后
**不会自动生成任务**，必须由业务人显式选择执行哪个内部活动，全部处理完后还要显式「完成子流程」。
前端交互建议：

1. `GET /adhoc/activities` 拉取可选活动（`activities[].activityId/activityName/activityType`）；
2. 用户选择后 `POST /adhoc/execute`（`{"activityId":"adhocB"}`），引擎会生成对应任务，
   之后照常走任务查询与审批接口；
3. 子流程内活动全部处理完后 `POST /adhoc/complete` 让流程继续往下走。

约束：子流程内**还有未处理完的活动时**调用 `/adhoc/complete` 返回 `code=400`
（提示含未完成节点 ID 列表）；活动 ID 不在可执行列表返回 `code=400`；
实例不在特设子流程中返回 `code=400`。

### 知会 / 抄送

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/process-instances/{instanceId}/cc` | 发起抄送（不传 `taskId` 为流程级，传则为任务级） | Path + Body: `CcRequest`（`receiverIds` 必填，`taskId`/`content` 可选） | `CcCreateResponse`（`created`/`skipped`） |
| GET | `/process-instances/{instanceId}/cc-records` | 某实例的全部抄送记录 | Path | `List<CcRecordResponse>` |
| GET | `/cc-records` | 我的抄送（分页，只看接收人为自己的） | Query: `page`/`pageSize`/`readStatus`（可选） | `Page<CcRecordResponse>` |
| POST | `/cc-records/{id}/read` | 标记抄送已读 | Path | `CcRecordResponse` |

**幂等**：同一实例 + 同一任务 + 同一接收人重复抄送不会重复插入，返回值里
`created` 只含新建记录，`skipped` 为因已存在跳过的接收人数。
流程级抄送（`taskId` 为空）尤其依赖该代码层去重：MySQL 唯一索引不约束 NULL。

**权限**：`POST /cc-records/{id}/read` 只能标记发给自己的记录，否则 `code=403`。

### 任务

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/tasks` | 任务列表（多条件 AND 过滤） | Query: `assignee`/`candidateUser`/`candidateGroup`/`processInstanceId`/`processDefinitionKey`（均可选，全空查全部） | `List<Task>` |
| GET | `/tasks/{taskId}` | 任务详情 | Path | `TaskDetailResponse`（任务字段 + `nodeConfig` + `variables`） |
| POST | `/complete/{taskId}` | 完成任务（兼容旧接口） | Path | 无数据 |
| POST | `/tasks/{taskId}/approval` | **审批（通过/退回）** | Path + Body: `ApprovalRequest` | `ApprovalResponse` |
| POST | `/tasks/{taskId}/assist` | **添加协办人**（协办人获得办理权，原办理人保留） | Path + Body: `AssistRequest`（`userIds` 必填，上限 20） | `AssistResponse`（`taskId`/`assistUserIds`） |
| POST | `/tasks/{taskId}/transfer` | **转办**（原办理人失去办理权） | Path + Body: `TransferRequest`（`targetUserId` 必填） | `TransferResponse`（`taskId`/`fromUserId`/`toUserId`） |

> **多用户任务查询**：多角色矩阵测试时按 `candidateGroup`/`candidateUser` 过滤候选任务，
> 按 `processInstanceId` 收敛到单个实例，避免翻全表；多条件同时传入时按 AND 组合。

**审批请求 `ApprovalRequest`**：
```json
{
  "action": "approve",            // approve 通过 / reject 退回
  "comment": "同意，按计划执行",  // 可选，审批意见（记入引擎评论）
  "targetActivityId": "apply",    // 可选，退回跳转目标节点；缺省用节点配置 rejectTarget
  "variables": { "dayCount": 3 }  // 可选，审批时追加/覆盖的流程变量（节点内容）
}
```

**审批响应 `ApprovalResponse`**：`taskId`/`action`/`comment`/`processFinished`（流程是否已结束）/`activeActivityIds`（审批后当前节点，可用于前端刷新高亮）。

**退回语义（两种写法均支持）**：
1. 指定目标节点（请求 `targetActivityId` 或节点配置 `rejectTarget`）→ 引擎直接跳转到该节点，重新创建该节点任务；
2. 无目标 → 完成任务并写变量 `approved=false`，由 BPMN 条件分支（如 `${approved == false}`）决定走向。

通过时流程变量 `approved=true`；两种动作都会写 `approvedBy`（用户ID）、`approvedAt`（时间）。

### 节点配置（角色/用户/事件/退回目标/动态变量名）

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/node-configs/{nodeKey}` | 保存节点配置（upsert） | Path: `nodeKey` + Body: `NodeConfigRequest` | `NodeConfigResponse` |
| GET | `/node-configs/{nodeKey}` | 查询节点配置（未配置返回 data=null） | Path | `NodeConfigResponse` |
| DELETE | `/node-configs/{nodeKey}` | 删除节点配置 | Path | 无数据 |
| GET | `/node-configs?processDefinitionKey=xxx` | 某流程下全部节点配置 | Query | `List<NodeConfigResponse>` |

**节点配置请求 `NodeConfigRequest`**：
```json
{
  "roles": "admin,manager",      // 角色编码，逗号分隔（对应 RBAC 角色）
  "users": "1,2",                // 用户ID，逗号分隔；角色与用户任一命中即可处理任务
  "eventStart": 1,                // 记录节点开始事件：1 是 0 否
  "eventResult": 1,               // 记录节点结果事件（完成/取消）：1 是 0 否
  "rejectTarget": "apply",       // 审批退回跳转目标节点 activityId（可选）

  "multiInstanceAssignees": "1,2,3",      // 会签人用户ID，逗号分隔（旧的固定名单写法，仍兼容）

  "assigneeVariable": "approverId",      // 动态办理人：从哪个流程变量取办理人（可选，空则用 roles/users）
  "resultVariable": "myResult",          // 审批结果写入哪个流程变量（可选，空则用 approved）
  "approverVariable": "myApprover"       // 审批人写入哪个流程变量（可选，空则用 approvedBy）
}
```

**动态办理人 `assigneeVariable`**：适配「办理人运行时才知道」的场景（如申请人的部门负责人）。
节点只声明去哪个变量取，由业务在发起流程时把算好的人写进同名变量；
任务创建时引擎按变量自动指派，任务已有静态 `flowable:assignee` 时不覆盖。

**审批结果/审批人变量名**：流程是前端画出来的，不同流程对这两个变量的命名可能不同。
配置后，审批动作会写入你指定的变量名，BPMN 网关条件写 `${myResult == true}` 即可。
未配置则用平台默认名 `approved` / `approvedBy`。

**清空即生效**：请求中把字段传 `null` 保存，会真正清空库中旧值（不会被忽略）。

**会签实现方式（已调整）**：会签是**流程图结构**，必须在画布节点的「多实例」属性里配置，
不再是节点配置表的字段。节点配置只负责「会签人是谁」。

| 内容 | 在哪配 | 改动是否需重新部署 |
|------|--------|--------------------|
| 并行/串行、完成条件、集合变量、元素变量 | 流程图节点属性面板 | 需要（引擎解析时固化） |
| 会签人具体是谁（部门/角色/用户范围） | 节点配置接口 | 不需要 |

画布上需要配置的多实例属性：

- `isSequential`：并行 / 串行；
- `completionCondition`：`${nrOfCompletedInstances == nrOfInstances}` 全部通过，
  或按比例 `${nrOfCompletedInstances * 100 / nrOfInstances >= N}`；
- `flowable:collection`：会签人列表变量名，如 `${assigneeList}`（平台发起时把解析出的人员写入该变量）；
- `flowable:elementVariable`：循环变量名，默认 `assignee`；
- **任务 `flowable:assignee` 必须写成 `${assignee}`**（即 `${元素变量名}`）。
  漏写时平台部署会自动补成 `${元素变量名}` 并打 INFO 日志，落库的是补全后的 XML。

发起流程时，平台按 BPMN 里声明的 `flowable:collection` 变量名写入会签人列表，
优先级为会签人范围 `countersign*` → 候选人范围 `candidate*` → 旧字段 `multiInstanceAssignees`。

会签节点的子任务**不走范围取第一个候选**的指派逻辑：每个子任务的办理人由引擎按
`collection` + `elementVariable` 分配，确保每个会签人各得一个任务。

- **不支持的 `any`（任一通过）**：原生完成条件只看已办数量、看不到每票结论，
  提供该选项会给出语义错误的能力，请用「全部通过」或「按比例通过」。

**生效时机**：保存配置后，**新创建**的任务自动获得 `candidateGroups`/`candidateUsers`
（已存在的任务不追溯）；事件开关对**新发生**的节点事件生效，
这两类修改**无需重新部署流程**。

但**会签结构（并行/串行、完成条件、集合变量）例外**：它属于流程图，
必须改画布并**重新部署流程**才对新建实例生效（已在跑的实例不受影响）；
**会签人范围**属于节点配置，改完即时对新建任务生效，无需重新部署。

### 办理人选项（多选下拉数据源）

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/assignee-options` | 办理人三合一下拉数据 | 无 | `AssigneeOptionsResponse` |

**响应结构**：
```json
{
  "departments": [{"value": "5", "label": "技术部"}],
  "roles": [{"value": "ceo", "label": "CEO"}],
  "users": [{"value": "2", "label": "test"}]
}
```

**前端用法**：配审批人/会签人时用一个支持多选的下拉，按 `departments` / `roles` / `users`
分组展示，选中的值分别写回节点的 `candidate*` / `countersign*` 字段。**不再让用户手填 ID。**

**数据范围约定**：
- `departments` 只返回启用状态的部门（不分页，一次给全）；
- `roles` 返回全部角色；
- `users` **最多 500 条**（按 ID 升序取启用的前 500 个）。当前用户量在 500 以内，覆盖全部；
  超过 500 时后端需要补搜索式接口，届时前端再改为远程搜索下拉。

### 节点办理人范围（部门/角色/用户）

审批人、会签人各有一套范围，**均支持多选**，三类可以混合配置：

```json
{
  "candidateDepartments": "5,6",     // 审批人-部门：部门内所有人可审
  "candidateRoles": "admin,ceo",     // 审批人-角色：角色内所有人可审
  "candidateUsers": "3,7",           // 审批人-用户：仅指定人可审

  "countersignDepartments": "5",     // 会签人-部门
  "countersignRoles": "hr",          // 会签人-角色
  "countersignUsers": "1,2"          // 会签人-用户
}
```

**语义**：
- 范围是「准入白名单」，运行时按当前办理人反查其部门/角色判断能否办理；
- 三档取**并集**，同一人被多档命中时只算最高档：**角色 > 部门 > 人**；
- 部门范围**只含本部门**，不递归下级部门。

**生效优先级**（节点任务创建时依次判断）：
```
范围规格(candidate*) > 办理人变量(assigneeVariable) > BPMN 静态 assignee > 管理员兜底
```

**兜底规则**：配了范围但解析不出任何人（部门被清空、角色无人、ID 配错）时，
任务指派给系统管理员（`users.role='admin'` 最小 ID），**不会卡死流程**。后续行为由配置开关决定：

| `llmai.flowable.fallback-auto-approve` | 行为 | 日志级别 |
|---|---|---|
| `false`（**默认，生产必须**） | 任务转交管理员，**等待人工审批** | ERROR |
| `true`（**仅测试环境**） | 管理员身份**自动审核通过**，流程继续 | WARN |

> ⚠️ 打开 `true` 后，配置错误的节点会静默过审、审批记录显示已完成但实际无人审核。
> 仅用于新建流程试跑，**生产部署不得开启**，否则审批流形同虚设。

> 未配置任何范围时**不会**触发兜底，会依次回退到 `assigneeVariable` 与 BPMN 静态办理人。

**前端建议**：发起流程前调 `GET /node-configs/{nodeKey}/assignees`，
`fallback=true` 时提示用户"该节点未配置到有效办理人"，从源头避免走到兜底。

### 解析节点办理人（查看实际可办人）

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/node-configs/{nodeKey}/assignees` | 把部门/角色展开成具体人员 | Path | `NodeAssigneeResponse` |

**响应**：
```json
{
  "processDefinitionKey": "leaveRequest",
  "activityId": "approve",
  "candidates": [
    {"userId": 12, "userName": "t_ceo", "source": "ROLE", "sourceKey": "ceo"},
    {"userId": 2, "userName": "test", "source": "DEPARTMENT", "sourceKey": "5"}
  ],
  "countersigners": [],
  "fallback": false
}
```

- `source`：`ROLE` / `DEPARTMENT` / `USER`，前端可据此分组展示"为什么他能审"；
- `fallback=true` 表示该节点范围解析不出人，运行时会转交系统管理员（是否自动通过见上文开关）；
- **会签人回退**：`countersigners` 为空时，运行时按 `candidates`（审批人候选池）作为会签人，
  因为会签人本质也是流程参与者，配置端通常只配一套名单。

### 流程进度（整合查询）

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/process-instances/{instanceId}/progress` | 流程进度（当前节点 + 待办 + 轨迹） | Path | `ProcessProgressResponse` |

**为什么整合**：原来前端画进度条要拼「实例详情 + 任务列表 + 节点事件」三四个接口再自行关联；
本接口一次返回全量，运行中与已结束实例结构一致。

**响应 `ProcessProgressResponse`**：
```json
{
  "processInstanceId": "35001",
  "processDefinitionKey": "leaveRequest",
  "businessKey": "4",
  "finished": true,          // 流程是否已结束
  "cancelled": false,        // 是否因终止/删除而结束
  "startTime": "2026-12-06T06:28:00.000Z",
  "endTime": "2026-12-06T06:30:00.000Z",
  "currentNodes": [],        // 已完成实例为空数组
  "currentTasks": [],        // 已完成实例为空数组
  "trace": [
    {
      "activityId": "apply",
      "activityName": "提交申请",
      "activityType": "userTask",
      "assignee": "2",
      "assigneeName": "test",
      "state": "completed",   // completed 已完成 / active 进行中 / cancelled 已取消
      "startTime": "2026-12-06T06:28:00.000Z",
      "endTime": "2026-12-06T06:28:30.000Z",
      "durationInMillis": 30000,
      "comment": "同意，做好交接"   // 该节点的审批意见，无则 null
    }
  ]
}
```

**说明**：
- `trace` 覆盖**全部**节点（含网关、连线），前端做进度条时按 `activityType` 过滤
  `userTask` 即可，`state` 决定节点显示为「已完成 / 进行中 / 未到达」；
- `currentNodes` / `currentTasks` 只对运行中实例有值；
- `assigneeName` 需要后端具备用户解析能力，未提供时返回 `null`，请前端做空值兜底（显示 ID）。

### 流程业务绑定（流程 ↔ 业务单据）

用于记录「哪条流程对应哪种业务单据、单据 ID 从哪个变量取」。**流程由前端可视化新建，
变量名无法写死在代码里**，因此这层映射必须存库。

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| POST | `/process-bindings` | 新建/更新绑定（按流程 key upsert） | Body: `SaveProcessBindingRequest` | `ProcessBindingResponse` |
| GET | `/process-bindings/{processDefinitionKey}` | 查绑定（未绑定返回 data=null） | Path | `ProcessBindingResponse` |
| GET | `/process-bindings` | 全部绑定 | 无 | `List<ProcessBindingResponse>` |
| DELETE | `/process-bindings/{processDefinitionKey}` | 删除绑定 | Path | 无数据 |
| PUT | `/process-bindings/{processDefinitionKey}/status?status=1` | 启用/停用 | Query | `ProcessBindingResponse` |

**请求 `SaveProcessBindingRequest`**：
```json
{
  "processDefinitionKey": "leaveRequest",  // 流程定义 KEY（不是定义ID，定义有多个版本）
  "request": {
    "businessType": "oa_leave",            // 业务类型编码，小写字母开头、可含数字下划线
    "businessIdVariable": "leaveRequestId",// 单据ID所在流程变量名；留空则取流程实例 businessKey
    "remark": "请假流程"
  }
}
```

**绑定规则**：
- 必须绑**流程定义 KEY**，不能绑定义 ID（流程重新部署会生成新版本 ID）；
- 一条流程 KEY 只能绑一个业务类型；一个业务类型可对应多条流程；
- 流程结束（完成/终止/删除）时，平台按绑定的业务类型分发到对应业务处理器回写业务表；
- 未绑定的流程视为通用流程，结束后不回写任何业务表。

### 节点事件（开始/结果 + 节点内容）

| 方法 | 路径 | 描述 | 请求参数 | 响应数据 |
|------|------|------|----------|----------|
| GET | `/process-instances/{instanceId}/node-events` | 实例的节点事件列表（按发生顺序） | Path | `List<NodeEventResponse>` |
| GET | `/node-events/{id}` | 单条节点事件 | Path: `id` (Long) | `NodeEventResponse` |

**节点事件 `NodeEventResponse`**：
```json
{
  "id": 1,
  "processInstanceId": "pi-xxx",
  "processDefinitionKey": "leaveRequest",
  "activityId": "approve",
  "activityName": "主管审批",
  "eventType": "start",          // start 开始 / complete 完成 / cancel 取消
  "nodeContext": "{\"days\":3,\"reason\":\"病假\"}",  // 节点内容：事件时刻流程变量 JSON 快照
  "occurredAt": "2026-11-29T10:00:00"
}
```

> `nodeContext` 是 JSON 字符串，前端 `JSON.parse` 后展示/编辑；事件只记录
> 开启了 `eventStart`/`eventResult` 的 userTask 节点。

### BPMN 元素能力与限制（服务端实测结论）

| 元素 | 平台支持情况 | 说明 |
|------|--------------|------|
| `userTask` 用户任务 | ✅ 完整 | 审批/退回/会签/转办/协办/加签知会 |
| `serviceTask` 服务任务 | ✅ 完整 | 用 `flowable:delegateExpression="${flowableServiceTaskDelegate}"` + 流程变量 `taskType=log/script` 执行；`script` 走 Groovy |
| `scriptTask` 脚本任务 | ⚠️ 有限 | 引擎自带 JUEL 引擎对流程变量求值受限，**推荐改用上面的 `serviceTask`** |
| `manualTask` 人工任务 | ✅ 原生 | 引擎直接通过（表示线下纸单动作），无需配置 |
| `receiveTask` 接收任务 | ✅ 完整 | 由 `POST /process-instances/{id}/receive` 触发 |
| `adHocSubProcess` 特设子流程 | ✅ 完整 | 用 `/adhoc/*` 三个接口选择活动与完成子流程 |
| `sendTask` 发送任务 | ⚠️ 受引擎限制 | Flowable 6.8 只认 `flowable:type="mail/mule/camel/dmn"` 或 webservice `operation`，**不支持 `delegateExpression`**；需要发通知请用 `serviceTask` |
| `businessRuleTask` 规则任务 | ⚠️ 受引擎限制 | 原生行为强依赖 Drools `KieBase`，本项目未引入 Drools；需要规则计算请用 `serviceTask`（`taskType=script`） |

**结论**：凡是要「执行一段服务端逻辑」的场景，统一用
`serviceTask + delegateExpression="${flowableServiceTaskDelegate}"`，通过流程变量传参，
不要用 `sendTask` / `businessRuleTask` / 原生 `scriptTask`。

### 前端建议改造点（对应本次后端能力）

1. **事件面板升级为「节点配置」**：现面板只绑 timer/message/signal/error 事件定义（BPMN 层）；
   新增 tab 或区块走 `POST /node-configs/{nodeKey}` 配置 start/result 事件、角色、用户、退回目标。
   `nodeKey` 由选中节点的 `processKey + ':' + element.id` 拼出（processKey 即编辑器顶部的流程 Key）。
2. **任务表格「完成」按钮改「审批」**：弹层提供 通过/退回 + 意见输入；退回可选目标节点
   （节点下拉来源：流程图 XML 解析出的 userTask 列表）。调 `POST /tasks/{taskId}/approval`。
3. **流程图实例模式高亮**：`diagram` 接口已返回 `activeActivityIds`，在 bpmn-js 上用
   `elementRegistry` 给对应节点加 class（如 `highlight`）即可。
4. **节点事件展示**：实例详情抽屉里调 `GET /process-instances/{id}/node-events`，
   时间线展示 start/complete/cancel，`nodeContext` 展开为变量表。
5. **任务可见性**：任务列表 `assignee` 不传返回全部任务（管理视角）；
   「我的待办」需前端按登录用户过滤（`assignee == 当前用户` 或候选命中，后端无单独 my-tasks 接口，
   如需可后续补）。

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