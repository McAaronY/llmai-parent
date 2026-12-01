# llmai-mes 模块开发文档

> 制造执行系统（MES）模块：生产计划、工单、质量检验三块业务。
> 本文说明职责边界、代码结构、接口清单、状态机与已知约束，
> 前端契约另见 [`../frontend/OA_MES_Flowable_API_Requirement.md`](../frontend/OA_MES_Flowable_API_Requirement.md)。

---

## 1. 模块结构

与 `llmai-oa` 同一套约定，代码**刻意分散在四处**：

```
llmai-mes/                                     ← 业务层（本模块）
└── src/main/java/com/yangyun/llmai/mes/
    ├── dto/
    │   ├── ProductionPlanDtos.java             # 生产计划 请求/响应
    │   ├── WorkOrderDtos.java                  # 工单 请求/响应
    │   └── QualityInspectionDtos.java          # 质量检验 请求/响应/汇总
    └── service/
        ├── ProductionPlanService.java          # 生产计划：CRUD + 批准/开始/完成
        ├── WorkOrderService.java               # 工单：CRUD + 下达/开始/暂停/恢复/完成
        └── QualityInspectionService.java       # 质量检验：CRUD + 检验登记 + 工单汇总

llmai-common/src/main/java/com/yangyun/llmai/common/db/
├── entity/mes/                                 # 实体（@TableName 映射）
│   ├── ProductionPlanEntity.java                → mes_production_plans
│   ├── WorkOrderEntity.java                     → mes_work_orders
│   └── QualityInspectionEntity.java             → mes_quality_inspections
└── mapper/mes/                                 # Mapper（继承 BaseMapper，无自定义 SQL）
    ├── ProductionPlanMapper.java
    ├── WorkOrderMapper.java
    └── QualityInspectionMapper.java

app/src/main/java/com/yangyun/app/controller/mes/  ← HTTP 层（不在本模块内）
├── ProductionPlanController.java
├── WorkOrderController.java
└── QualityInspectionController.java

app/src/main/resources/sql/schema.sql             ← 建表语句（174–236 行）
```

### 1.1 为什么 Controller 不在 llmai-mes

与 OA 相同：`llmai-mes/pom.xml` 只依赖 `llmai-common` + `spring-boot-starter`，
**不含 Web 依赖**。DTO 与 Service 是纯业务契约，可被 REST / Agent 工具链复用，
Controller 统一放在 `app` 做 HTTP 适配。

### 1.2 为什么 Entity / Mapper 不在 llmai-mes

`llmai-common` 是唯一声明 MyBatis-Plus 与数据源配置的模块，
映射类放回 `common.db.entity.mes` / `common.db.mapper.mes`，
避免业务模块各自引入持久层依赖，也让数据库结构集中可见。

### 1.3 分页结构

三个 DTO 类**不再**内嵌各自的 `PageResult`，统一使用
`com.yangyun.llmai.common.web.PageResult<T>`，
由 `com.yangyun.llmai.common.db.PageQuery#toPageResult` 完成转换，
页码/条数归一化走 `PageQuery.normalizePage` / `normalizePageSize`
（下限 1，上限 100）。与 OA 保持一致。

---

## 2. 功能子模块

### 2.1 生产计划 ProductionPlan

- **前缀**：`/api/mes/production-plans`
- **Swagger 分组**：`MES 生产计划管理`（分组 `mes`）
- **状态机**

```
            approve()                start()                complete()
   draft ──────────────► approved ─────────────► in_progress ────────────► completed

   cancelled：通过 PUT /{id} 提交 status=cancelled 表达（无独立接口）
```

- **约束**
  - `approve` 只接受 `draft`，否则 400；同时写入 `approverId`。
  - `start` 只接受 `approved`，否则 400。
  - `complete` 只接受 `in_progress`，否则 400；`actualQuantity` 必须非负。
  - `PUT /{id}` 提交 `status` 时校验枚举，非法值返回 400（`非法的生产计划状态：xxx`）。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/` | 创建生产计划（初始 `draft`） |
| PUT | `/{id}` | 更新计划（仅非 null 字段生效，`status` 需合法） |
| DELETE | `/{id}` | 删除计划 |
| GET | `/{id}` | 计划详情 |
| GET | `/` | 分页列表（`status` / `startDateFrom` / `startDateTo` / `productId` 可选） |
| POST | `/{id}/approve` | 批准（`approverId`） |
| POST | `/{id}/start` | 开始执行 |
| POST | `/{id}/complete` | 完成（`actualQuantity`） |

### 2.2 工单管理 WorkOrder

- **前缀**：`/api/mes/work-orders`
- **Swagger 分组**：`MES 工单管理`（分组 `mes`）
- **状态机**

```
   pending ──release()──► released ──start()──► in_progress ──complete()──► completed
                                                    │    ▲
                                            pause() │    │ resume()
                                                    ▼    │
                                                   paused ──complete()──► completed

   cancelled：通过 PUT /{id} 提交 status=cancelled 表达（无独立接口）
