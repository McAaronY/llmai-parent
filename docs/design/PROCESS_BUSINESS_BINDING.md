# 流程与业务绑定设计（需求定稿，待开发）

> 状态：**需求已定稿，未开始开发**
> 更新时间：2026-12-06
> 适用模块：`llmai-flowable`（流程引擎）、app 层（业务编排）

---

## 一、背景与目标

流程由前端可视化新建并部署，数据库里只有流程定义（`ACT_RE_*`），
**代码无法预知某条流程属于哪个业务、结果该回写到哪张表**。

因此需要在平台侧建立「流程 ↔ 业务」的绑定关系，让流程结束后能自动回写业务单据，
并且**新增业务流程时不需要修改监听器和分发代码**。

同时，现有节点级配置 `flowable_node_configs` 能表达“某节点由哪些角色/用户办理”，
但**无法表达“运行时才知道办理人”**（如“申请人的部门负责人”），此为本轮要补齐的短板。

---

## 二、已确认的结论

| 编号 | 结论 |
|------|------|
| C1 | 需要一个「流程 ↔ 业务」绑定表 `flowable_process_bindings` |
| C2 | 保留并使用节点级配置表 `flowable_node_configs`（不合并、不替代） |
| C3 | 审批动作只发生在 `userTask`（用户任务）上；`serviceTask` 等不参与人工审批 |
| C4 | 审批结果（approved / 审批人 / 审批时间 / 审批意见）由**平台审批动作**写入流程变量，属于平台契约，**不在绑定表里配置变量名** |
| C5 | 业务单据最终状态由**流程结束回调**统一回写（此前的 4b 方案） |
| C6 | 一个业务类型可以对应**多条流程**（如普通离职、高管离职），用不同 `process_definition_key` 区分 |
| C7 | 绑定关系需要提供管理接口（增 / 查 / 列表 / 改 / 删 / 启停），不能只靠手工插库 |
| C8 | 同一业务的多步骤差异用**一套流程 + 排他网关分支**（Q1 选 S2），按流程变量决定走哪条分支 |

---

## 三、问题与确认结论

### Q1. 同一业务、不同步骤的流程如何落地

例如：不同员工的离职流程步骤不一样。可选方案：

| 方案 | 做法 | 优点 | 缺点 |
|------|------|------|------|
| S1 多套流程定义 | `resignation_normal`、`resignation_leader` 各自独立 | 简单、互不影响 | 差异小时重复维护；发起时需按业务规则选 key |
| S2 一套流程 + 排他网关 | 一条 `resignation`，按变量（岗位/职级）走不同分支 | 一套流程覆盖常见档位 | 图变复杂；改规则需重新部署 |
| S3 一套流程 + 动态办理人 | 步骤固定，每步的人由变量算出来 | 流程简单 | 只适用“步骤数固定、人不同” |
| S4 调用活动/子流程 | 主流程按条件调用不同子流程 | 可组合复用 | 复杂度高 |

**结论（已确认）**：采用 **S2 一套流程 + 排他网关分支**。

按流程变量（如岗位、职级）在网关处决定走哪条分支，不使用多套流程 key。
需要补充说明：分支条件写在 BPMN 里，改规则需重新部署流程；这是本方案的既定代价。

### Q2. 动态办理人如何传递给用户任务

节点配置是静态的，但“申请人所在部门的负责人”是运行时才算出来的。
可选机制：

| 方案 | 做法 | 说明 |
|------|------|------|
| M1 变量指派 | 节点配置声明“办理人取自某流程变量”，业务发起时写入该变量 | 配置简单，业务代码只负责算人 |
| M2 表达式 | 节点配置写 `${...}` 表达式，引擎求值 | 灵活但表达式排错困难，安全面更大 |
| M3 业务代码直接设 | 业务发起后查询任务并 `setAssignee` | 侵入业务代码，但最直接 |
| M4 暂不做 | 审批人静态配置，暂不支持动态 | 请假“取部门负责人”无法落地 |

**结论（已确认）**：选 **M1**——节点配置声明「办理人取自哪个流程变量」，业务代码负责算人并写入该变量。
不额外支持“部门全体成员”候选人：部门负责人由业务代码解析，节点配置不感知部门概念。

### Q3. 单据定位方式

流程结束后如何找到业务单据：

- N1：统一用 `businessKey` 作为单据 ID（最简单）
- N2：绑定表配置 `business_id_variable`，为空时退回 `businessKey`（兼容两种习惯）

**结论（已确认）**：选 **N2**——绑定表配置 `business_id_variable`，为空时退回 `businessKey`。

### Q4. 节点绑定的字段范围

`flowable_node_configs` 现有 `roles`、`users` 两个绑定字段，需要确认是否扩展：

