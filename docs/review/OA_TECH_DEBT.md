# OA 模块遗留问题清单（TECH DEBT）

> 更新日期：2026-01-30
> 状态：**待决策，未执行**
> 范围：`llmai-oa`、`llmai-common`（OA 相关）、`app` 模块 OA 接口
> 上游背景：模块结构与已完成改动见 [`../modules/llmai-oa.md`](../modules/llmai-oa.md)

本轮已完成 A（模块文档整理）、B（已知缺陷修复）、C（公共能力收敛）。
本文件只登记**当时明确未做**的事项，以及**做了但留下边界**的地方。
每条给出：现状、影响、建议方案、改动面、判定标准。**未获确认前不执行。**

---

## 0. 优先级总览

| 编号 | 事项 | 类型 | 风险 | 改动面 | 建议时机 |
|---|---|---|---|---|---|
| D1 | `oa_attendance` 缺 `(user_id, date)` 唯一索引 | 数据正确性 | **高**（并发产生重复记录） | DDL + Mapper | 上线前必做 |
| D2 | 考勤上下班时间硬编码 9:00 / 18:00 | 业务适配 | 中（多班次组织不可用） | Entity + Service + DDL | 有第二班次需求时 |
| D3 | MES 遗留 3 份重复 `PageResult` | 可维护性 | 低 | MES 全量 | 下次动 MES 时顺带 |
| D4 | 请假审批人取自请求参数，未绑登录态 | 安全 | **高**（越权审批） | Controller + 前端 | 对外暴露前 |
| D5 | 请假 `days` 用 DOUBLE 存，额度汇总有误差 | 数据精度 | 中（年假算错） | DDL + 迁移 | 做额度功能前 |
| D6 | 报销（Reimbursement）模块只有描述没有实现 | 功能缺失 | 低（仅文档误导） | pom 一行 或 新模块 | 随时 / 立项时 |
| D7 | 考勤「缺勤」只能靠两次都没打卡推断 | 业务完整性 | 中（漏判/误判） | 表 + Service | 与 D2 一起做 |
| D8 | 公告无索引，列表随数据量变慢 | 性能 | 低（数据量小） | DDL | 数据量上千后 |
| D9 | `getToday` 无记录返回 `data=null`，与「无数据」语义重叠 | 接口契约 | 低 | Controller | 前端反馈时 |
| D10 | OA 三个模块均无鉴权/数据归属校验 | 安全 | **高** | Controller + Security | 对外暴露前 |

---

## D1. `oa_attendance` 缺 `(user_id, date)` 唯一索引

**现状**

- `AttendanceService#clock` 的去重方式是「先 `selectOne` 查当天，有则 update 无则 insert」。
- `app/src/main/resources/sql/schema.sql` 中 `oa_attendance` **没有** `UNIQUE` 约束
  （该文件全文只有 `ai_chat_session` 一张表带唯一索引）。
- `oa_attendance.date` 是 `DATETIME` 而非 `DATE`，故即使想加唯一索引，
  也必须先保证写入值恒为当天 `00:00:00`。

**影响**

同一员工在毫秒内并发两次打卡（双击、前端重试、多端同时），两次 `selectOne` 都返回 null，
两条 `INSERT` 都成功，产生同日重复记录。之后：
- 列表接口出现重复行；
- `GET /today/{userId}` 的 `selectOne` 会因「返回多行」抛异常（MyBatis 默认行为），
  变成 500。

**建议方案（两步，第一步即可止血）**

1. 应用侧已保证日期归零；DDL 侧补唯一索引：
   ```sql
   ALTER TABLE oa_attendance
     ADD UNIQUE KEY uk_oa_attendance_user_date (user_id, date);
   ```
2. 打卡逻辑改为「捕获 `DuplicateKeyException` → 回查已存在记录 → 走 update 分支」，
   彻底消除「查与写之间」的竞态窗口。

**改动面**

- `app/src/main/resources/sql/schema.sql`：建表语句加 `UNIQUE KEY`；
- 已部署环境需一份增量 DDL（`docs/database/` 下单列文件，或并入既有迁移脚本）；
- `AttendanceService#clock`：`createAttendance` 分支包 `try/catch`。

**判定标准**

