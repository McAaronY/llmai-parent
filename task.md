# 任务记录

## 2026-12-09（MCP 系统管理：前端页面 + 后端配置/调试接口，团队任务）

**需求**：
1. 前端菜单已加 MCP 入口（/admin/mcp），但页面 UI 与逻辑未实现；
2. 后端已有 McpAdminController（servers 状态/热重载/断开），但缺「配置 MCP」CRUD 接口与「MCP 函数调试」接口。
**进度**：已结束（待用户确认）
- [x] 后端：配置 CRUD（POST/DELETE /api/admin/mcp/servers）+ 工具调试（POST /servers/{name}/tools/call）+ 配置持久化 config/mcp-servers.json（原子写/600 权限/apiKey 脱敏）+ 单测 38 例
- [x] 前端：/admin/mcp 路由 + admin-mcp 视图（列表/表单/删除确认/工具调试/行内操作）+ 中英字典 + 单测 9 例
- [x] 主 agent 复核：
  - 后端 MCP 单测 38 例全过、app 全模块编译通过
  - 前端 tsc 通过、admin-mcp 测试 9/9、全量 98 文件 972 测试全过、pnpm build 成功
  - 修复 worker 遗留：测试文件漏定义 jsonResponse、非列表分支响应体未转三段式、调试 try/catch 与 console.log、缓存旧 DOM 按钮、3 个 zz-dbg*.test.tsx 垃圾文件；还原他人反复改动的 AppApplication.java/LlmChatClient.java
- 备注：原有 reload/disconnect/reloadAll 仍用 Result<Map>（既有代码风格，未夹带重构）

## 2026-12-09（浏览器 Agent 后端中转接口，团队任务 #1）

**需求**：按 `docs/design/BROWSER_AGENT_DESIGN.md` 第四、六章实现 `/api/browser-agent` 三个接口（complete/tools/tools/execute）、ToolDefinition 的 browserCallable 白名单、三段式响应与单测。
**进度**：开始 → 进行中（后端 worker agent1 承接，先读设计第三/四/六章完成）

## 2026-12-07（会签多实例子任务被范围指派覆盖 —— 阻塞级缺陷修复）

**时间**：2026-12-07 01:30 ~ 02:00
**状态**：修复完成 → 单测通过（121）→ **待重新打镜像实测**

**现象**：技术部范围（用户 2、3）的会签流程发起后生成 2 个子任务，但 assignee 都是 2。

**根因**：`ProcessEventListener.assignFromRange` 在子任务创建（ENTITY_CREATED）时，
引擎尚未按 `elementVariable` 赋 assignee，`task.getAssignee()` 为 null 使保护失效，
平台取 `candidates.get(0)` 把两个子任务都改成第一人。

**修复**：`bindNodeAssignments` 开头判断节点是否多实例（缓存 `RepositoryService.getBpmnModel` 解析出的
multiInstanceLoopCharacteristics 节点 ID 集合），多实例则直接跳过范围指派与变量指派，由引擎按 collection 迭代赋值。

**单测**：新增 `ProcessEventListenerTest` 3 例（会签不被覆盖 / 非会签仍指派 / 按节点 ID 命中）；`llmai-flowable` 121 全绿。

## 2026-12-07（会签改为读 BPMN 定义，删除平台注入逻辑）

**时间**：2026-12-07 00:00 ~ 00:45
**状态**：开发完成 → 单测通过（112）→ **待用户确认结束**

**需求**：会签必须绑定在流程图（bpmn-js 的 multiInstanceLoopCharacteristics）上，平台不得改写用户 BPMN；
废弃部署时把数据库会签配置注入 XML 的逻辑。

| 项 | 说明 |
|----|------|
| `ProcessService.doDeploy` | 删除 `multiInstanceInjector.inject()`，改为 `validateDefinitions()` 校验后原样部署前端 XML |
| `ProcessService.startProcess` | 读流程定义的 BPMN XML，调用 `initMultiInstanceVariables(processKey, xml, vars)` |
| `BpmnMultiInstanceInjector` | 由「注入器」改「读取器」：新增 `readDefinitions(xml, key)` 返回 `MultiInstanceDefinition`（activityId/name/sequential/completionCondition/collectionVariable/elementVariable）、`validateDefinitions()` |
| `initMultiInstanceVariables` | 按 BPMN 声明的 collection 变量名写入会签人列表，人员来源仍是 countersign* → candidate* → 旧字段 |
| `NodeConfigService` | 删除 `multiInstanceType/Completion/Ratio/Variable` 的保存与校验，只保留 `multiInstanceAssignees` 与 countersign* 范围 |
| DTO | `NodeConfigRequest/NodeConfigResponse` 移除四个结构字段（数据库列保留，实体字段标注废弃） |
| 部署校验 | 会签节点无 collection 变量且节点无会签人范围 → 400 并说明节点 ID |
| assignee 兜底 | `readDefinitions` 读出 `userTask.assignee`；`validateDefinitions` 返回修正后 XML，空 assignee 补成 `${elementVariable}` 后落库（覆盖手写/导入/老流程），已声明的不改 |
| 单测 | `llmai-flowable` 116 全通过（会签读取 17 例 + ProcessService 部署/发起 3 例，含 assignee 补全） |

## 2026-12-06（办理人范围：部门/角色/用户多选，开发完成待验收）

**时间**：2026-12-06 16:00 ~ 18:00
**状态**：开发完成 → 单测通过 → 容器实测通过 → **待用户确认结束**

**需求**：审批人/会签人不能由前端手填，改成后端给多选下拉；范围支持部门、角色、用户，
运行时按当前办理人反查归属判定权限；范围无人时兜底管理员并自动通过。

| 项 | 说明 |
|----|------|
| 表新增 6 列 | `candidate_departments/roles/users`、`countersign_departments/roles/users`；三处脚本同步 + 初始化器自动补列 |
| `GET /assignee-options` | 部门+角色+用户三合一下拉数据 |
| `GET /node-configs/{nodeKey}/assignees` | 范围展开为具体人员，带 source 标记与姓名 |
| `AssigneeRangeResolver` | flowable 模块接口，app 层 `DbAssigneeRangeResolver` 实现（查部门成员/角色关联） |
| `NodeAssigneeService` | 范围解析、会签人取值、准入判定（`canHandle`） |
| `ProcessEventListener` | 任务创建按范围指派；范围无人→管理员兜底+事务提交后自动通过 |
| 优先级 | 范围规格 > assigneeVariable > BPMN 静态 > 管理员兜底 |
| 优先级去重 | 角色 > 部门 > 人（并集，同一人取最高档） |
| 兜底开关 | `llmai.flowable.fallback-auto-approve`，默认 false 只转管理员等人工；测试环境 compose 参数打开 |

**本轮修复的缺陷（3 个）**：

1. **用户状态字段猜错**：写死 `status='active'`，实际值是 `enabled`，导致下拉用户列表为空。改用项目已有的 `AccountStatus.ENABLED`。
2. **兜底写错变量名**：写死 `approved`，但节点配的是 `res2`，网关取不到值报 `Unknown property used in expression`。改为按节点配置的 `result_variable/approver_variable` 写。
3. **兜底误伤未配范围的节点**：请假节点只配了 `assignee_variable`，被当成"无人可办"直接自动通过、跳过审批。
   改为「配了范围才可能兜底」，未配范围回退到 assigneeVariable。**这个缺陷是靠回归实测发现的，单测没覆盖到。**

另清理了遗留的 `DEBUG-BIND` / `DEBUG-EVT` 调试日志。

**单测**：`llmai-flowable` 102 全通过（新增 `NodeAssigneeServiceTest` 6 例）；
`app` 36 全通过（新增 `DbAssigneeRangeResolverTest` 6 例，覆盖三档优先级）。

**容器实测全通过**：
- 请假流程：`assignee_variable` 机制正常，审批人=3，请假单回写 approved；
- 部门范围：技术部（成员2、3）→ 主管任务指派 2；
- 角色范围：ceo 角色 → 人事任务指派 12；
- 兜底：配不存在的部门 999 → 候选空 → 指派管理员 1 → **自动通过** → 走到 endApproved；
- 优先级验证：部门5+角色ceo+用户4 → 12(ROLE)、2(DEPARTMENT)、3(DEPARTMENT)、4(USER)，无重复。

## 2026-12-06（流程业务绑定：开发完成，等待验收）

**时间**：2026-12-06 14:00 ~ 15:00
**状态**：开发完成 → 已测试（容器实测通过）→ **待用户确认结束**

**已完成内容**：

| 项 | 说明 |
|----|------|
| 新表 `flowable_process_bindings` | 流程级绑定：流程 key → 业务类型 + 单据ID变量；三处同步（`flowable-node.sql` / `schema.sql` / `migrations/011`） |
| `flowable_node_configs` 加 3 列 | `assignee_variable` / `result_variable` / `approver_variable`，旧库由 `FlowableSchemaInitializer` 自动补列 |
| 绑定管理接口 | `POST/GET/DELETE /process-bindings`、`PUT .../status`，5 个 |
| `ProcessService.approve` 改造 | 结果/审批人变量名按节点配置；同时写元变量 `approvalSchema` 记录本次用的变量名 |
| `ProcessEventListener` 改造 | 按 `assignee_variable` 动态指派；保存配置后主动清缓存（`evictConfigCache`） |
| `ProcessProgressService` | `GET /process-instances/{id}/progress`：当前节点 + 待办 + 完整轨迹（含审批意见、办理人姓名） |
| `ProcessUserNameResolver` | 接口在 flowable 模块，app 层 `UserNameResolver` 实现（查 `users` 表） |
| `ProcessLifecycleListener` | 通用化：按绑定表分发到 `ProcessResultHandler<T>`，零业务字段 |
| `LeaveProcessResultHandler` | 请假流程回写（自定义变量名经 `approvalSchema` 读取） |

**实测修复的真实缺陷（4 个）**：

1. **`@MapperScan("com.yangyun.app.module")` 误把 `ProcessResultHandler` 当 Mapper** → 启动即 `Invalid bound statement`。
   改为只扫确切 mapper 包。
2. **`NodeConfigService` 未保存/未回显 3 个新字段** → 配置接口返回 200 但字段恒为 null。补 `saveConfig` 与 `toResponse`。
3. **MyBatis-Plus 更新跳过 null 字段** → 前端「清空绑定角色」保存后旧值残留，继续按旧角色派单。
   可空字段加 `@TableField(updateStrategy = FieldStrategy.ALWAYS)`。
4. **`ProcessEventListener.loadAllConfigs` 手写 ResultSet 映射漏字段** → 缓存对象 `assigneeVariable` 恒 null，
   动态办理人静默失效。改用 `BeanPropertyRowMapper`，以后加字段不会再漏。
   （另：`ProcessProgressService` 用 `Map.of()` 作评论索引，非用户任务节点 `taskId=null` 触发 NPE，已加判空。）

**单元测试**：`llmai-flowable` 96 全通过；`app` 请假/监听器相关 30 全通过。

**容器实测（llmai-test-app）全通过**：
- 部署 `leaveRequest`（网关用 `${myResult == true}` 自定义变量名）→ 配节点（`approverId`/`myResult`/`myApprover`）→ 建绑定 `oa_leave`；
- 建单 → 发起 → apply 任务 assignee=2 → 完成 → **审批任务自动指派 assignee=3（部门负责人，动态变量生效）**；
- 审批通过 → 请假单回写 `approved` → 进度接口返回完整轨迹（含审批意见「同意，做好交接」、办理人姓名 test）。