```

- **约束**
  - `release` 只接受 `pending`；`start` 只接受 `released`；
    `pause` 只接受 `in_progress`；`resume` 只接受 `paused`。
  - `complete` 接受 `in_progress` 或 `paused`。
  - `actualQuantity` / `defectQuantity` 必须非负，且
    `defectQuantity <= actualQuantity`，否则 400。
  - `actualStartTime` 仅在首次 `start` 时写入；`resume` **不覆盖**，
    保证工时统计的开工时刻不变。
  - `PUT /{id}` 提交 `status` 时校验枚举，非法值返回 400。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/` | 创建工单（初始 `pending`） |
| PUT | `/{id}` | 更新工单（仅非 null 字段生效，`status` 需合法） |
| DELETE | `/{id}` | 删除工单 |
| GET | `/{id}` | 工单详情 |
| GET | `/` | 分页列表（`planId` / `status` / `workCenter` / `assigneeId` / `plannedStartTimeFrom` / `plannedStartTimeTo` 可选） |
| POST | `/{id}/release` | 下达 |
| POST | `/{id}/start` | 开始执行 |
| POST | `/{id}/pause` | 暂停 |
| POST | `/{id}/resume` | 恢复（`paused → in_progress`，不重置开工时间） |
| POST | `/{id}/complete` | 完成（`actualQuantity`、`defectQuantity`） |

### 2.3 质量检验 QualityInspection

- **前缀**：`/api/mes/quality-inspections`
- **Swagger 分组**：`MES 质量检验管理`（分组 `mes`）
- **状态机**

```
   新建 ──► pending ──complete(result)──► pass / fail / rework
                              │
                              └─ 终态，再次 complete 返回 400
```