- 补索引前：先用 `SELECT user_id, date, COUNT(*) FROM oa_attendance GROUP BY 1,2 HAVING COUNT(*) > 1`
  确认线上无重复数据；**若有重复必须先清洗**，否则建索引会失败。
- 补索引后：并发两次 `clock-in` 只产生一条记录（可用并发测试验证）。

**为什么这轮没做**

改的是 DDL + 已部署库的迁移脚本。仓库里 `app/src/main/resources/sql/` 目前处于
**未跟踪**状态（`git status` 显示 `??`），往里追加迁移脚本会与既有未提交内容混在一起，
需要你先确认这个目录的归属。

---

## D2. 考勤上下班时间硬编码

**现状**

`AttendanceService` 顶部两个常量：

```java
private static final int WORK_START_HOUR = 9;   // 迟到基准
private static final int WORK_END_HOUR = 18;    // 早退基准
```

本轮只把原先散落的 `9` / `18` 字面量与重复计算收敛成这两个常量 + `minutesAfter` /
`minutesBefore` 方法，**判定规则本身没变**，仍是「全公司统一 9:00 上班、18:00 下班、
忽略分钟级弹性、不认节假日」。

**影响**

- 只有单一班次的组织可直接用；
- 多班次、弹性工时、跨时区、非 8 小时制（如 9:00–17:30）一律判错；
- 节假日与调休完全没有概念，节假日打卡会按迟到/早退处理。

**建议方案（按成本递增，建议先做 1）**

1. **抽配置**：`WORK_START_HOUR`/`WORK_END_HOUR` 挪到 `application.yml` 的
   `llmai.oa.attendance.work-start` / `work-end`（`LocalTime` 类型，支持分钟），
   `@ConfigurationProperties` 绑定。改动只在 `AttendanceService` + 配置文件，
   不动表结构、不动前端。
2. **建班表**：新增 `oa_shifts(id, name, start_time, end_time)` 与
   `oa_user_shifts(user_id, shift_id, effective_date)`，按员工查对应班次。
   需要 DDL 迁移与打卡逻辑重写。
3. **接外部考勤**：若已用钉钉/企业微信打卡，OA 侧退化为导入与查询，不再自己判定。

**改动面**

- 方案 1：`AttendanceService` 两个常量换注入属性、`application.yml` 加一段、
  新增一个 `@ConfigurationProperties` 类；`AttendanceServiceTest` 需改为构造注入配置对象
  （当前是 `@InjectMocks` 无参构造）。
- 方案 2：Entity + Mapper + DDL + Service 重写查询路径。

**判定标准**

- 配置化后：改 `application.yml` 的值，重启即生效，无需重新构建 jar；
- 测试覆盖「9:00–17:30 班次」下 17:31 下班不算早退。

---

## D3. MES 遗留 3 份重复 `PageResult`

**现状**

`llmai-common` 已提供 `com.yangyun.llmai.common.web.PageResult<T>` 与
`com.yangyun.llmai.common.db.PageQuery`。OA 侧已全部切换到公共类，并删除了三个
DTO 内部的同名嵌套类。

`llmai-mes` 仍保留 3 份：

```
llmai-mes/.../dto/ProductionPlanDtos.java:52     public static class PageResult<T>
llmai-mes/.../dto/WorkOrderDtos.java:72          public static class PageResult<T>
llmai-mes/.../dto/QualityInspectionDtos.java:58  public static class PageResult<T>
```

这三份与 OA 原先的三份**逐字节相同**（已 `diff` 验证），字段名、getter、
分页语义完全一致，可以直接替换。

**影响**

- 纯可维护性：分页上限 `100` 与页码下限 `1` 在三处各写一遍，改一漏二；
- 无功能缺陷，无数据风险。

**建议方案**

1. 三个 DTO 删除嵌套 `PageResult`；
2. `ProductionPlanService` / `WorkOrderService` / `QualityInspectionService`
   的列表方法：返回类型改 `common.web.PageResult<...>`，返回体改
   `PageQuery.toPageResult(pageResult, this::toResponse)`；
3. 三个 Controller 的 `list` 泛型参数同步改；
4. 移除 `Math.max(page, 1)` / `Math.min(Math.max(pageSize, 1), 100)` 两行。

**改动面**