**会签归属改造：结构归流程图，人员归配置（2026-12-07 02:30）**：用户指出「会签不是绑定在流程图的吗，怎么需要另外部署」——
会签本是 BPMN 的 multiInstanceLoopCharacteristics，原实现却存在数据库、部署时注入 XML，导致画布看不到、改完必须重新部署，语义割裂。

前后端并行改造（pi-agent-teams）：
- 后端 `56ffbbf`：删除部署注入逻辑，改为读取器 `readDefinitions` 解析 BPMN 会签定义；
  发起流程时按 `flowable:collection` 声明的变量名写入会签人（countersign* → candidate* → 旧字段）；
  节点配置移除 4 个结构字段（type/completion/ratio/variable），仅保留人员范围
- 后端 `2f8d01a`：部署时自动补全会签节点缺失的 assignee 为 `${元素变量}` 并落库，
  覆盖手写/导入/老流程文件场景，避免子任务无人可办
- 后端 `a3839a0`：会签多实例子任务不再被范围指派覆盖（此前两个子任务 assignee 都是同一人）
- 后端 `ac1ae21`：删除废弃常量 miAssignees_，补 `${assigneeList}` 解析单测
- 前端 `5d7c266`：接入 bpmn-js-properties-panel@5.65.4，画布节点可配多实例；自动写 assignee；
  节点配置面板移除结构字段；vitest 用替身替换该包（其 ESM 内部导入省略扩展名，Node 解析失败）

容器实测（2 人会签，技术部范围）：部署无 assignee 的会签 XML → 自动补全 →
发起生成 2 个任务 assignee 分别为 3、2 → 逐个完成 → 流程结束 finished=true，trace 记录两人审批。

**踩坑记录**：`mvn -pl app install` 增量构建复用了旧的 llmai-flowable 嵌套 jar，导致镜像里是旧代码，
追查了一轮才定位。今后改依赖模块后必须 `mvn -pl app clean install`，并用 python zipfile 校验
BOOT-INF/lib/llmai-flowable-*.jar 内的 class 是否含新代码，不能只看 mvn 退出码。

**会签人范围修复（2026-12-06 19:20）**：实测发现会签人范围字段写了但没接上——
`BpmnMultiInstanceInjector` 只认 `multiInstanceAssignees`/`users`，配 `countersign*`/`candidate*` 会 400 或静默不生效。
- 保存校验放开：会签节点允许只配 `countersign*` 或 `candidate*` 范围；
- 注入逻辑改走 `NodeAssigneeService.countersignAssigneeIds`（countersign* → candidate* → 旧字段）；
- 容器实测：技术部（2 人）范围 → 并行会签生成 2 个任务（assignee=2、3）；
- 补 3 个单测覆盖会签范围校验；`llmai-flowable` 105 全通过。
- 注意：会签配置需在**部署前**保存，多实例结构在部署时写入 BPMN XML。

**安全加固（2026-12-06 18:30）**：兜底自动通过改为配置开关控制，默认关闭。
- 默认 false：范围无人 → 转交管理员 + ERROR 日志 + **挂起等人工审批**（容器实测 finished=False）；
- 测试 true：管理员自动通过（容器实测 finished=True，走 endApproved）；
- 理由：自动通过会让配置错误的节点静默放行，审批记录显示已完成但无人审核，审计难发现。

**待办**：用户验收确认后关闭任务。

## 2026-12（流程与业务绑定设计：需求定稿，待开发）

**需求**：流程由前端可视化新建，代码无法预知流程属于哪个业务、结果回写到哪张表。
需要建立「流程 ↔ 业务」绑定机制，并补齐动态办理人、流程进度查询能力。

**完成状态：代码已开发 + 单元测试 + 容器实测通过，待用户验收**

**需求文档**：`docs/design/PROCESS_BUSINESS_BINDING.md`

**确认结论**：
| 编号 | 结论 |
|------|------|
| Q1 | 同一业务多步骤差异用「一套流程 + 排他网关分支」 |
| Q2 | M1：节点配置 `assignee_variable` 声明「办理人取自哪个流程变量」 |
| Q3 | N2：绑定表配置 `business_id_variable`，空则用 `businessKey` |
| Q4 | 只加 `assignee_variable`，不加部门相关字段 |
| Q5 | 结果/审批人变量名节点级可配，空则默认 `approved`/`approvedBy`；意见读 `ACT_HI_COMMENT` |
| Q5-1 | 发起人由业务自己传，平台不写 `initiator` |
| Q6 | 一条流程 key 只绑一个业务；一个业务类型可对应多条流程 |
| Q7 | `result_variable`/`approver_variable` 放节点级（方案乙） |
| TS1 | 进度接口 `trace` 带审批意见 |
| TS2 | T-a：返回办理人 ID + 姓名，姓名解析走接口、app 层实现 |

**设计要点**：
- 新表 `flowable_process_bindings`（流程级）：`process_definition_key`(唯一)、`business_type`、`business_id_variable`、`status`、`remark`
- `flowable_node_configs` 新增（节点级）：`assignee_variable`、`result_variable`、`approver_variable`
- 新接口 `GET /api/flowable/process-instances/{instanceId}/progress`，整合 currentNodes/currentTasks/trace
- 通用扩展点 `ProcessResultHandler<T>`：按 `businessType` 分发，新增业务不改监听器
- 绑定绑流程 key 而非定义 ID（`ACT_RE_PROCDEF` 有多版本，绑 ID 会导致重部署要重绑）
- 轨迹读 `ACT_HI_ACTINST`、意见读 `ACT_HI_COMMENT`，不新增业务表

**过程中纠正的设计错误（记录以免重犯）**：
1. 最初把请假业务（`leaveRequest`、变量名、状态字符串、Mapper）写死在流程监听器里
   → 接第二个业务就得再加监听器，已改为通用分发 + 泛型业务处理器。
2. 曾把「单据 ID 变量名」硬编码为 `VAR_LEAVE_REQUEST_ID`
   → 流程是前端画的，变量名不可预知，已改为存库配置。
3. 曾把「审批结果/审批人/意见变量名」当成外部配置塞进绑定表
   → 这些是平台审批动作自己写入的输出，且审批在节点级、一条流程多节点可能不同名，已改为节点级配置。
4. 文档中曾写「`ACT_ID_*` 基本为空」，实测为**表根本不存在**（`setDisableIdmEngine(true)` 后不建表），已改正。

**待办**：按定稿文档开发（表 → 实体/Mapper → 绑定管理接口 → 监听器改造 → 节点配置扩展 → 进度接口 → 单测 → 容器实测 → 前端文档）

## 2026-12（BPMN 元素能力：receiveTask / adHocSubProcess 补齐，sendTask / businessRuleTask 结论）

**需求**：核对并实现 BPMN 常见元素在平台的可用性：服务任务、脚本任务、人工任务、接收任务、
特设子流程、发送任务、规则任务。

**完成状态：开发完成 + 容器实测通过（待用户确认收尾）**

**逐项结论**：
| 元素 | 结论 |
|------|------|
| `serviceTask` | ✅ 上一轮已实现：`delegateExpression="${flowableServiceTaskDelegate}"` + 变量 `taskType=log/script` |
| `scriptTask` | ⚠️ 引擎自带 JUEL 对流程变量求值受限，不可靠；推荐用 `serviceTask` |
| `manualTask` | ✅ 引擎原生直接通过，无需配置 |
| `receiveTask` | ✅ **本次新增** `POST /process-instances/{id}/receive`（runtimeService.trigger） |
| `adHocSubProcess` | ✅ **本次新增** `/adhoc/activities`、`/adhoc/execute`、`/adhoc/complete` |
| `sendTask` | ⚠️ 引擎只认 `type=mail/mule/camel/dmn` 或 webservice `operation`，`SendTask` 模型无 implementation 字段，**无法支持 delegateExpression**（尝试自定义 ParseHandler 后确认模型层不具备该字段，已回滚） |
| `businessRuleTask` | ⚠️ 原生强依赖 Drools `KieBase`，`BusinessRuleTask` 模型也无 implementation 字段，无法走通用委托（同上已回滚） |

**新增接口**（4 个）：
- `POST /api/flowable/process-instances/{instanceId}/receive`
- `GET /api/flowable/process-instances/{instanceId}/adhoc/activities`
- `POST /api/flowable/process-instances/{instanceId}/adhoc/execute`
- `POST /api/flowable/process-instances/{instanceId}/adhoc/complete`

**单测**：`llmai-flowable` 74 → **84 例全通过**（receiveTask 4 例、adhoc 6 例）。

**容器实测（llmai-test-app 新镜像）**：
1. `receiveTest` 流程：启动 → 停在 `waitreceiveTask`（无任务）→ `POST /receive` 带变量
   → 推进到 `approve` 并生成任务；变量 `tripled=300`（Groovy `return orderAmount * 3`，orderAmount=100）、
   触发变量 `signalApproved=true` 均正确写入。
2. 重复触发同一实例 → `400 该流程实例当前没有等待中的接收任务`；不存在实例 → `404`。
3. `mixTest` 流程（manualTask + adHocSubProcess）：`manualTask` 自动通过；特设子流程列出 `adhocA/adhocB`；
   执行 `adhocB` 生成任务；子任务未处理完时 `/adhoc/complete` → `400 ...还有未完成的活动: [adhocB]`；
   审批后 `/adhoc/complete` → `200 processFinished=true`。
4. 流程定义删除保护复核：有在跑实例时 `DELETE /process-definitions/{id}` → `400`，终止后可删。

**实测发现的真实缺陷（本轮修复）**：
1. 特设子流程相关引擎 API 参数是**子执行实例 ID**，不是流程实例 ID（传流程实例 ID 报
   `current flow element is not an ad-hoc sub process`）→ 新增 `requireAdhocExecution` 先定位子执行。
2. 引擎在 `ACT_RU_ACTINST.ACT_TYPE_` 记录的类型名是 `adhocSubProcess`（小写 a），
   不是 BPMN 模型类名 `adHocSubProcess` → 按实测值定义常量。
3. `/adhoc/complete` 在子活动未完成时引擎抛 `FlowableException` 导致 `500` → 前置校验转 `400` 可读提示。

**清理**：终止并删除测试定义/实例 `svcTest`、`receiveTest`、`mixTest`，恢复原有 5 个定义、0 个运行实例；
临时 bpmn 与 id 文件已删除。

**文档**：`docs/frontend/OA_MES_Flowable_API_Requirement.md` 新增 4 个接口说明与
「BPMN 元素能力与限制」对照表。

## 2026-12（部门模块）

**需求**：新增部门模块（组织架构），为请假审批提供「部门主管」审批人来源。用户确认：方式二（app 层编排，
`llmai-oa` 与 `llmai-flowable` 互不依赖）、先做完部门模块再统一测试。

**状态**：进行中（部门模块开发 + 容器实测已完成；请假流程接入未开始）

- [x] 现状调研（系统原无任何部门概念；无组织架构表、无上级关系；请假表单审批人字段 `approver_id`）
- [x] 表结构：`departments`（树形，`path`/`level`/`leader_id`/逻辑删除）+ `department_members`（一人可多部门，`is_manager`）；
      三处同步：`llmai-rbac/sql/rbac-department.sql`（运行期执行）、`migrations/009_department.sql`、`schema.sql`（第 23/24 张表）