- **约束**
  - 新建记录 `result` 固定 `pending`、合格/不合格数量固定 0，不接受前端指定。
  - `complete` 只接受 `pending`；`result` 必须属于
    `pending` / `pass` / `fail` / `rework`。
  - `PUT /{id}` **不允许修改已出结论的 `result`**（终态为 `pass`/`fail`/`rework` 时返回 400），
    需复检请新建记录；其余字段（如 `handlingAdvice`）仍可补充。
    缺此约束则 `complete` 的状态机形同虚设——完检后仍能靠 `PUT` 把 `pass` 改成 `fail`。
  - `qualifiedQuantity`、`unqualifiedQuantity` 必须非负。
  - **不强制两者之和等于 `inspectionQuantity`**：抽检、破坏性检验、分批下结论等场景下
    「送检数 != 已判定数」是正常的，强行相等会拦截合法业务操作。
  - 汇总接口对历史 `NULL` 字段兜底为 0，不抛 `NullPointerException`。

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/` | 创建检验记录（初始 `pending`） |
| PUT | `/{id}` | 更新检验记录 |
| DELETE | `/{id}` | 删除检验记录 |
| GET | `/{id}` | 检验记录详情 |
| GET | `/` | 分页列表（`workOrderId` / `result` / `inspectionDateFrom` / `inspectionDateTo` 可选） |
| POST | `/{id}/complete` | 完成检验（合格/不合格数量、结果、缺陷描述、处理建议） |
| GET | `/summary/{workOrderId}` | 工单质量汇总，返回 `QualitySummaryResponse` |

`GET /summary/{workOrderId}` 响应 `data` 形如：

```json
{
  "workOrderId": 1,
  "totalInspectionQuantity": 110,
  "totalQualifiedQuantity": 95,
  "totalUnqualifiedQuantity": 15,
  "qualifiedRate": 0.8636,
  "passCount": 1,
  "failCount": 1,
  "reworkCount": 1,
  "totalInspections": 3
}
```

> 历史上该接口返回 `Map<String, Object>`，键名靠约定、无类型保障。
> 现改为 `QualitySummaryResponse`，键名不变，前端无需改动。

---

## 3. 数据表

三张表均为 `InnoDB` + `utf8mb4`，无外键（用户 ID 由 `users.id` 逻辑关联）。
字段级说明见 [`../database/Schema.md`](../database/Schema.md)，
建表语句见 `app/src/main/resources/sql/schema.sql`。

| 表名 | 行粒度 |
|---|---|
| `mes_production_plans` | 一个生产计划 |
| `mes_work_orders` | 一个工单（通常挂在某个生产计划下） |
| `mes_quality_inspections` | 一次质量检验（通常挂在某个工单下） |

关系：`mes_work_orders.plan_id → mes_production_plans.id`、
`mes_quality_inspections.work_order_id → mes_work_orders.id`，
均为逻辑关联，**数据库不建外键**。

---

## 4. 响应约定

全部走统一三段式（见根 `AGENTS.md` §6）：

```json
{ "code": 200, "message": "ok", "data": { ... } }
```

- 分页数据统一形如 `data.records / total / current / size / pages`
- 缺失资源 → `BusinessException.notFound` → `code=404`
- 状态非法 / 数量非法 → `BusinessException.badRequest` → `code=400`

---

## 5. 测试

`llmai-mes/src/test/java/com/yangyun/llmai/mes/service/` 下按 Service 分文件，
使用 Mockito mock Mapper，不启动 Spring 容器：

| 测试类 | 用例数 | 关注点 |
|---|---|---|
| `ProductionPlanServiceTest` | 10 | 初始 `draft`、状态枚举校验、批准前置状态、产量非负、分页归一化、404 |
| `WorkOrderServiceTest` | 13 | 初始 `pending`、状态枚举校验、下达/开始/暂停前置状态、`resume` 不重置开工时间、完成数量校验、分页归一化、404 |
| `QualityInspectionServiceTest` | 12 | 初始 `pending`、结果枚举校验、负数拦截、允许合计不等于检验数量、终态不可改结果、待检可写结果、汇总聚合与空集合、`NULL` 不抛 NPE、分页归一化 |

```bash
mvn -pl llmai-mes -am test
```

---

## 6. 已知约束

1. **无鉴权与数据归属校验**：三个 Controller 未加 `@PreAuthorize`，
   任何登录用户可读写他人的计划/工单/检验记录。
2. **创建者未被写入**：`mes_production_plans.planner_id`、
   `mes_quality_inspections.inspector_id` 在 DDL 中为 `NOT NULL`，
   但创建接口未被 Controller 覆盖赋值（OA 的 `publisherId` 已做）。
   若库中该列严格非空且无默认值，创建会失败；需补「从 `SecurityUtils` 覆盖」逻辑。
   未确认线上实际表结构前不擅自改动。
3. **状态流转只有「前置状态校验」**：`PUT /{id}` 允许把状态直接改成任意合法值，
   没有「只允许相邻跳转」的状态机约束。
4. **暂停恢复不记录工时**：`paused → in_progress` 仅改状态，不累计暂停时长，
   后续做 OEE / 稼动率需另加停机记录表。
5. **质量汇总未分页**：按工单一次性 `selectList` 后内存聚合，
   单工单检验记录量极大时有内存风险。
6. **无唯一索引**：`plan_code`、`work_order_code`、`inspection_batch_no` 均无 `UNIQUE` 约束，
   并发创建可能重号。
7. **`result` 默认值与代码不一致**：DDL 中 `mes_quality_inspections.result` 默认 `'pass'`，
   代码始终显式写 `pending`。若绕过 Service 直插数据，会得到 `pass` 记录。

---

## 7. 前端需求 → 后端接口缺口（待补）

> 来源：前端 `my-world/docs/mes/requirements.md`（MES 生产管理需求文档 v1.1）。
> 该文档描述的是完整生产流程（计划 → 执行 → 报工 → 审核 → 检验 → 入库），
> 但本模块当前只实现了**三个子模块的 CRUD + 状态迁移**。
> 下面逐条标注「前端需求有、后端接口没有」的部分，供后续排期；
> 前端已按缺口做了降级（按钮隐藏 / 功能标注"规划项"），不会出现调不存在的接口。

### 7.1 完全没有对应接口（必须新增）

| # | 前端需求（requirements.md 章节） | 期望接口 | 当前状态 | 影响 |
|---|---|---|---|---|
| 1 | **报工流水**（§4.4）：一次报工 = 一条记录（数量/良品/不良品/时间/操作人），工单累计值由记录汇总 | `POST /api/mes/work-orders/{id}/reports`<br>`GET /api/mes/work-orders/{id}/reports` | ❌ 无。只有 `POST /{id}/complete` 一次性提交 `actualQuantity` / `defectQuantity` | 无法展示逐次报工历史，也无法在完工前看到中间进度；员工只能在完工时一次性填数 |
| 2 | **异常上报**（§4.5）：机器故障 / 物料 / 工艺异常上报，记录永久保留 | `POST /api/mes/work-orders/{id}/exceptions`<br>`GET .../exceptions` | ❌ 无。目前只能用 `POST /{id}/pause` 把状态置 `paused`，没有任何异常原因/类型记录 | 异常信息丢失，无法追溯停机原因，也无法统计异常类型分布 |
| 3 | **完工审核**（§4.6）：员工提交完工 → 组长审核（通过/返工/延期/报废） | `POST /api/mes/work-orders/{id}/review`<br>（`decision` = `pass` / `rework` / `delay` / `scrap`） | ❌ 无。`complete` 直接把状态置 `completed`，没有"待审核"中间态 | 组长审核环节整个缺失；工单完工即终态，无法返工 |
| 4 | **返工**（§4.6）：审核不通过 → 返工，可多轮，返工轮次 +1 | `POST /{id}/rework` 或审核接口的 `rework` 分支 + `rework_round` 字段 | ❌ 无。`completed` 是终态，**无法回退到 `in_progress`** | 返工只能新建工单绕过，历史断裂；多轮返工无法统计 |
| 5 | **报废**（§4.6）：审核/检验判定报废，与"计划取消"语义区分 | `POST /{id}/scrap`（或独立 `scrapped` 状态） | ⚠️ 只能 `PUT /{id}` 提交 `status=cancelled` | 报废与取消共用 `cancelled`，语义混淆；需靠 `remark` + 不良品数区分 |
| 6 | **入库**（§5.4）：检验合格后入库 | `POST /api/mes/work-orders/{id}/inbound` 或独立入库单模块 | ❌ 无 | 合格后流程断在"记结论"，没有库存动作（前端文档已标本期不做） |

### 7.2 部分支持（需补字段或语义）

| # | 前端需求 | 现有能力 | 差距 |
|---|---|---|---|
| 1 | **延期**（§4.6）：审核时改计划完成时间 | `PUT /{id}` 可改 `plannedEndTime` | 接口有，但缺"延期"语义标记（延期次数 / 延后原因），无法统计延期率 |
| 2 | **我的工单**（§4.1）：员工登录看当天分配给自己、按时间排序 | `GET /` 支持 `assigneeId` + `plannedStartTimeFrom/To` | ✅ 已支持，前端已实现（`MyWorkOrdersView`）。**无需后端改动**，仅确认排序：列表默认排序需保证按 `plannedStartTime` 正序 |
| 3 | **工单互斥**（§7 边界规则 2）：同一工单同时只允许一个 assignee | `PUT /{id}` 可改 `assigneeId` | 接口有，但没有并发保护：两人同时 `start` 同一工单都会成功；需 `start` 时校验 `assigneeId` 是否等于当前用户（或乐观锁） |
| 4 | **数据权限**（§2.2）：员工只能操作分配给自己的工单 | 当前 `WorkOrderService` 无归属校验（见 §6.1） | 需在 `start` / `pause` / `resume` / `complete` 校验 `assignee_id = 当前用户 id` |

### 7.3 RBAC 权限点配置缺口（非接口，属数据配置）

前端 `requirements.md` §2.2 的角色矩阵与 `RBAC_ROLE_TEST.md` 实测权限点对比后，
以下配置需要补齐（`rbac_api_permission` 数据，不是代码）：

| # | 问题 | 现状 | 建议 |
|---|---|---|---|
| 1 | **质检员无法登记结论** | 权限点 1 只配了 `GET /api/mes/quality-inspections/**` | 补 `POST /api/mes/quality-inspections/**` 给 `quality`（否则点"登记结论"必 403） |
| 2 | **普通员工无任何 MES 权限** | `staff` 只配了 OA 考勤/请假 | 若"员工领工单"由 `staff` 承担，需补工单读写权限点；否则明确由 `technician` 承担 |
| 3 | **生产组长无专用角色** | 计划/工单写权限在 `finance` / `warehouse` | 建 `team_leader` 角色并按需迁权，或在文档明确由现有角色兼任 |
| 4 | **机器人账号** | 无专用角色 | 规划：调度系统代注册的 `user` 账号绑 `staff`（依赖 #2 先补权限点） |

### 7.4 前端当前降级策略（已实现，便于联调时不误判为 Bug）

| 模块 | 处理 |
|---|---|
| 报工流水 | 不展示进度历史；完工时一次填 `actualQuantity` + `defectQuantity` |
| 异常上报 | 不提供入口；用"暂停"替代（无原因记录） |
| 完工审核 | 不展示审核步骤；`complete` 后即为终态只读 |
| 返工 / 报废 | 不提供按钮；只能取消（`cancelled`） |
| 质检登记结论 | 仅 `admin` / `ceo` 可见按钮（`quality` 因缺 POST 权限点不可见） |
| 入库 | 不做 |

> 以上标注仅描述现状，不代表最终产品范围；缺口接口落地后，
> 前端 `requirements.md` §4.4 ~ §4.6、§5.4 的"规划项"说明与 `use-mes-permission.ts`
> 的 `INSPECTION_WRITER_ROLES` 需同步更新。