- 3 个 DTO、3 个 Service、3 个 Controller，共 9 个文件的类型签名；
- **JSON 结构零变化**（字段名一致），前端无需改代码，但前端 repo 里的 TS 类型
  若引用了 MES 的 `PageResult` 命名，需同步改名。

**判定标准**

- `mvn -pl llmai-mes test` 通过；
- Swagger 中 MES 列表接口的响应 schema 字段名与改前完全一致（`records/total/current/size/pages`）。

**为什么这轮没做**

超出「OA」需求范围不移。MES 有独立业务语义（工单/质检），改动应与其自身迭代合并评审，
避免一次提交横跨两个模块、回滚时牵连。

---

## D4. 请假审批人取自请求参数

**现状**

`POST /api/oa/leave-requests/{id}/approve` 与 `/reject` 的 `approverId` 是
`@RequestParam`，由调用方任意传值：

```java
public Result<Void> approve(@PathVariable Long id, @RequestParam Long approverId, ...)
```

对比：同目录的 `AnnouncementController#create` 已用
`SecurityUtils.getCurrentUserId()` 覆盖请求体里的 `publisherId`，两者口径不一致。

**影响**

任何拿到 token 的登录用户，都能把 `approverId` 填成他人的 ID，
伪造「某领导已审批」的记录并落库到 `approver_id`。审批链条不可审计。

**建议方案**

```java
Long currentUserId = Long.valueOf(SecurityUtils.getCurrentUserId());
leaveRequestService.approveLeaveRequest(id, currentUserId, comment);
```

并且：
1. Service 内校验「审批人 ≠ 申请人」（防自批）；
2. 需要审批权限的角色/岗位，在 `SecurityConfig` 或 Service 内校验；
3. 前端不再传 `approverId`（**这是破坏性契约变更，需与前端约版本**）。

**改动面**

- `LeaveRequestController` 的 `approve` / `reject`：去掉 `@RequestParam Long approverId`；
- `SecurityUtils.getCurrentUserId()` 在匿名态返回字符串 `"anonymous"`，
  直接 `Long.valueOf` 会抛 `NumberFormatException` —— 需先判非匿名，否则转 401，
  这与 D9 是同一类问题；
- 前端文档 `docs/frontend/OA_MES_Flowable_API_Requirement.md` 同步；
- 若线上已有历史数据，`approver_id` 的可信度需按时间点标注。

**判定标准**

- 篡改请求参数无法改变落库的 `approver_id`；
- 申请人自己审批自己的单子返回 400。

---

## D5. 请假 `days` 用 DOUBLE 存，额度汇总会有误差

**现状**

`oa_leave_requests.days` 是 `DOUBLE NOT NULL`，Java 侧 `Double`。
`docs/database/Schema.md` 已注明「0.1+0.2≠0.3，做年度额度汇总时应按 `BigDecimal`
或半天数整数换算，不要直接 SUM 后比较等值」。

**影响**

- 单条记录展示无问题；
- 一旦做「年度剩余年假 = 总额 − SUM(days)」，浮点累加会让余额出现 `11.999999999`，
  比较 `remaining == 0` 失败，误判为「还有额度」或「超额」；
- 跨库迁移（MySQL → 其他）时 DOUBLE 行为边界不一致。

**建议方案**

- **短期（不改表）**：汇总查询统一用 `SUM(days)` 后在 Java 侧
  `BigDecimal.valueOf(sum).setScale(1, RoundingMode.HALF_UP)`，且比较用 `compareTo` 不用 `equals`；
- **长期（改表）**：新增 `days_half` （半天数，`INT`，0.5 天 = 1），
  `days` 保留为展示字段并标记「仅展示，勿参与计算」，做数据回填后切换。

**改动面**

- 短期：只在做汇总功能时约束写法，无需改表；
- 长期：DDL + 回填脚本 + Service 全部读写点。

**判定标准**

- 造 100 条 `0.1` 天记录，汇总结果精确等于 `10.0`。

**为什么这轮没做**

当前没有额度汇总功能，属于「未被触发」的隐患。改表成本远大于收益，
等额度需求立项时一起处理，避免半途迁移。

---

## D6. 报销（Reimbursement）模块只有描述没有实现

**现状**