- [x] 实体 + Mapper（`DepartmentEntity` / `DepartmentMemberEntity`，`llmai.rbac.mapper` 已被 MapperScan 覆盖）
- [x] `DepartmentDtos` + `DepartmentService`（CRUD / 树 / 成员 / 负责人 / 迁移子树 path 重算 / 按人查部门 / 取部门主管）
- [x] `DepartmentSchemaInitializer`（启动自动建表，幂等）
- [x] `DepartmentController` → `/api/admin/departments/**`（Swagger「部门管理」，ADMIN 保护）
- [x] 单测：`DepartmentServiceTest` 16 例 + `RbacServiceTest` 16 例 = **32/32 通过**
- [x] Docker 容器实测（22 项全通过，见下方记录）
- [ ] 请假流程接入部门主管（待确认后开发）
- [ ] `docs/frontend` 部门模块前端需求文档
- [ ] git 提交

**容器实测记录（2026-12-05，容器 llmai-test-app）**：
建顶级部门/子部门（level、path 正确）→ 编码重复 400 → 批量加成员 → 重复添加幂等（不新增行）→
不存在用户 400 → 设负责人（成员校验）→ 非成员设负责人 400 → 部门树（含 children/memberCount）→
有下级部门删 400 → 按人查部门 → 关键字分页 → **迁移子树 path/level 重算正确**（`/1/2/`→`/3/2/`）→
移除不存在成员 404 → 清空负责人 → 删除空部门 → 已删部门查询 404（逻辑删除 `deleted=1`）→
无 token 401 → 参数校验 400。

**实测发现的真实缺陷（已修复）**：
1. **`addMembers` 并发下撞唯一键抛 500**：先查后插存在竞态（实测因 curl 超时重试而真实触发
   `Duplicate entry '1-2' for key 'uk_department_members'`）。已在 insert 处捕获 `DuplicateKeyException`
   按幂等处理，并补单测 `addMembersSwallowsDuplicateKey`。
2. **`departmentsOfUser` 多做一次聚合查询**：原本会为「按人查部门」额外统计 memberCount，
   而该接口不展示统计值。已改为只返回基础字段，减少一次查询。

**异常记录**：
1. `docker build` 经 macOS→colima(sshfs) 传 103MB jar 卡死 >20 分钟。改为先 `colima ssh` 拷到 VM 本地磁盘
   `/tmp/llmai-build`，再从 VM 内 `docker build`，构建恢复正常。后续大文件镜像构建均走此方式。
2. 构建完成但残留 `docker build` 进程占 I/O，导致容器启动后所有 Redis/MySQL 请求超时
   （`redis-cli PING` 耗时 54s，`load average` 高达 24.73）。清理残留进程 + 停掉本次不需要的
   qdrant/silo 容器后，load 降至 1.67、Redis 恢复 0.36s。
3. 登录密码不是种子值 `admin12345` 以外的常见值；最终用 `xiaoyang/admin12345` 登录成功。
4. 测试数据已清理（`department_members`/`departments` 全部删除，自增归零）。

---

## 2026-12（Flowable 流程能力补全：终止/跳转/知会抄送/会签/协助/驳回）

**需求**：用户确认补齐 flowable 全部缺失能力——流程终止、节点跳转、知会/抄送、多实例会签配置、
多用户协助流程、驳回（驳回已有基础能力，本次复核并补齐「驳回起始节点/指定驳回人恢复」等场景）。

**状态**：进行中（开始 2026-12-05）

- [x] 现状调研（FlowableController 25 接口、ProcessService、NodeConfigService、ProcessEventListener、表结构）
- [x] 表结构：`flowable_cc_records`（知会/抄送）+ 节点配置扩展会签字段（迁移脚本 008 + `sql/flowable-ext.sql` + schema.sql）
- [x] 流程终止：`POST /process-instances/{id}/terminate`
- [x] 节点跳转：`POST /process-instances/{id}/move`（自由跳转，与驳回解耦）
- [x] 知会/抄送：`POST /process-instances/{id}/cc`、`GET /process-instances/{id}/cc-records`、`GET /cc-records`、`POST /cc-records/{id}/read`
- [x] 会签配置：改用 BPMN 原生 `multiInstanceLoopCharacteristics`，部署时由 `BpmnMultiInstanceInjector` 注入（方案 A），
      支持 parallel/sequential + all/ratio 完成条件；不支持 any（原生完成条件看不到每票结论，配置时拒绝）
- [x] 协助：`POST /tasks/{taskId}/assist`（协办人）、`POST /tasks/{taskId}/transfer`（转办）
- [x] 驳回：已有能力保留（显式目标 > 节点配置 rejectTarget > 条件分支）
- [x] 删除硬编码 demo 流程接口 `/deploy-demo`（违反生产级代码规范）
- [x] **补齐前端对接文档 7.4 节的接口缺口**（2026-12-05，用户确认 A/B/C 方案后实现）：
  - 多用户任务查询：`GET /tasks` 支持 `assignee`/`candidateUser`/`candidateGroup`/`processInstanceId`/`processDefinitionKey`，多条件 AND
  - 部署名称生效：新增 `BpmnNameWriter`，把 `processName` 写入 BPMN 的 `<process name>`，流程定义列表 `name` 不再为 null
  - 删除流程定义/部署：`DELETE /process-definitions/{id}`、`DELETE /deployments/{id}`，有在跑实例时 400 拒绝
  - 节点跳转路径保持 `/move`（用户确认：同语义不再加 `/jump` 别名），改前端文档与实现对齐
- [x] 单测：llmai-flowable **68/68 通过**（新增 17 例：任务过滤 3、删除 4、BpmnNameWriter 7、抄送幂等 2、原 51）
- [x] Docker 容器实测（2026-12-05，33 项全通过，见下方记录）
- [ ] 文档：`docs/frontend/OA_MES_Flowable_API_Requirement.md` 已更新新接口与会签字段
- [ ] git 提交

**容器实测记录（2026-12-05 第二轮，33 项）**：
任务过滤 8 项（无条件/单条件/组合 AND/空条件忽略）→ 删除保护 3 项（有在跑实例 400、定义不存在 404、部署不存在 404）→
部署带名称并确认定义 name 生效 → 删除定义/部署成功路径 → 抄送 4 项（发起/幂等/我的抄送/标已读/越权 403）→
跳转参数校验 → 终止（含重复终止 404）→ 会签配置保存/读回/any 拒绝/ratio 缺比例拒绝 →
**会签真正生效**（并行 all：2 个任务，两人都审批后流程结束）→ 协办/转办 → 删除定义成功。

**实测发现的真实缺陷（已修复）**：
1. **`flowable-ext.sql` 从未被执行**：`FlowableSchemaInitializer` 只执行 `flowable-node.sql`，导致容器里 `flowable_node_configs` 缺会签字段、`flowable_cc_records` 不存在，
   所有会签/抄送接口实际返回 500（而单测全 mock，没暴露）。已改为同时执行两个脚本。
2. **抄送重复不幂等**：`insertIfAbsent` 未先查就 insert，而流程级抄送的 `task_id` 为 NULL，MySQL 唯一索引不约束 NULL，
   重复抄送会真的重复插入（实测 2 行变 4 行）。已改为先查 + 异常兼底，并返回 `skipped` 字段。
3. **存储过程无法被 ScriptUtils 执行**：`flowable-ext.sql` 原用存储过程补列，而 ScriptUtils 不支持 `DELIMITER`。
   已改为 Java 侧按 `information_schema` 判断后 `ALTER`（已实测：删列/删表后重启自动补齐）。
4. **`/jump` 路由漏写**：当时编辑失败未重试，导致源码无该路径。按用户意见不再加别名，直接对齐 `/move`。

**环境异常**：colima 用 sshfs 挂载宿主机文件系统，`docker build` 的 `COPY` 传 103MB jar 会卡死；
改为先 `colima ssh` 拷到 VM 本地磁盘再构建（本次 2 秒完成）。

---

## 2026-12（admin 用户管理模块）

**需求**：admin 新增用户管理模块——增删查改、用户列表、启用/禁用、维护用户基本信息（简历、招聘来源、工资、职位等）。
**用户确认的设计要点**：新建 `user_profiles` 表；简历 Markdown 存 `user_profiles.resume_markdown`、简历文件存 storage（`resume_file_key`）；逻辑删除；默认密码 `12345`；禁用立即下线；预留扩展字段。

**状态**：已结束（2026-12，用户确认验收通过；交付提交 703198a / 137811f / 2d6f24b）

- [x] 需求调研（既有 users 表、llmai-auth/llmai-rbac 能力、OA/MES 模块范式）
- [x] 新建模块 `llmai-user`（pom + dto + service），entity/mapper 放 llmai-common
- [x] `user_profiles` 表（迁移脚本 `006_user_profiles.sql` + schema.sql 同步，活库已建表）
- [x] `users.status` 列（登录/鉴权热路径判定禁用，避免 join）
- [x] `UserAdminService`：增删查改 + 列表 + 启用禁用 + 重置密码；身份证/银行卡 AES 加密+脱敏
- [x] `UserAdminController`（`/api/admin/users/**`，Swagger 分组「用户管理」）
- [x] 用户自助接口 `UserSelfController`（`GET/PUT /api/users/me`，登录即可，无需 ADMIN）
- [x] 登录拦截禁用/已删除账号；`UserStatusChangedEvent` → LoginSessionStore 清会话（立即下线）
- [x] 单测：UserAdminServiceTest 20/20、UserServiceTest 21/21、UserExistenceCheckFilterTest 10/10、
      LoginSessionStoreTest 15/15
- [x] 容器实测：新建/列表分页/过滤/详情/更新/启用/禁用/重置密码/删除 + 自助读写全通过
- [x] 前端需求文档 `docs/frontend/USER_MANAGEMENT_REQUIREMENT.md`
- [x] Docker 打包：`docker build -f deploy/Dockerfile.test` + `docker-compose.test.yml` 启动实测
- [x] git 提交

**容器实测发现的真实缺陷（已修复）**：
1. **禁用后旧 token 仍可用的漏洞**：Redis 会话不可用时，鉴权回退到数据库校验，但只查“用户存在 + 密码版本”，
   不校验 `users.status`，导致被禁用的用户拿着旧 token 仍能访问。已在
   `SecurityConfig.UserExistenceCheckFilter#passesDatabaseCheck` 补状态校验（一次查询取 status+passwordVersion），
   并新增禁用/已删除两例回退校验测试。
2. **分页插件从未注册**（全局既有）：已在 `MybatisPlusConfig` 注册 `PaginationInnerInterceptor(MYSQL)`，
   父 pom 加入 `mybatis-plus-jsqlparser`（本地仓库已有 3.5.17）。
3. **本地容器误连线上库**：镜像内自带 `/opt/llmai/.env`（线上 TiDB），`application.yml` 的
   `optional:file:.env` 会加载它，且实测其优先级高于 `environment` 注入的环境变量。
   已在 `docker-compose.test.yml` 保留 local.env 挂载顶掉它，并用命令行参数（优先级最高）
   指定 `--spring.datasource.url` / `--spring.data.redis.host` 为 host.docker.internal。
   修复后 Redis 连接错误归零，禁用后会话清理实测删掉 2 个会话。

**异常记录**：
1. `detailMasksSensitiveFields` 断言失败 1 次——实现脱敏正确（18 位保留首尾各 4 位 = 中间 10 个星号），
   是测试期望值写错，已修正。
2. 容器级测试 `AgentConfigBootstrapTest` 2 例失败（`httpGet` 工具、agent 描述文案断言），已验证为改动前
   即存在的基线失败，与本次无关。
3. 本地联调时 `.env` 指向线上 TiDB 导致 TLS 证书链校验失败，改用 local.env 的 3307/6387 容器，通过
   `-Dspring.datasource.url=...useSSL=false` 覆盖。