| 字段 | 语义 | 现状 |
|------|------|------|
| `roles` | 候选角色（`candidateGroups`） | 已有 |
| `users` | 候选用户（`candidateUsers`） | 已有 |
| `assignee_variable` | 办理人取自哪个流程变量（Q2 选 M1） | **新增** |
| 部门负责人 | 取 `departments.leader_id` 作为候选人 | 不做（由业务代码算后写入变量） |
| 部门全体成员 | 取 `department_members` 作为候选人 | 不做 |

**结论（已确认）**：只新增 `assignee_variable`，不加部门相关字段。

### Q5. 流程级变量契约

平台自身写入的流程变量及其变量名归属：

| 变量 | 写入时机 | 写入方 | 变量名 |
|------|----------|--------|--------|
| 审批结果 | 审批动作 | 平台 | 节点级可配，默认 `approved` |
| 审批人 | 审批动作 | 平台 | 节点级可配，默认 `approvedBy` |
| 审批时间 | 审批动作 | 平台 | 固定 `approvedAt`（只用于单据回填审批时间） |
| 审批意见 | 审批动作 | 平台 | 存引擎 `ACT_HI_COMMENT`，不占变量 |
| 发起人 | 业务流程发起 | 业务自己传 | 业务自定，平台不介入 |

**结论（已确认）**：

1. **结果变量与审批人变量允许自定义**，用节点级配置 `result_variable` / `approver_variable` 声明；
   这是「用户画流程时的约定」，平台写入与读取使用同一份配置，因此能对上。
2. **未配置时兜底**：默认使用平台约定名 `approved` / `approvedBy`（B1），
   保证现有流程无需补配置即可运行。
   **存放位置修订为节点级**：`result_variable` / `approver_variable` 放到 `flowable_node_configs`，
   因为一条流程可能有多个人工审批节点，各自变量名可能不同。
3. **审批意见不配置**：引擎已完整记录在 `ACT_HI_COMMENT`（`approve` 中已调用 `addComment`），
   再存一份变量属冗余，统一从引擎历史表读。
4. **发起人不由平台接管**（I1）：业务发起时自行写入所需变量。

### Q6. 绑定唯一性约束

- 一条流程 key 只能绑一个业务（唯一索引）
- 一个业务类型可对应多条流程

**结论（已确认）**：一条流程 key 只能绑一个业务；一个业务类型可以对应多条流程。

---

## 四、表结构（已按确认结果定稿）

### 4.1 `flowable_process_bindings`（流程级）

| 字段 | 类型 | 说明 |
|------|------|------|
| `id` | BIGINT | 主键 |
| `process_definition_key` | VARCHAR(255) | 流程 key，唯一 |
| `business_type` | VARCHAR(64) | 业务类型编码，对应业务处理器注册键，如 `oa_leave` |
| `business_id_variable` | VARCHAR(64) NULL | 单据 ID 变量名；空则用 `businessKey` |
| `status` | INT | 1 启用 / 0 停用 |
| `remark` | VARCHAR(500) NULL | 备注 |
| `created_at` / `updated_at` | DATETIME | 时间戳 |

唯一索引：`uk_process_bindings_key (process_definition_key)`

### 4.2 `flowable_node_configs` 新增字段（节点级）

| 字段 | 类型 | 说明 |
|------|------|------|
| `assignee_variable` | VARCHAR(64) NULL | 办理人取自哪个流程变量（Q2 选 M1） |
| `result_variable` | VARCHAR(64) NULL | 该审批节点的审批结果变量名；**空则默认 `approved`** |
| `approver_variable` | VARCHAR(64) NULL | 该审批节点的审批人变量名；**空则默认 `approvedBy`** |

已确认：只新增上述三个字段，不加部门相关字段——部门负责人由业务代码
（`DepartmentService.findLeaderOfUser`）算出后写入 `assignee_variable` 指定的变量，
节点配置不需要理解「部门」概念。

**为什么结果/审批人变量放在节点级而不是流程级**：Q1 采用「一套流程 + 网关分支」后，
同一条流程里会有多个审批节点（主管、总监、人事…），各节点可能用不同变量，流程级配置表达不了。

### 4.3 流程进度接口（整合查询）

原来要拼三四个接口才能展示审批进度：实例详情（此刻在哪）、任务列表（谁该办）、
节点事件表（走过哪些节点）。整合为一个接口：

```
GET /api/flowable/process-instances/{instanceId}/progress
```

响应结构：