`llmai-oa/pom.xml` 的 description 为：

> 办公自动化OA系统：公告、请假、考勤、**报销**等办公功能

实际 `llmai-oa` 下只有 `dto/`（3 个）与 `service/`（3 个），无 Entity、无表、
无 Controller、无任何 `reimburse` / `expense` 相关代码。

**影响**

仅文档误导：前端按 pom 描述规划页面时会找不到接口。
无运行时风险（描述不进代码路径）。

**建议方案**

- 若不打算做：删 pom 描述里的「报销」二字，一行改动；
- 若要做：按公告模块的既有形态另立一轮，
  需 `oa_expense_claims` + `oa_expense_items` 两表、审批流（可复用 Flowable）。

**改动面**

- 仅文档：`llmai-oa/pom.xml` 一行；
- 若要实现：新表 ×2 + Entity ×2 + Mapper ×2 + DTO + Service + Controller + 测试。

**判定标准**

- 仅文档时：全仓 `rg "报销"` 只剩业务文档中的合理表述，不再出现在模块描述里。

---

## D7. 考勤「缺勤」只能靠两次都没打卡推断

**现状**

`calculateIsAbsent(clockInTime, clockOutTime)`：两者都为 null 时置 1，否则置 0。

本轮纠正了一个既有误解：原实现把该规则放在创建路径里，而
`clockIn` / `clockOut` 必然至少写入一个时间，所以**该分支此前恒不触达**，
"缺勤"实际上永远是 0。现在把判定收进 `applyAttendanceStatus`，
语义变为「可被补录等场景显式触发」。但真正的判定缺口仍在：

- 员工全天未打卡时，**根本不会产生记录**，也就没有"缺勤"可言；
- 只打上班卡不打下班卡（或反之），仍判为"不缺席"；
- 无排班概念，无法区分「应出勤日」与「休息日」。

**影响**

考勤报表的缺勤统计目前不具备参考价值，只能用于"有记录者的迟到早退"。

**建议方案**

1. 加「应出勤日」来源（排班表或工作日历），与 `oa_attendance` 做日级别比对，
   缺记录即视为缺勤（建议做成独立的统计接口，**不要**靠写空记录补）;
2. 引入 `status` 枚举字段承载 `normal / late / early_leave / absent / leave / holiday`，
   派生字段只作兼容；
3. 与 D2 一起做，班次和判定标准同一套配置。

**改动面**

- 新表（日历/排班）+ `oa_attendance` 加列 + Service 聚合 + 新接口。

**判定标准**

- 指定「某人某月应出勤 22 天、实打卡 20 天」，接口返回缺勤 2 天及具体日期。

**为什么这轮没做**

这不是 bug 修复，而是功能新增（需要新的域模型和表）。本轮只保证
既有字段的计算口径自洽；要真正产出缺勤结论必须等 D2 的班次模型落地。

---

## D8. 公告无索引

**现状**

`oa_announcements` 无任何索引，列表查询按 `type` / `is_top` / `start_time` 过滤 +
`created_at DESC` 排序，全表扫描。

**影响**

公告通常几十到几百条，全表扫描毫秒级，**当前不是问题**。
`docs/database/Schema.md` 已提示：若数据量上千且列表变慢，补复合索引。

**建议方案**

```sql
ALTER TABLE oa_announcements
  ADD KEY idx_oa_announcements_list (type, is_top, start_time, created_at);
```

**改动面**

DDL 一条。**需要实测慢查询后再加** —— 小表加索引只增写入成本。

**判定标准**

- 用 `EXPLAIN` 验证列表查询 `type` 从 `ALL` 变 `range`/`ref`。

---

## D9. `getToday` 无记录时 `data=null`

**现状**

`GET /api/oa/attendance/today/{userId}` 当天无记录时返回：

```json
{ "code": 200, "message": "ok", "data": null }
```

（本轮已从「分页取第一条 + `orElse(null)`」改为直接调
`AttendanceService#getAttendanceByUserAndDate`，行为未变，但实现变干净了。）

**影响**

前端无法区分「查到了但没有记录」与「请求失败/接口不存在」。
且 `Resp.ok(null)` 与 `Resp.err(404, ...)` 在 `code` 上不同，前端只需看 `code` 能区分，
属于**可接受但不够好**的契约。