4. **交付容器被误停 1 次**：测完按「测试完关闭端口」惯例执行了 `docker compose down`，把交付容器也收掉了。
   后续规则：交付形态是「能够运行的服务」时，只清理自己临时起的容器/进程，不动交付容器；
   验证收尾只关闭本地临时进程占用的端口。

**回顾总结**：
- 凭规范字面（「测试完关闭端口」）执行而没区分「临时验证进程」与「交付容器」，是本次返工的根因；
  收尾前应先明确本次交付物的形态（代码 / 镜像 / 运行中的服务）。
- 排查容器问题时先用 `docker exec` 直连验证（TCP/RESP 握手）区分网络与配置，比反复看应用日志快；
  本次由此定位到「镜像内自带线上 .env 且 ConfigData 优先于环境变量」。
- 三个真实缺陷（禁用后旧 token 可用、分页插件未注册、容器误连线上库）都是靠容器实测发现，
  单元测试均未覆盖——后续涉及鉴权/持久化的改动必须带一次端到端实测。

---

## 2026-07（MinIO 对象存储接入）

**需求**：系统接入本地 Docker MinIO（silo 容器，9000/9001）；要求存储层可替换（后续可能换其他对象存储）；上传需在数据库留记录。对应方案 C：

- 存储抽象：`FileStorage` 接口 + `LocalFileStorage`（默认）/ `MinioStorage`（S3 协议，换 R2/AWS S3 只改配置，换 OSS 加实现类），`storage.type=local|minio` 切换
- 图片链路：生成图 / 聊天上传图写 MinIO，`GET /api/ai/images/{fileName}` 从存储读（本地兜底存量）；图生图参考图统一走 `FileStorage`
- 上传记录：新表 `file_records`（对象 key、来源 ai_chat_upload/ai_image_generate/api_upload、上传人、桶、大小、content_type、状态 active/deleted）
- 管理 API：`/api/storage/**`（上传/下载/列表/删除/连通性检测），Swagger 独立分组 `storage`，二进制下载不套三段式

**状态**：进行中（开发+验证完成，剩文档；已提交 e3c1851）

- [x] 需求调研与方案确认（MinIO 容器就绪、依赖选型 minio 8.5.17）
- [x] 存储抽象层（llmai-file：接口 + 本地/MinIO 实现 + 配置 + 单测）
- [x] 上传记录表（schema.sql + migration + Entity/Mapper，活库已建表）
- [x] 管理 API（StorageController + 单测 11/11）
- [x] 图片/聊天上传链路接入（ImageTools / AiImageController / AiRouterController）
- [x] 全量单测 + 构建 + 容器部署 + curl 验证（minio 实测：info/upload/list/download/delete 全通 + file_records 落库）
- [x] 文档（设计说明 + docs/frontend 前端需求 + README/AGENTS 索引）
- [x] git 提交（e3c1851）

**验证结论（容器实测）**：
- 容器启动：`✅ 已加载 .env` + `MinIO 桶就绪` + `Started AppApplication`
- info → `{type:minio, reachable:true}`；上传 → MinIO 真实落对象 + file_records 审计行；
  下载回读一致；删除 → 对象消失 + 审计行逻辑删（status=deleted）
- 顺手修复：Dotenv 注册路径（.env 从未加载 / JWT_SECRET 为空的根因）、
  findEnvFile 优先 local.env（避免宿主机误读线上 .env）、ProcessService 条件装配、
  download/delete 改 query 传 key、local.env 宿主机地址 + compose 容器内覆盖

---

# MES 模块补全任务（已暂停，等待用户确认是否继续）

## 任务目标
根据 `docs/modules/llmai-mes.md` 补全接口和数据字段，实现从基础 CRUD 到完整生产流程的闭环。

## 进度追踪
- [ ] 阶段 1：基础漏洞修复
    - [ ] 创建记录时自动填充 `planner_id` / `inspector_id`
    - [ ] 强化 `PUT` 接口的状态机校验
- [ ] 阶段 2：报工流水功能实现
    - [ ] 创建 `mes_work_order_reports` 表
    - [ ] 实现 `POST /api/mes/work-orders/{id}/reports` (报工并累加工单数量)
    - [ ] 实现 `GET /api/mes/work-orders/{id}/reports`
- [ ] 阶段 3：异常上报功能实现
    - [ ] 创建 `mes_work_order_exceptions` 表
    - [ ] 实现 `POST /api/mes/work-orders/{id}/exceptions` (上报并暂停工单)
    - [ ] 实现 `GET /api/mes/work-orders/{id}/exceptions`
- [ ] 阶段 4：完工审核与返工流程
    - [ ] 调整工单状态机：`in_progress` -> `pending_review` -> `completed`
    - [ ] 实现 `POST /api/mes/work-orders/{id}/review`
    - [ ] 实现 `POST /api/mes/work-orders/{id}/rework` (状态回退及轮次记录)
- [ ] 阶段 5：自检与验证
    - [ ] 补全单元测试
    - [ ] 验证接口三段式响应

---

## 2026-12（接入 Qdrant 向量 RAG 并对接 Agent）

**需求**：接入 Qdrant 向量 RAG，并且对接 agent（团队任务 #1，backend 执行）。
**设计要点**：新增 `llmai-rag` 模块（Qdrant REST + embedding 抽象 + 切片 + 知识库/文档服务 + Agent 对接件）；
向量/切片正文放 Qdrant，元数据入 MySQL（`rag_knowledge_bases` / `rag_documents`）；
Agent 侧两种对接：`rag-metadata.knowledge-bases` 自动注入 system 提示词 + 自动绑定 `knowledgeSearch` 工具；
RAG 不可用时检索返回空、聊天链路不受影响。

**状态**：进行中（开发 + 单元测试 + 容器实测完成，待用户确认验收）

- [x] 需求调研（llmai-agent 运行时、ToolFactory/@AgentTool、AgentBuilder、LlmChatClient 消息拼装）
- [x] 新增模块 `llmai-rag`（pom + 根 pom 模块/依赖管理 + app 依赖）
- [x] 向量层：`QdrantClient`（建集合/写点/检索/删点/删集合/统计/健康，兼容新版 query 与旧版 search）
- [x] 向量化：`EmbeddingClient` + `OpenAiEmbeddingClient`（OpenAI 兼容）+ `HashEmbeddingClient`（本地零依赖）
- [x] 切片：`TextChunker`（段落装箱 + 超长段落重叠硬切 + 条数上限截断）
- [x] 服务：`RagKnowledgeBaseService` / `RagDocumentService` / `RagRetriever`（入库失败补偿、检索失败降级）
- [x] Agent 对接：`ContextAugmenter` 扩展点（llmai-agent）+ `RagContextAugmenter` + `RagTools` + `RagAgentToolBinder`
- [x] 表结构：迁移脚本 `007_rag.sql` + `schema.sql` 同步，活库（llmai_flowable_test）已建表
- [x] 接口：`/api/rag/**`（登录）+ `/api/admin/rag/**`（ADMIN），Swagger 分组「AI 知识库（RAG）」
- [x] 配置：`llm.rag.*`（application.yml）+ `.env.example` / `local.env` 增加 QDRANT_/EMBEDDING_ 键
- [x] 单测：llmai-rag 55/55，llmai-agent 全量通过（新增 ContextAugmenterTest 3 例）
- [x] 容器实测：建库→入库→检索→上传→删文档→删库→权限校验全部通过；真实 Agent 对话验证 system 消息含检索片段
- [x] 文档：`docs/modules/llmai-rag.md`、`docs/frontend/RAG_KNOWLEDGE_BASE_REQUIREMENT.md`、README/llmai-agent.md 索引

**实测发现的真实缺陷（已修复）**：
1. **逻辑删除后重建同名知识库撞唯一键（500）**：`uk_rag_knowledge_bases_code` 仍被删除行占用。
   已改为「连 deleted=1 一起查，命中则复活历史行」，并补单测。
2. **YAML 数组绑定成 `{0=..., 1=...}` 的 Map**，导致 `knowledge-bases` 解析不出知识库。
   已在 `RagRetriever.knowledgeBasesOf` 兼容 Collection / Map / 逗号字符串，并补单测。
3. **AgentBootstrap 丢掉 yml 的 `rag-metadata`**（既有缺陷）：已在 `AgentBootstrap` 补 `.ragMetadata(...)`。
4. **`knowledgeBasesOf` 的 Map 分支依赖 HashMap 迭代顺序（2026-12-04 验收复核发现）**：
   团队助手报告的 55/55 通过是偶然命中，独立重跑时 `parsesKnowledgeBasesFromMetadata` 失败
   （实际 `[kb2, kb1]`，期望 `[kb1, kb2]`），属于 flaky。已改为按 YAML 索引键数值升序排序后再取 value；
   修复后 `mvn -o -pl llmai-rag test` 稳定 55/55 通过。
5. **接口返回 `Result<List<Map<String, Object>>>`（违反"禁止 Map 当返回类型"规范）**：
   `GET /api/rag/knowledge-bases` 已改为强类型 `RagDtos.KnowledgeBaseOption(id, code, name, description)`，
   前端需求文档同步补 `id` 字段。
6. **NVIDIA 不对称模型缺 `input_type` 导致 422（2026-12-04 接入 NVIDIA 检查发现）**：
   `EMBEDDING_MODEL=nvidia/nemotron-3.5-embed-1b` 配置后无法向量化，根因是该模型是不对称嵌入模型，
   网关要求显式 `input_type=passage/query`，而 `OpenAiEmbeddingClient` 之前不传。已新增 `llm.rag.embedding.input-type`
   配置并透传；实测带 passage 文本/图片均返回 2048 维。
7. **新增图片入库能力**：`POST /api/admin/rag/knowledge-bases/{code}/documents/images`，
   整张图片按 1 个切片入库，base64 data URI 喂多模态嵌入模型，payload 存图片引用。
   注：当前账号 NVIDIA 官方视觉嵌入模型（llama-3.2-nemoretriever-1b-vlm-embed-v1 / nvclip）均 404，
   需单独授权才能生产级图片语义检索。

**异常记录**：
1. 首次 app 打包后容器实测仍是旧代码（`mvn -pl app package` 未重建 fat jar，`BOOT-INF/lib` 内旧 llmai-rag）
   → 改用 `mvn -pl app clean package` 后生效；后续模块改动要连带 `install` 被依赖模块 + `clean package`。
2. app 模块 `AgentConfigBootstrapTest` 2 例失败（httpGet 未绑 blogAgent、imageAgent 描述文案），
   与 task.md 已记录的基线失败一致，非本次引入。
3. 全量 `mvn -pl app -am test` 的 8 个 Spring 容器测试因 `.env` 指向线上 TiDB 出现 TLS 链校验失败（既有环境问题）；
   用 `-Dspring.datasource.url=...127.0.0.1:3307...useSSL=false` 覆盖后容器可正常加载。
4. 验收复核发现 `llmai-rag` 55 例中 1 例 flaky（Map 顺序），见「实测发现的真实缺陷 4」；已修复并重跑通过。
   教训："跑过一次通过"不等于稳定，涉及集合迭代顺序的用例必须多跑几次或用确定性实现。