```json
{
  "processInstanceId": "30021",
  "processDefinitionKey": "leaveRequest",
  "businessKey": "2",
  "finished": false,
  "cancelled": false,
  "startTime": "2026-12-06T10:00:00Z",
  "endTime": null,
  "currentNodes": [
    { "activityId": "approve", "activityName": "部门审批", "activityType": "userTask" }
  ],
  "currentTasks": [
    { "taskId": "30039", "name": "部门审批", "assignee": "3", "createTime": "..." }
  ],
  "trace": [
    { "activityId": "start", "activityName": "开始", "activityType": "startEvent",
      "assignee": null, "startTime": "...", "endTime": "...", "state": "completed" },
    { "activityId": "approve", "activityName": "部门审批", "activityType": "userTask",
      "assignee": "3", "startTime": "...", "endTime": null, "state": "active" }
  ]
}
```

| 字段 | 含义 | 数据来源 |
|------|------|----------|
| `currentNodes` | 此刻停在哪些节点，用于高亮流程图 | 运行时活动实例 |
| `currentTasks` | 此刻待办的 userTask 与办理人，用于待办列表 | TaskService 查询 |
| `trace` | 全流程节点轨迹，按时间排序，用于进度条 | 历史活动实例 |

- 已结束的实例同样可查：`currentNodes` / `currentTasks` 为空数组，`finished=true`，`trace` 完整。
- 引擎表 `ACT_HI_ACTINST` 已保存轨迹，**不新增业务表**。

**已确认（TS）**：

| 编号 | 问题 | 选项 |
|------|------|------|
| TS1 | `trace` 是否附带审批意见 | **带**（关联 `ACT_HI_COMMENT`） |
| TS2 | `assignee` 是否额外返回姓名 | **返回 ID + 姓名**；姓名解析走接口 `ProcessUserNameResolver`，app 层实现 |

---

## 四之补. 引擎自带表清单与设计影响（实测记录）

来源：DBeaver 表浏览器截图（2026-12-06），库中共 62 张表，Flowable 自动创建的全部为 `ACT_*` 前缀。
括号内为当时行数。

| 前缀 | 类别 | 生命周期 | 图中表与行数 |
|------|------|----------|--------------|
| `ACT_RE_*` | 流程定义仓库（Repository） | 永久 | `ACT_RE_DEPLOYMENT`(11)、`ACT_RE_PROCDEF`(11)、`ACT_RE_MODEL` |
| `ACT_RU_*` | 运行中数据（Runtime） | **流程结束即删除** | `ACT_RU_EXECUTION`(2)、`ACT_RU_TASK`(1)、`ACT_RU_VARIABLE`、`ACT_RU_ACTINST`(3)、`ACT_RU_TIMER_JOB`、`ACT_RU_EVENT_SUBSCR`、`ACT_RU_JOB` 等 |
| `ACT_HI_*` | 历史数据（History） | 永久 | `ACT_HI_PROCINST`(12)、`ACT_HI_TASKINST`(14)、`ACT_HI_VARINST`(23)、`ACT_HI_ACTINST`、`ACT_HI_COMMENT`、`ACT_HI_IDENTITYLINK`(26)、`ACT_HI_DETAIL`、`ACT_HI_TSK_LOG` |
| `ACT_ID_*` | 用户/组（Identity） | — | 本项目 `setDisableIdmEngine(true)`，**库中根本不存在该前缀的表**（容器实测确认） |

### 对本设计的四点约束

1. **进度接口 `trace` 数据源**：历史活动实例 `ACT_HI_ACTINST`；审批意见在 `ACT_HI_COMMENT`。
   **不需要新增业务表**，TS1 用引擎自带表即可实现。

2. **运行态表会清空**：`ACT_RU_TASK` / `ACT_RU_EXECUTION` 在流程结束后被删除，
   因此「已结束实例的轨迹」只能查 `ACT_HI_*`；进度接口必须同时支持运行中与已结束两种状态。

3. **绑定必须绑到流程 key，不能绑定义 ID**：`ACT_RE_PROCDEF` 有多个版本（同 key 的 v1、v2…），
   绑定义 ID 会导致每次重新部署都要重绑。绑定表字段用 `process_definition_key` 即为此原因。

4. **回写数据可从历史表取**：`ACT_HI_VARINST` 保留流程变量，流程结束回调时不依赖运行态，
   避免「流程已结束、运行变量已清除」导致的取不到值。

---

## 五、运行时流程（按定稿方案）

```
业务流程发起
   ├─ 平台写入流程变量：initiator、业务单据 ID 相关变量
   └─ 启动流程实例

流程流转到 userTask
   ├─ 静态 candidates：roles → candidateGroups、users → candidateUsers
   └─ 动态办理人：按节点配置的 assignee_variable 取变量值 → assignee（若确认 M1）

人工审批（通过 / 驳回）
   └─ 平台写入 approved / approvedBy / approvedAt / approvalComment

流程结束（正常完成或被终止）
   └─ ProcessLifecycleListener
        ├─ 按 processKey 查 flowable_process_bindings
        ├─ 无绑定 → 不处理
        └─ 有绑定 → 按 business_type 找 ProcessResultHandler
                     ├─ businessId = business_id_variable 取值 或 businessKey
                     └─ handler.load(businessId) → handler.onFinished(实体, 事件)
```