**建议方案（二选一，需前端拍板）**

- A｜保持现状，前端按 `code === 200 && data === null` 判"未打卡"。改动为零。
- B｜返回一个空壳对象：
  ```json
  { "code": 200, "message": "ok",
    "data": { "userId": 1, "date": "2026-01-30T00:00:00", "clockInTime": null, "clockOutTime": null } }
  ```
  前端只需 `data.clockInTime === null`。需新增 12 行构造逻辑。

**改动面**

- 方案 A：无；
- 方案 B：`AttendanceController#getToday` 或 `AttendanceService` 一处 + 前端同步。

**判定标准**

- 前端「今日打卡」卡片在无记录时不再显示空白/报错。

**为什么这轮没做**

两种都是合法契约，选哪种应该由前端使用方决定，不该后端单方面改。

---

## D10. OA 三个模块均无鉴权与数据归属校验

**现状**

- `/api/oa/announcements`：只有创建接口从登录态取 `publisherId`；
  更新、删除接口**不校验操作者是否为发布人**，任何登录用户都能改删他人公告。
- `/api/oa/attendance`：`userId` 全部来自 `@RequestParam` / `@PathVariable`，
  **未与登录态比对**。A 用户可查、改、删 B 用户的考勤记录，也可代 B 打卡。
- `/api/oa/leave-requests`：`applicantId` 来自请求体，`approverId` 来自请求参数（见 D4），
  同样未校验归属。

**影响**

这是本轮最严重的一项。假设所有 OA处境 接口都在鉴权路径下（需登录），
那么风险是**横向越权**：任意员工可伪造任意同事的考勤、改任意公告、批任意人的假。
若是内网单组织且用户互信，风险可接受；一旦对外或有审计要求，属高危。

**建议方案**

1. **数据归属**：打卡/考勤一律用登录态 userId，忽略请求里的 userId；
   查他人记录要求管理员角色。
2. **公告**：update / delete 前校验 `publisherId == currentUserId || 是管理员`。
3. **请假**：创建时 `applicantId` 取登录态；审批校验审批人角色（与 D4 合并做）。
4. 在 `SecurityConfig` 里为 `/api/oa/**` 明确角色规则，
   而非依赖"默认需要登录"这一非显式约束。

**改动面**

- 3 个 Controller 的方法签名（**破坏性契约变更**，前端需同步）；
- `SecurityConfig` 增加路径规则；
- Service 增加归属校验与 403 分支（`BusinessException(403, ...)`）；
- 测试补齐越权用例。

**判定标准**

- 用户 A 用自己 token 请求「删除 B 的考勤记录」返回 403；
- 用户 A 用自己 token 请求「批准自己提交的请假」返回 400/403。

**为什么这轮没做**

需先定权限模型（谁是管理员、管理员从哪个字段判、是否已有角色表）。
若凭猜测先写，很可能与既有权限体系冲突，返工成本高于收益。
**建议作为下一轮的独立需求立项。**

---

## 附：本轮未处理但已确认不存在的项

以下东西在梳理阶段曾怀疑存在，核实后确认**不是问题**，记录以免后续重复排查：

| 疑点 | 核实结果 |
|---|---|
| `AnnouncementEntity` 里 `type` 只允许 `normal/urgent`，而 DTO 注释写了 `normal/important/urgent` | 库里是 `VARCHAR(20)` 无枚举约束，DTO 注释的三个值是**对的**，`schema.sql` 的注释掉了 `important`。属注释不准，非缺陷。 |
| `AttendanceService` / `LeaveRequestService` 中有 `IPage`、`List` 导入 | 已确认未使用，本轮已删。 |
| OA 的 `PageResult` 与 `MES` 的 `PageResult` 字段不一致 | 已逐字节 `diff`，**完全一致**，可安全互换。 |
| `oa_leave_requests.status` 的 `cancelled` 是脏数据 | 是设计内的值（撤销），已在 Service 的合法状态集合中登记，并在前端文档补充说明。 |
| `AttendanceController` 里手算零点与 Service > 重复 | 属实，本轮已消除（Controller 改为调 Service）。 |
| `pom.xml` 描述含「报销」但无代码 | 属实，见 D6。 |