5. **不应在宿主机裸跑 java 测 app（AGENTS.md 已加规范，2026-12-04）**：第一次我直接在宿主机 `java -jar` 起 app，
   与容器 8081 端口重叠、且打的还是旧代码，走了弯路。项目已有交付容器 `llmai-test-app` + docker-compose.test.yml，
   应用启动/端到端测试应在 Docker 镜像里做：先 `mvn -o -DskipTests -pl app -am clean package`，
   再 `docker build -f deploy/Dockerfile.test -t llmai-app:test app/target`，
   最后 `docker compose -f deploy/docker-compose.test.yml up -d`。
6. **容器内连宿主机 Qdrant 必须用 host.docker.internal**：local.env 的 `QDRANT_URL=http://127.0.0.1:6333`
   在容器里指向容器自身，连不上宿主机 Qdrant，建库报 `ConnectException`。已在 docker-compose.test.yml 的
   command 里补 `--llm.rag.qdrant.base-url=http://host.docker.internal:6333`（命令行参数优先级最高）。

**NVIDIA 端到端实测（2026-12-04，容器 llmai-test-app + 宿主机 qdrant/mysql8）全通过**：
- 建库 `e2e-kb`：vectorSize=2048（nemotron-3.5-embed-1b 实测维度），embeddingModel 正确；
- 文本入库（员工手册，1 切片）+ 图片入库（PNG base64，1 切片，sourceType=image，sourceKey 存文件名）；
- 检索："年假几天"命中文本（score≈0.48）、"病假"命中、
  跨模态检索"年假"命中 2 点（文本+图片，图片≈0.53/文本≈0.49），证明文本/图片同一向量空间；
- 健康检查：enabled=true、qdrantReachable=true、embeddingDimension=2048；
- 文档列表含图片文档（sourceType=image）与文本文档；
- 清理：删库后 Qdrant 集合删除、MySQL 物理删 `rag_knowledge_bases`/`rag_documents` 中 `e2e-kb` 数据、/tmp 样例已删。

**收尾**：测试用的临时 Qdrant 容器（llmai-qdrant-test）、8092 端口进程、/tmp 日志与上传样例均已清理；
`rag_knowledge_bases`/`rag_documents` 测试数据已物理清理；交付容器 `llmai-test-app` 保持运行（新镜像）。


## 2026-12-07：多级审批流程全面测试（离职多级审核）

**需求**：参照 my-world 的 flowable-example.md，构造一张不含会签的多级审批流程图，
做后端全面集成测试（发起→多级审批→网关分支→驳回回流→结束）。图逻辑整理为清晰等价结构。

**进度**：已完成（测试阶段发现并修复 2 个问题）

- [x] 简单流程基线验证：`simpleEnd` 实例 80587/SE-2 均走到结束节点（finished=true，末节点「结束」），平台本身可正常结束
- [x] 简单多级 `resignationTest`：通过分支 80005 走通；人事驳回 80032 回流到主管
- [x] 复杂流程 `resignComplex`：主管会签(2人) + 并行3分支(人事/财务/交接会签3人) + 多排他网关 + 汇聚；全通过实例 80317 finished=true
- [x] 主管会签驳回实例 80428：走到「审批驳回结束」，finished=true

**测试发现的问题（已处理）**：
1. 并行汇聚卡死：`resignComplex` 中三条分支的排他网关各有 2 条出口指向同一个并行汇聚 join，
   Flowable 无法汇聚，流程静默卡死（无任务、finished=false）。对照实验（无排他网关的并行汇聚）正常。
   → 根因是 BPMN 建模问题。已在后端新增 `BpmnProcessValidator`，部署时拦截此类结构并返回明确中文错误。
2. 配置一致性：网关条件引用的结果变量名必须与节点 result_variable 一致；`handoverApproved` 未配置曾导致
   `Unknown property used in expression` 500。→ 属配置问题，已记录到文档。
3. 任务列表看不出所属流程图：`GET /tasks` 的 TaskResponse 只有 processDefinitionId（key:版本:部署ID）。
   → TaskResponse 增加 `processDefinitionName`，前端任务表格新增「所属流程」列显示流程名称。

**验证**：llmai-flowable 123 个单测全通过（含新增 BpmnProcessValidatorTest 2 例）；镜像重建后容器实测：
卡死结构部署返回 400 + 明确错误；合法简单流程部署+审批走到结束节点；任务接口返回流程名称。

**遗留**：本次构造的测试流程/实例/节点配置（resignComplex、resignationTest、simpleEnd、joinTest 等）仍在测试库，待清理。

## 2026-12-07：流程实例列表 + 流程图历史高亮

**需求**：任务管理只显示待办，已结束流程在界面完全看不到；用户要求能看到已走完的流程及其流程图路径。

**进度**：已完成
- [x] 后端新增 `GET /api/flowable/process-instances`（历史表分页，流程名称等字段，状态：进行中/已完成/已终止）
- [x] 后端 `DiagramResponse` 增加 `completedActivityIds`（已走过的历史节点，供流程图着色）
- [x] 前端新增「流程实例」tab（流程名称/业务Key/发起人/时间/状态 + 流程图/进度按钮）
- [x] 前端流程图对走过的节点标绿色（当前节点仍橙色），已结束流程也能看到完整路径
- [x] 浏览器实测：界面能看到已完成的「简单结束测试」，流程图整条路径绿色高亮，截图已存前端 docs/screenshots/

**验证**：llmai-flowable 125 个单测全通过；容器实测接口返回 15 条实例（含多条已完成）；
前端 pnpm build 通过；Playwright 实测截图确认。

**环境备注**：测试镜像 llmai-app:test 因 Dockerfile.test 的 `FROM llmai-app:test` 自引用累积到 10.3GB，docker build 卡住；
本次通过 docker cp 替换容器内 jar + docker restart 完成验证。后续需修复该 Dockerfile 用干净基础镜像。

## 2026-12-07：清空流程数据 + 接收任务/网关/子流程重新测试

**需求**：用户要求清空所有流程相关数据，针对接收任务(receiveTask)、网关、子流程重新端到端测试。

**进度**：已完成
- [x] 清空 llmai_flowable_test 中 33 张 ACT_*/flowable_* 表（保留 ACT_GE_PROPERTY 引擎元数据）
- [x] 构造流程 `gatewayAdhocTest`：开始→发起申请→排他网关(通过/驳回)→receiveTask→特设子流程(A/B)→通过结束；驳回→驳回结束
- [x] 通过分支实例 87505 全流程 200：网关通过、receiveTask 触发(waitSignal)、子流程约束拦截(未完成时 complete 返回400)、执行活动A/B、完成子流程、finished=true 末节点「通过结束」
- [x] 驳回分支实例 87537：网关驳回走到「驳回结束」finished=true；结束后触发 receiveTask 返回 404
- [x] 前端界面验证：流程实例 tab 只显示清库后的 2 条实例；通过实例流程图整条通过路径绿色高亮、驳回路径不高亮；截图存前端 docs/screenshots/

**发现/记录**：
1. adHocSubProcess 的 completionCondition 必须是子元素且位于 userTask 之后（放属性/schema 报错 500）——建模约束，非平台 bug。
2. 前端流程图高亮对「驳回实例只绿驳回路径、通过实例只绿通过路径」表现正确，网关分支区分清晰。

## 2026-12-07：补全部署校验器 + 复杂流程测试（防止不可用流程部署成功）

**需求**：用户明确要求——前端绘制时拦不住可以接受，但"不能使用的流程绝对不能部署成功"；同时要一个真正复杂的测试流程。

**进度**：已完成
- [x] 补全 BpmnProcessValidator：新增"并行分支流向普通结束事件(非terminate)导致汇聚卡死"校验；
  terminate 结束事件视为正确建模不拦截
- [x] 补 2 个单测（普通结束拦截 / terminate 放行）；全模块 127 个测试通过
- [x] 复杂流程 complexApproval 部署成功：会签×2(主管/交接) + 并行3分支 + 5排他网关 + 接收任务 + 特设子流程 + 多结果变量
- [x] 通过实例 90190 全走通 finished=true 末节点「通过」；驳回实例 90305 人事驳回→terminate 结束，finished=true 无残留任务、未卡汇聚
- [x] 校验器实测：卡死结构(resignComplex 多出口指向汇聚)返回400；仅"提前结束"问题的流程也返回400且提示明确
- [x] 前端截图：复杂流程实例列表 + 通过实例全路径绿色高亮，存前端 docs/screenshots/

**关键结论**：
- 用户要求"不能用的流程绝对不能部署成功"已落实：部署前校验拦截两类卡死结构（多出口指向汇聚、分支普通结束导致汇聚等不齐），
  错误信息明确指出问题节点和修正方法（改用终止结束事件）。
- 终止结束事件(terminateEventDefinition)是并行分支驳回的正确建模：会终止整个实例，其他分支 token 消失，汇聚不会卡死。

## 2026-12-07：负责人显示用户名 + 知会抄送改成用户下拉

**需求**：用户指出界面上两处反人类设计——①任务管理「负责人」列显示数字用户 ID；②「知会抄送」接收人要手填用户 ID 逗号分隔，应改成下拉选用户名。

**进度**：已完成
- [x] 后端 TaskResponse 增加 assigneeName（复用 ProcessUserNameResolver）；127 单测通过
- [x] 前端任务表格负责人列显示姓名（无姓名回退 ID）
- [x] 知会抄送接收人改成多选下拉（复用 /assignee-options 用户选项，显示用户名）；字典文案同步改为「接收人（可多选）」
- [x] 浏览器实测：负责人列显示 t_clerk/test 等姓名、知会抄送下拉列出真实用户名；截图存前端 docs/screenshots/

## 2026-12-08：修复 Agent 请求超时完全不重试

**需求**：日志 `子 Agent blogAgent 执行失败`（logs/app.log:2578）显示 `SocketTimeoutException: timeout` 后直接失败。用户要求超时要重试：请求前记录当前模型到重试列表 → 先用 `openrouter/free` 重试 → 失败后回切请求前模型 → 最多两次（可配置）。

**进度**：已完成
- [x] 根因：`DefaultModelRouter.nextFallback` 要求当前模型在 `fallback-models` 列表中才返回下一个；主模型 `MiniCPM-V-4.7-35B-A3B` 不在列表里（只有 openrouter/free）→ 返回 null → `requestWithFallback` 直接抛，完全不重试
- [x] `LlmChatClient.requestWithFallback` 改为重试序列编排：`buildRetryConfigs(original, fallbacks, maxAttempts)` 生成 [备用首选, 原模型回切]，逐个重试，全失败抛最后一个异常；`callModel` 抽出公共请求
- [x] 配置 `llm.retry-max-attempts`（默认 2，顶层 AgentConfigProperties）；application.yml 显式写出
- [x] 新增 LlmChatClientRetryTest 6 例（备用+回切顺序/原模型不在列表仍重试/无备用仅回切/次数 1/0/备用同名去重）；llmai-agent 全量 323 测试通过
- [x] 文档更新：AGENT_RUNTIME_DESIGN、llmai-agent 模块文档、排障文档 F8（补充根因与修法）
- [x] 容器实测：`mvn package` → 覆盖 llmai-test-app 容器 jar → 重启 → Started AppApplication（69s），无配置绑定错误；health 接口 401 说明安全拦截正常
- [ ] 未做真实超时端到端复现：触发需真实大模型 300s 超时或改容器内 baseUrl（会污染验证环境且规划阶段也依赖模型），由单测覆盖重试序列逻辑

## 2026-12-08：排查 IDEA 大量依赖漏洞标记 + 增加 OWASP 漏洞检查插件