---

## 六、验证方式（开发完成后）

1. 单元测试：绑定查询、分发、业务处理器、异常隔离
2. 容器实测（必须在 Docker 镜像中）：
   - 建绑定 → 发起请假 → 审批通过 → 业务表状态回写正确
   - 驳回 → 状态与意见正确
   - 终止流程 → 单据置为已撤销
   - 未绑定业务的流程结束 → 不影响业务表
   - 并发/重复结束事件 → 回写幂等

---

## 七、确认记录

| 问题 | 结论 | 确认时间 |
|------|------|----------|
| Q1 多步骤流程方案 | **S2 一套流程 + 排他网关分支** | 2026-12-06 |
| Q2 动态办理人机制 | **M1 节点配置声明办理人变量名** | 2026-12-06 |
| Q3 单据定位方式 | **N2 可配变量，空则用 businessKey** | 2026-12-06 |
| Q4 节点绑定字段范围 | **只加 assignee_variable，不加部门字段** | 2026-12-06 |
| Q7 `result_variable`/`approver_variable` 存放层级 | **方案乙：放节点级 flowable_node_configs** | 2026-12-06 |
| Q5 流程变量契约 | **结果与审批人变量可配（节点级）；未配置默认 approved/approvedBy；意见走引擎评论表** | 2026-12-06 |
| Q5-1 是否统一写入 initiator | **不写，业务自己传（I1）** | 2026-12-06 |
| TS2 返回办理人姓名 | **T-a**：flowable 定义解析器接口，app 层提供实现 | 2026-12-06 |
| Q6 绑定唯一性约束 | **一条流程 key 只绑一个业务** | 2026-12-06 |
| TS1 轨迹是否带审批意见 | **带** | 2026-12-06 |
| TS2 是否返回办理人姓名 | **T-a：返回 ID + 姓名，flowable 定义解析器接口由 app 层实现** | 2026-12-06 |

---

## 附：办理人范围的兜底开关

节点配了审批人范围但运行时解析不出任何人时，任务会转交系统管理员，具体行为由配置控制：

| 配置 | 行为 | 适用 |
|------|------|------|
| `llmai.flowable.fallback-auto-approve=false`（默认） | 转交管理员，等待人工审批，打 ERROR 日志 | 生产 |
| `llmai.flowable.fallback-auto-approve=true` | 管理员身份自动审核通过 | 仅测试 |

选择默认关闭的理由：自动通过会让配置错误的审批节点静默放行，
审批记录显示已完成但实际无人审核，事后审计难以发现。测试环境可通过
`deploy/docker-compose.test.yml` 的命令行参数单独打开。

---

## 附：会签归属调整（2026-12-06）

### 问题

原实现让前端在「节点配置」里配会签类型/完成条件，平台部署时把这些配置注入进 BPMN XML。
这造成三个矛盾：

1. 会签本是流程图结构（`multiInstanceLoopCharacteristics`），却存在数据库里；
2. 用户改了流程图看不到会签，改了会签配置流程图也不变；
3. 改会签必须「重新部署」才生效，但用户并不知道自己动了什么需要部署。

### 调整后的归属

| 内容 | 归属 | 改动是否需重新部署 |
|------|------|--------------------|
| 并行/串行（`isSequential`） | BPMN 流程图 | 需要（引擎解析时固化） |
| 完成条件（`completionCondition`） | BPMN 流程图 | 需要 |
| 集合变量名（`flowable:collection`） | BPMN 流程图 | 需要 |
| 元素变量名（`flowable:elementVariable`） | BPMN 流程图 | 需要 |
| 会签人具体是谁（部门/角色/用户范围） | 节点配置（数据库） | 不需要 |

即：**结构归图，人员归配置**。平台不再改写用户画的 BPMN，只在发起流程时按范围解析出人员，
写入 BPMN 中 `collection` 指定的变量。

### 读取规则

平台在发起流程时解析 BPMN，收集所有带 `multiInstanceLoopCharacteristics` 的 userTask：

- `collection` 属性支持 `${varName}` 与 `varName` 两种写法，统一取出变量名 `varName`；
- 该变量名就是「会签人列表变量」，平台写入 `List<String>` 形式的用户 ID；
- `elementVariable` 由流程图指定（默认 `assignee`），BPMN 的 userTask `assignee` 表达式引用它。

缺少 `collection` 的会签节点无法确定人员来源，部署时直接返回 400 并指出节点 ID。