**需求**：用户截图显示 IDEA 对 SecurityConfig.java 引入的依赖标出大量 H/M 漏洞（spring-core 7.0.8 / jackson 2.21.4 / netty 4.2.15 等），并给出 CVE-2026-47842 链接（JetBrains + Mend 数据源），要求增加一个漏洞检查依赖做权威核对。

**进度**：进行中
- [x] 调研：项目使用 Spring Boot 4.1.0 BOM，被标红版本全部是 BOM 指定的最新版（spring-framework 7.0.8、jackson-bom 3.1.4 等），项目无 OWASP 插件；判断 IDEA 内置漏洞库（Mend 源）数据滞后/误报可能性大
- [x] 根 pom 的 pluginManagement 增加 org.owasp:dependency-check-maven:12.2.2，配置 failBuildOnCVSS=9 / HTML 报告 / skipTestScope；**不绑定生命周期**，手动执行 `mvn -pl app org.owasp:dependency-check-maven:check`，避免每次构建下载漏洞库
- [x] `mvn -N validate` 通过（pom 有效）
- [ ] 首次权威扫描进行中：NVD 库 44 万条记录下载中，完成后核对真实漏洞并对比 IDEA 标记（结果待补）

### 权威扫描结果（2026-12-08 完成）
- [x] 首次 NVD 全量下载约 50 分钟（44 万条，落盘 ~/.m2/repository/org/owasp/dependency-check-data/11.0/ 约 1~2GB），扫描完成
- [x] **结论：IDEA 标红不是纯误报**，确有一批 2026 年新 CVE 命中当前依赖（Spring Boot 4.1.0 BOM 旧版）：
  - spring-core 7.0.8：CVE-2026-47890(7.0.0-7.0.8 受影响) 等 6 个 9.1~9.8
  - tomcat-embed-core 11.0.22：CVE-2026-53434/65182/65905 等 8 个 9.1~9.8
  - netty-transport 4.2.15：CVE-2026-56817/56820/75595（修复版 4.2.17+）
  - kotlin-stdlib 2.3.21：CVE-2026-53914（修复版 2.4.20，影响构建缓存反序列化）
  - spring-security 7.1.0：CVE-2026-59270（描述里的受影响范围是 5.x，疑似 CPE 误匹配，待确认）
  - swagger-ui 5.18.2 内置 DOMPurify 3.1.6：CVE-2026-144292/116803(10.0)
- [x] **升级路径**：Spring Boot 已发 4.1.3，其 BOM 管理版本正好覆盖修复——spring-framework 7.0.11 / tomcat 11.0.27 / netty 4.2.20（kotlin 2.3.21 未跟进）。
  **待用户决定**：是否将 `<spring.boot.version>` 4.1.0 → 4.1.3（需全量回归 + Docker 容器验证）。
  不单独覆盖传递依赖版本，避免破坏 BOM 一致性。

## 2026-12-08：修复可修复的依赖漏洞（用户决定）

**需求**：用户确认——①NVD 本地 Docker 镜像方案先记录不实施（日常用本地缓存 + 建议配 NVD_API_KEY）；②优先修复扫出来可修复的漏洞。

**进度**：进行中
- [x] 第一步（本次）：Spring Boot 4.1.0 → 4.1.3（BOM 连带修复 Spring Framework 7.0.11 / Tomcat 11.0.27 / Netty 4.2.20）。验证：用阿里云镜像加速编译/打包成功；全量单测 931 个中 2 个失败为预存的 AgentConfigBootstrapTest 配置断言不一致（与升级无关）；Docker 容器 Started AppApplication(56.7s) + HikariPool 启动 + MinIO 桶就绪 + 接口 401 正常；重新扫描确认 Spring/Tomcat/Netty 高危 CVE 全部消失，仅剩 Kotlin 与 swagger-ui
- [ ] 第二步（待评估）：Kotlin 2.3.21 → 2.4.20（Boot 4.1.3 BOM 未跟进，需单独覆盖 version，风险较高）
- [ ] 第三步（待评估）：swagger-ui 内置 DOMPurify 3.1.6（springdoc 2.8.4 → 更新版？）
- [ ] 待确认：spring-security 7.1.0 的 CVE-2026-59270（描述受影响范围 5.x，疑似 CPE 误匹配）
- [x] NVD 本地 Docker 方案：已调研（插件支持 nvdApiEndpoint/nvdDatafeedUrl 指向本地容器），记录不实施

### 漏洞修复第二轮结果（2026-12-08）
- [x] swagger-ui/DOMPurify：尝试 springdoc 2.8.4→2.8.16/2.9.0 均**不兼容 Spring Boot 4.1.3**（NoClassDefFoundError: WebMvcProperties，Boot 4 改了自动配置包路径）；已回退 2.8.4，系统恢复（AppApplicationTests 通过）。保留 app/flowable pom 改用 `${springdoc.version}` 的统一版本管理小改进（值不变）
- [x] DOMPurify 残留判定：CVE-2026-144292/116803 需 DOMPurify 3.5.0/3.4.17；swagger-ui 5.18.2 内置 3.1.6。但 **application-prod.yml 已关闭 springdoc api-docs 与 swagger-ui（enabled: false）**，生产不可触达，仅 dev 理论风险 → 不强升，记录为残留
- [x] Kotlin 残留判定：CVE-2026-53914 是 Kotlin **构建缓存元数据**反序列化（编译器构建期），实际 jar 是 okhttp 传递的 kotlin-stdlib 运行时库不含该逻辑；Boot 4.1.3 BOM 仍锁 2.3.21，强升 2.4.20 破坏 BOM 一致性 → 判定误报，不升级
- [ ] 最终验证：全量单测（预期 2 个预存 AgentConfigBootstrapTest 断言失败）+ 容器启动
- [x] 最终验证：全量单测 931（2 个预存 AgentConfigBootstrapTest 断言失败，与升级无关）；mvn package 成功；Docker 容器 Started AppApplication(145s) + HikariPool 启动正常；容器已停止

## 2026-12-09：修复 agent 超时重试仍失败（备用模型配置错误）

**需求**：日志 `子 Agent blogAgent 执行失败`（logs/app.log:2650）显示重试机制生效但仍失败，用户追问原因。

**进度**：进行中
- [x] 根因：重试本身正常工作（日志有 1/2、2/2 次重试），但 `fallback-models: openrouter/free` 是无效配置——当前网关 `developer.amd.com.cn/radeon` 的模型列表（/models，共 16 个）里根本没有 openrouter/free 或任何 free 模型，切备用必然 404；回切主模型又 60s 超时（dev read-timeout=60s）。重试只是把失败从 1 次变 3 次
- [x] 实测网关可用模型：DeepSeek-V4-Flash（HTTP 200 / 1.7s / 支持 tools）；选定为 fallback
- [ ] 修复：application.yml fallback-models: openrouter/free → DeepSeek-V4-Flash；修正 LlmChatClient.copyWithModel 注释（fallback 必须同网关可用）
- [ ] 验证：单测 + 编译 + Docker 容器启动

**进展（2026-12-09）**：
- [x] 跨供应商 fallback 实现：AgentConfigProperties.Fallback(llm.fallback.*) + LlmChatClient.resolveFallbackConfig/buildRetryConfigs 第4参；第一次重试用独立 baseUrl/apiKey/model，第二次回切原模型
- [x] .env / local.env 配 LLM_FALLBACK_*（ModelScope / deepseek-ai/DeepSeek-V4.1-Flash-1017，gitignore 不入库）；application.yml 加占位符
- [x] BlogTools 冗余问题：删除 BlogTools.java（4 个提示词模板工具 writeBlog/polishText/generateTitle/generateSummary 返回的 prompt 与 system-prompt 重复且冲突）；IntentRouter 路由提示词规则 6 改为"写作类 → blogAgent"
- [x] 配置分层纠正：主配置 application.yml 删除 blogAgent 块（环境差异配置不该放公共配置）；dev 的 blogAgent 改为完整定义（system-prompt + httpGet/图片工具，去掉已删除的 4 个写作工具）
- [x] 验证：YAML 三文件 ruby 解析通过；llmai-agent 324 测试全过（0 失败/0 错误/12 跳过）；app 编译通过
- [x] 还原他人改动的 AppApplication.java（未混入提交）

## 2026-12-09：修复 Spring 启动 BeanPostProcessorChecker 警告

**需求**：用户反馈启动时约 6 条 `Bean 'xxx' is not eligible for getting processed by all BeanPostProcessors` WARN（agentCoreConfig/jacksonConfig/objectMapper/ToolCacheProperties/AgentConfigProperties/toolFactory），追问原因。
**进度**：进行中
- [x] 根因：BeanPostProcessor `AgentToolAnnotationProcessor`（@Component）用构造器注入 ToolFactory + ObjectMapper；Spring 必须先创建 BPP 再创建普通 bean，导致 BPP 的依赖链被提前初始化，未经过完整 BPP 处理。所有 6 条 WARN 都指向它
- [ ] 修复：构造器参数加 @Lazy（项目已有 TodoAutoConfiguration(@Lazy ToolFactory) 先例），打破提前实例化链
- [ ] 验证：编译 + Docker 启动确认 WARN 消失

## 2026-12-09：AGENTS.md 补充 Spring 容器启动常见错误规范

**需求**：把 Spring 启动期常见错误（循环依赖、BeanPostProcessor 提前初始化等）的验证规则写入 AGENTS.md。
**进度**：已结束（待用户确认）
- [x] 新增「Spring 容器与启动规范」章节，覆盖：循环依赖、BeanPostProcessor 提前初始化、@PostConstruct 顺序、Bean 名称冲突、@Configuration 自调用、组件扫描、事务/AOP 失效
- 不写配置绑定/全局配置相关内容（用户明确不需要）
- [x] 速查清单补充对应勾选项
- 验证：章节编号 一~八 连续；markdown 结构正常（纯文本 diff，无需编译）

## 2026-12-09：AGENTS.md 补充「启动禁止严重 WARN/ERROR」要求

**需求**：用户要求“项目启动，禁止出现严重的 WARN 和 ERROR”。
**进度**：已结束（待用户确认）
- [x] 收紧 7.6 启动验证要求：零严重 WARN/ERROR 为硬性门槛，列举当前日志中已知严重项（重复注册 Agent、Mapper 扫描失败、CglibAopProxy final 方法、BeanPostProcessorChecker 等）与可接受的良性提示
- [x] 速查清单补充对应勾选项
- 验证：章节结构 7.1~7.6 连续；纯文档改动无需编译；外部反复改动的 AppApplication.java 已还原未混入

## 2026-12-09：日志按级别拆分 error / warn

**需求**：把 error 日志和 warn、error 日志分开，便于排查启动告警。
**进度**：进行中
- [x] 调研：当前 logback-spring.xml 只有单一 FILE appender（app.log 全量混写），logs/ 已被 gitignore
- [x] 新增 error.log（仅 ERROR）、warn.log（仅 WARN）两个 RollingFileAppender（LevelFilter 精确级别，避免重复写入）；app.log 保留全量兼容现有文档/脚本
- [x] 静态验证：XML 解析通过
- 未验证：容器启动后三文件实际落盘（用户此前叫停过打包容器，本次未擅自启动）
- 进度：已结束（待用户确认；若需求是三文件互斥即 app.log 不含 WARN/ERROR，需改方案）

## 2026-12-09：消除启动期"重复注册"WARN 误报

**需求**：三条 `Agent xxx 已存在，执行覆盖注册` WARN 经定位为启动期合法的功能增强重建（AgentBootstrap 绑工具、RagAgentToolBinder 绑 knowledgeSearch），纯内存操作、耗时可忽略（日志间隔 1~3ms）。用户选择方案 2：降低日志级别。
**进度**：已结束（待用户确认）
- [x] 定位来源：AgentBootstrap.java:220（systemAgent/chatAgent 自动绑工具）、RagAgentToolBinder.java:58（financeAgent 绑 knowledgeSearch）
- [x] 分析：重建=几个小对象分配 + ConcurrentHashMap 一次写，无 IO/DB/网络；幂等闸门保证只发生一次
- [x] 修复：AgentRegistry.registerOrReplace 覆盖日志 WARN → INFO，文案改清晰（覆盖是预期行为）
- 验证：用户明确此类日志级别改动无需重启验证；无测试断言该日志文案（已 grep 确认）

## 2026-12-09：CGLIB ObjectMapper final 方法 WARN（已知问题，暂不处理）

**现象**：启动日志 `CglibAopProxy - Public final method [ObjectMapper.readValue/addMixInAnnotations] cannot get proxied via CGLIB`（13:53 起出现）。
**根因**：上一轮为消除 BPP 提前初始化告警，给 `AgentToolAnnotationProcessor` 构造器的 ObjectMapper 加了 `@Lazy`；Spring 对具体类 @Lazy 注入用 CGLIB 生成代理，final 方法无法被代理，故告警。时间线佐证：加 @Lazy 前（07:54~13:30 启动）无此 WARN，之后（13:53~14:15）每次都有。
**影响**：功能正常——final 方法调用仍转发给真实 ObjectMapper，此处也不需要代理增强。
**决策**：用户选择先不管（方案 C）。
**后续可选修复**：去掉 ObjectMapper 的 @Lazy（可能让 BPP 告警回归）；或改 BeanFactoryAware 按需取依赖（最彻底，无代理副作用）。
**进度**：已记录，不修改代码。

## 2026-12-09：前端集成工具调用（浏览器 Agent）新任务

**需求**：重构前端 Agent,后端只做中转（调模型 API、返回结果），不做角色定义、不在 loop 里等前端回调；前端负责 Agent 管理与工具执行；后端提供工具清单（后端 MCP/指定函数/知识库查询）给前端；前端 Agent 为全局能力,可在任意模块复用（流程图自动补 XML/表单初始值等）。
**旧版问题**：`/api/ai/chat` → pendingToolCalls → 前端执行 → `/api/ai/chat/tools/callback` → 后端 `conversationService.resume()` 从 Redis 恢复会话继续推理（后端 loop 等前端，不合理）；浏览器工具调用版效果不理想。
**进度**：思考方案中（用户要求先说思路，暂不写码）
- [x] 调研旧机制：AiRouterController.chat/toolsCallback、AgentToolAnnotationProcessor FRONTEND 工具、前端 agent-tool-executor.executePendingTools（while 循环 callback）
- [x] 输出初版方案供用户确认
- [x] 结合前端 my-world + 后端 llmai-parent 做可行性分析（后端底层能力/前端工具生态/状态方案均核实）
- 进度：可行性分析中

### 多模块接入补充分析（univer/flowable/oa/mes）
- 前端四模块均存在清晰注入点：univer 有 UniverContext + univer-api（setRangeValues/setCellValue/createWorkbookFromSnapshot 等）；mes 有 MesDrillDownContext + 三个表单 hook（use-work-order-form 等均已有 fill/field dispatch）；flowable 有 BpmnViewerRef.saveXML/importXML；oa 有 create/edit-*dialog 表单
- 结论：可行性提高——自动填表/生成内容都能通过现成 API 注入，无需大改模块
- 新增风险：工具 handler 的注册/注销生命周期（模块卸载后悬空引用）；四模块工具 schema 需统一规范

### 全局 Agent（浏览器 Agent）设计决策汇总（用户已确认）
1. 当前模块按 Next.js 路由自动推断，store 存 activeModule
2. 业务能力按模块硬隔离：OA agent 只能调 OA 工具、MES 只能调 MES 工具（businessHandlers 按 module 分区，执行时只取 activeModule）
3. 组件能力跨模块可用：univer 这类组件只要页面存在即可调用（componentHandlers 按实例注册，不按模块隔离）
4. store 形态：模块级单例 + useSyncExternalStore（沿用 loading-store/theme 模式），不引入新状态库
5. 业务表单保持组件内 useReducer 不动，模块挂载时把操作句柄（fill 等）注册进 store，卸载时注销
6. 给模型的工具列表只发「当前模块业务工具 + 已挂载组件工具」
7. 页面 univer 只允许单个实例（无需多实例路由，取唯一活跃实例即可）
8. 后端只做中转：不做角色定义、不在 loop 等前端；前端持有对话状态与循环
9. 旧 /api/ai/chat + callback 保留，渐进迁移

### 2026-12-09 teams 并行尝试记录（失败，改由主 agent 实现）
- 用 teams 派 backend/frontend 两 worker 并行实现本设计，均使用 amd/Hy4-flash
- 结果：两 worker 陷入读代码循环（backend 82 次工具调用/1.9M tokens、frontend 45 次/1.1M tokens），零文件产出；frontend 的 cwd 还停在后端仓库
- 已 kill 两 worker 并 team_done；改由主 agent 自己按阶段实现
- 教训：worker 能力/上下文不足以承接跨两个仓库的大任务，任务描述过长也会加剧；后续若再用 teams 需：拆小任务、指定 cwd、要求第一步就落文件

### 2026-12-09 浏览器 Agent 后端收尾（backend2 worker）
- 状态：已结束（单测通过，未做 Docker 集成验证，按任务约束跳过）
- 核对设计文档第四章接口契约，发现并修补 4 处缺口：
  1. complete 模型异常原为 IllegalStateException → 全局兜底 500「服务器内部错误」，改为 BusinessException 502/504 可读中文提示，且不泄露模型名/key
  2. 缺超时保护（契约要求单工具超时）→ 引入隔离线程池 withTimeout，complete 120s、工具执行 60s
  3. 工具清单 source 直接取 ToolExecutor 枚举（只有 BACKEND/FRONTEND）且未排除 FRONTEND 工具 → 改为契约值 FUNCTION/KNOWLEDGE_BASE，并过滤 executor=FRONTEND
  4. 缺单条 content 长度上限与 arguments 必填参数（schema.required）校验 → 补齐（32K 上限、缺参返回 400 且不调用工具）
- 单测：BrowserAgentControllerTest 由 5 例增至 11 例，全部通过

### 2026-12-09 浏览器 Agent 阶段一~三实施完成（teams 协作）
- 后端提交 4e0dcbe（三接口+browserCallable 白名单+5 单测）、d061b06（502/504 错误码、隔离线程池超时 120s/60s、source 契约修正、参数校验、补至 11 单测）
- 前端提交 d540ad0（agent-store 单例+模块隔离/组件共享、agent-runtime 工具循环、browser-agent-api、全局面板挂 layout、MES 工单注册/注销、17 单测）
- 验证（主 agent 复核）：后端 BrowserAgentControllerTest 11/11 通过；前端 agent-browser 2 文件 17/17 通过；两端工作区干净（前端仅剩他人 admin-redis-keys.tsx 改动，未碰）
- teams 配置：backend/frontend 均用 amd/Qwen4-35B-A3B（用户指定；Hy4-flash 两次陷入读代码循环零产出，已弃用）；leader 无法运行时改模型
- 遗留：univer/flowable/oa 模块工具未接入；历史记忆/语义 JSON→合法 BPMN XML 工具属后续阶段

## 2026-12-10：浏览器 Agent 阶段四——接入 univer / flowable / oa 三模块

**需求**：延续浏览器 Agent 任务，把剩余三个模块接入（MES 已完成垂直切片）。
**进度**：进行中
- [x] 调研三模块注入点：OA 有 useLeaveForm 的 fill action；univer 有 UniverView + UniverContext 实例；flowable 有 BpmnViewerRef.reload
- [x] 实现三模块接入：oa_fill_leave（dispatch fill + ISO 时间转换 + 请假类型白名单）、univer_set_range（组件能力 setRangeValues，单实例）、flowable_load_bpmn（viewerRef.reload + 回填 key/name）；均挂载注册/卸载注销
- [x] 验证：tsc 通过；vitest 全量 94 文件 961 测试通过；pnpm build 成功
- 进度：已结束（待用户确认）
- 遗留：三模块工具在 store 已有 17 例覆盖下靠 tsc + 全量测试保障，未新增组件渲染级单测（univer/bpmn-js 依赖 DOM API，渲染测试成本高）

## 2026-12-09：修复浏览器 Agent complete 工具格式导致模型 400

**现象**：浏览器实测点"新增工单"→ 发指令 → 后端 error.log 报 `LLM request failed code:400`，网关错误 `invalid_literal expected "function" path=["tools",0,"type"]`。
**根因**：/complete 把前端扁平工具 DTO（`{name, description, inputSchema, source}`）原样透传给模型；OpenAI function calling 协议要求 `{"type":"function","function":{"name","description","parameters"}}`。
**进度**：已结束（用户确认功能基本测试通过，残留问题后续处理）
- [x] 修复：BrowserAgentController 加 normalizeTools，把扁平格式转标准格式（兼容已是标准格式的）；补单测
- [x] 验证：BrowserAgentControllerTest 12/12 通过
- 待用户重启 IDEA 后端后在浏览器重测"新增工单"指令
- 附带：error.log 按预期只收录 ERROR，拆分方案工作正常

## 2026-12-09：清理前端工具"同步到后端"死逻辑（方案 A）

**需求**：新架构工具在前端 agent-store 注册即可；旧的"前端 functionCall 注册进后端函数工厂 + POST /api/tools/sync"逻辑不需要（后端实际无此端点，按钮 404）。旧 /agent 对话页保留，故 tool-registry/builtin-tools 保留。
**进度**：已结束
- [x] 删除管理工具页"同步前端工具到后端"按钮、handleSync、syncing/syncResult 状态、SyncResultDialog
- [x] 删除 syncFrontendTools API、SyncToolsResponse/SyncResultDialogProps 类型、CreateToolRequest 类型、serializeAllTools 序列化方法（及其 export），清理相关 i18n 文案/注释/测试
- [x] 保留 tool-registry/builtin-tools（旧 /agent 对话页仍用 FRONTEND 工具在浏览器执行）
- [x] 验证：tsc 通过；vitest 94 文件 960 测试全过；pnpm build 成功
- 备注：后端本来就没有 /api/tools/sync 端点，原按钮一直是 404 死逻辑

## 2026-12-10：修复 MCP 配置存储锁泄漏（McpServerConfigStore）

**现象**：`GET /api/admin/mcp/servers` 请求 30~90s 无响应；jstack 显示 5 个 http 线程全部卡在 `McpServerConfigStore.names()` 的 `lock.lock()`,且无持锁线程。
**根因**：`McpServerConfigStore.load()` 用 `lock.lock()` + try/catch 但**漏了 finally { lock.unlock(); }**。由于 `config/mcp-servers.json` 不存在,`load()` 在 `if (!Files.exists(...)) return Map.of()` 提前返回,锁永久泄漏；启动日志"配置文件不存在，仅使用 yml 配置"即触发点。之后所有读请求卡在锁上。
**修复**：按用户要求去掉 ReentrantLock —— 内存 Map 改 `ConcurrentHashMap`（读无锁）,写方法（load/put/remove）改 `synchronized` 串行化。
**验证**：MCP 相关测试 32/32 通过（Store 8 + AdminService 13 + Dtos 11）；app 编译通过；重新打包 jar 成功。
**提交**：113650e

## 2026-12-10：工具调试入参按 schema 生成 JSON 示例

**需求**：工具调试对话框入参目前只有空 `{}`,管理员不知道每个工具要传什么。要求按所选工具的 inputSchema 自动生成 JSON 示例。
**方案**：后端 McpClientManager 保存工具 inputSchema,管理接口返回带 schema 的工具清单；前端选工具后按 schema 生成示例入参。
**进度**：已结束（待用户确认）
- [x] 后端：McpClientManager 存 inputSchema（toolSchemasOf）+ McpServerView 增加 tool_schemas 字段
- [x] 前端：选工具按 schema 生成 JSON 示例（generateToolArgsExample），切换工具自动刷新示例
- [x] 修复前后端命名不匹配（根因）：后端全局 snake_case + DTO @JsonProperty，前端却发/读 camelCase，导致调试接口 toolName 反序列化为 null 报「工具名不能为空」、保存接口 transport_type 等丢字段
  - 前端请求体转 snake_case（callMcpTool 的 tool_name、saveMcpServer 的 toServerSaveBody）
  - 前端响应归一化 normalizeServer（snake_case → camelCase，兼容两种）
- [x] 验证：前端 tsc 通过、MCP 测试 9/9、后端编译通过
- 待办：后端需重新打包并重启才能生效（tool_schemas 字段 + 锁修复）

---

## 任务：修复 MCP 工具调试「工具不在集合内」误报（工具名前缀不匹配）

**时间**：2026-12-10 13:20
**需求**：函数调试调用工具时后端一直抛「工具不在 server 的工具集合内」
**根因**：
- 后端 `McpClientManager.remoteToolNamesOf` 白名单与 `callTool` 都用**远端真实名（裸名）**；
- 但前端工具下拉/入参示例用的是 `server.tools`，即**带前缀的 fullName**（`serverName__remoteName`）；
- 前端提交带前缀名 → 后端用裸名集合比对 → 永远不匹配 → 一直 throw。
**方案（用户选 A：前端剥前缀，后端不改）**：
- `callMcpTool` 提交前 `stripServerPrefix(name, toolName)`，若以 `serverName__` 开头则剥掉转裸名。
**改动文件**（前端仓库）：
- `src/features/admin-mcp/admin-mcp-api.ts`
- `src/tests/admin-mcp-view.test.tsx`（httpServer.tools 改带前缀 fullName，验证剥前缀后提交裸名）
**验证**：前端 tsc 通过；MCP 测试 9/9；全量 95 文件 969 测试通过；提交 `37fbde6`。
**状态**：已结束（待用户确认）

---

## 任务：修复登录/注册页凭空出现纵向滚动条

**时间**：2026-12-10 13:25
**需求**：登录页右侧出现滚动条
**实测根因**（浏览器实测：视口 720，文档高 764，溢出 44px）：
- `[locale]/layout.tsx` 是 Fragment 未提供布局容器；root layout 的 body 为 `display:block`（默认值），**不是 flex 容器**；
- 页面结构为「PageBackButton(44px) + div.flex-1.h-full」块级纵向堆叠；
- `flex-1` 在块级父级下完全无效（写了但从未生效的意图），而 `h-full` 让容器死守 100% 视口高；
- 于是 44 + 720 = 764 > 720，凭空多出 44px；html `overflow-y:auto` 使其表现为滚动条；
- 已排除：右下角「智能助手」AgentLauncher 为 fixed 定位，不参与文档流，非成因。
**方案（仅改这两个页面，不动全局 body）**：
- 外层改 `flex min-h-screen flex-col`，居中容器 `h-full` → `min-h-0 flex-1`，让「返回条占固定高度、卡片在剩余空间居中」真正生效；
- 不选「改 body 为 flex」：会影响全站 admin/OA/MES 控制台等依赖块级布局滚动的页面，回归风险大。
**改动文件**（前端仓库）：
- `src/app/[locale]/login/page.tsx`
- `src/app/[locale]/register/page.tsx`（同类缺陷，一并修）
**验证结果**（浏览器实测 + 单测）：
- 登录页：docScrollH 720 == 视口 720，hasVScroll=false，溢出 0px，截图确认卡片居中且无滚动条；
- 注册页：同样 0 溢出，居中容器高 676 = 720 - 44（正确占满剩余空间）；
- 前端 tsc 通过；全量 95 文件 969 测试通过；提交 `fde05f0`。
**状态**：已结束（待用户确认）

---

## 任务：修复 financeAgent 拿不到 MCP 工具（boundTools 通配符不生效）

**时间**：2026-12-10 15:20
**需求**：financeAgent 问「今天股市怎么样」「获取龙虎榜」原先正常，现在拿不到股票信息
**诊断（日志 + 代码双向确认）**：
- 11:59:57 `FinanceAgentBootstrap` 注册 financeAgent，绑定 **63 个具体工具名** → 可用；
- 14:38:40 DNS 解析 `fuyao.aicubes.cn` 失败（`UnresolvedAddressException`），4 个 fuyao server 全部连不上；
- 14:38:50 `FinanceAgentBootstrap` 跳过注册（0 工具）；
- 14:38:55 `AgentBootstrap`（通用 yml 注册器）兜底注册 financeAgent，tools 取自 `application-dev.yml:297` 的**通配符** `fuyao-a-share__*` 等；
- 而 `ToolFactory.getToolsForAgent` 是精确匹配 `boundTools.contains(def.name())`，通配符永远匹配不到任何工具；
- 实测 LLM 请求的 tools 数组只有 `dayNews/generateEcharts/httpGet/load_skill` 等，**零个 fuyao 工具**，模型只能回答「无法获取实时行情」；
- `git log -S` 证实 ToolFactory 历史上从未实现过通配符匹配，yml 第 436 行注释「已按前缀绑定」是意图但从未落地。
**修复（方案 1，用户选定）**：
- `ToolFactory.getToolsForAgent` 抽出 `matchesAnyBoundTool`，支持尾部 `*` 前缀匹配，语义与既有 `ToolCallCache.excluded`（exclude-tools，注释已写明「尾部 * 为前缀匹配」）保持一致，不自创 glob；
- 工具全名格式为 `serverName__remoteName`，双下划线是分隔符，故 `fuyao-a-share__*` 不会误匹配 `fuyao-a-share-index__xxx`（后者前缀是 `fuyao-a-share-index__`）；
- 向后兼容：无 `*` 的条目仍走全等匹配。
**改动文件**：
- `llmai-agent/.../tool/ToolFactory.java`（新增 matchesAnyBoundTool，getToolsForAgent 改用它）
- `llmai-agent/.../tool/ToolFactoryTest.java`（新增 2 个用例：前缀匹配 + 前缀重叠不误匹配、通配与精确名混用且跳过空白条目）
**验证结果**：
- `ToolFactoryTest` 14/14 通过（原 12 + 新增 2 个通配符用例）；
- `llmai-agent,app` 全量 231 测试：仅 `AgentConfigBootstrapTest.imageAgentRegisteredAndOwnsImageTools` 1 个失败；
- 已用 `git stash` 剥离本次改动复跑该测试，**同样失败**，确认为预存问题，与本次修复无关。
**状态**：已结束（待用户确认）

---

## 任务：修复大模型编造实体标识导致查询结果张冠李戴（全局机制）

**时间**：2026-12-10 16:30
**问题现象**：用户问「查看天奇股份最近的股价波动」，结果拿错了股票数据
**日志实证的完整链路**（app.log:6288 等）：
- 用户原话只有「天奇股份」，未提任何代码；
- **chatAgent（总调度）在规划时自行补了代码**：`{"intent":"查询天奇股份（002004）的近期股价波动情况","toolHint":"fuyao-a-share__get_a_share_prices_historical"}`；
- `AiConversationService` 把 intent 原样透传给下游（:500 正常路径、:391 降级路径）；
- financeAgent 据此调用 `{"thscode":"002004.SZ"}`，拿到的是**华邦健康**的数据（天奇股份实为 002009）；
- 结论看似完整实则错误。
**问题普遍性（实测确认，非单点）**：
- `fuyao-a-share` 单个 server 就有 11/21 个工具带实体字段（thscode/thscodes）；
- 只有 `fuyao-meta__get_meta_tickers_search` 提供查证能力，但它覆盖全部资产类别（a-share/index/fund-otc/fund-etf/fund-lof/reits/forex）；
- 本地工具（queryWeather 的 city 等）同样存在编造风险。
**方案（用户选 1+2）**：
- 第 1 层｜工具层强制校验（代码级，模型绕不过）：
  - 新增 `EntityGuardProperties`（`llm.entity-guard.*`，配置化：match-tools / entity-args / resolver-tool / resolver-arg）；
  - 新增 `EntityValidator`：命中规则的工具执行前，把实体值丢给查证工具核实；查不到即拒绝；
    支持逗号分隔与数组两种写法、查证结果 5 分钟内存缓存、查证工具自身不校验（防递归）、查证异常一律放行（不阻塞正常业务）；
  - 新增 `EntityGuardRule implements PermissionRule`（priority=50，低于危险命令 1000 / 文件范围 500 / 敏感工具 100，安全底线不被短路）；
  - `PermissionRule` 新增 `evaluateWithReason` 默认方法 + `PermissionVerdict` 记录，使拒绝理由能回喂模型（原来 DENY 只有固定文案，模型无法自我纠正）；
  - `PermissionService` 新增 `checkVerdict`，旧 `check` 保留兼容；
  - **顺带修复既有 NPE**：`LlmChatClient` 原先传 `permissionService.check(..., null)`，
    而 `DangerousCommandRule:40`、`FileWriteScopeRule:38` 都直接 `args.getOrDefault(...)`，
    调用 bash / 文件写入类工具时必然 NPE；现改为传入解析后的真实参数。
- 第 2 层｜调度层防污染（源头）：
  - `AiConversationService.buildChatAgentPlanPrompt` 增加「intent 只重述不加工」硬规则；
  - `IntentRouter.SYSTEM_PROMPT_TEMPLATE` 分类规则同步增加该约束（兜底路由路径）。
**改动文件**：
- 新增：`config/EntityGuardProperties.java`、`permission/EntityValidator.java`、`permission/EntityGuardRule.java`、`permission/PermissionVerdict.java`
- 修改：`permission/PermissionRule.java`、`permission/PermissionService.java`、`permission/PermissionAutoConfiguration.java`、`client/LlmChatClient.java`、`runtime/AiConversationService.java`、`agent/IntentRouter.java`、`app/src/main/resources/application.yml`
- 新增测试：`permission/EntityValidatorTest`（8）、`permission/EntityGuardRuleTest`（5）
**设计取舍**：只校验「实体是否存在」，不校验「是否与用户问的名称一致」——后者需把用户原始问题透传进工具层，改动面大得多；存在性校验已能拦住凭空编造。
**验证结果**：
- 编译通过；
- 新增 `EntityValidatorTest` 8/8、`EntityGuardRuleTest` 5/5；
- `IntentRouterTest` 17/17（两处测试同步维护：断言改为按规则内容而非编号；prompt 字数上限 1900→2000，因为新增了防污染硬约束，与历史上 1600→1900 的放宽做法一致）；
- `llmai-agent,app` 全量 231 测试：仅 `AgentConfigBootstrapTest.imageAgentRegisteredAndOwnsImageTools` 1 个失败，此前已用 git stash 剥离改动复跑确认是预存问题，与本次无关。
**待验证**：需重启后端后实测「查看天奇股份股价波动」是否不再被调度层编造代码污染。
**状态**：已结束（待用户确认）
