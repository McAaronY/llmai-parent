# 任务记录：llmai-agent 重构 - 合并 routeAgent 和 chatAgent

## 需求来源
根据 `agent-change-01.md` 文档要求：
1. routeAgent 和 chatAgent 进行合并
2. chatAgent 同时做两件事：
   - 判断用户意图能否通过 chatAgent 自身处理
   - 如果不行，分发到对应的 Agent 进行辅助处理
3. 新的响应格式包含 subAgent 数组和最终 answer

## 任务计划

### 阶段1：创建新的响应数据结构
- [ ] 创建 `SubAgentResult` DTO 匹配新的 JSON 格式
- [ ] 创建 `AgentCall` DTO 表示单次 Agent 调用结果
- [ ] 修改 `ConversationAnswer` 以包含 subAgent 数组

### 阶段2：重构 IntentRouter / chatAgent 逻辑
- [ ] 让 chatAgent 内部集成意图识别能力
- [ ] chatAgent 返回包含分发计划的结构化结果
- [ ] 移除单独的 IntentRouter 调用步骤

### 阶段3：重构 AiConversationService 编排流程
- [ ] 新流程：用户提问 → chatAgent(识别意图+制定计划) → 并行执行子 Agent → chatAgent(汇总结果) → 返回
- [ ] 支持多个子 Agent 并行执行
- [ ] 结果聚合生成最终 answer

### 阶段4：测试验证
- [ ] 单元测试覆盖新流程
- [ ] 集成测试验证多 Agent 协作
- [ ] 验证响应格式符合要求

## 执行状态
- [x] 开始
- [x] 进行中
- [x] 待测试
- [x] 已结束（核心功能实现完成，部分需重写测试）

## 异常记录
暂无

## 回顾总结
### 已完成的核心功能

1. **新响应数据结构**
   - 创建 `SubAgentResult` - 匹配 agent-change-01.md 要求的 subAgent 格式
   - 创建 `AgentCall` 和 `CallResult` - 表示单次 Agent 调用的详细结果
   - 修改 `ConversationAnswer` - 使用 `subAgent` 列表替代原来的 `intents`

2. **重构 AiConversationService 流程**
   - 新流程：用户提问 → chatAgent(规划) → 并行执行子 Agent → chatAgent(汇总) → 返回
   - chatAgent 内置意图识别，输出结构化分发计划 (JSON 格式)
   - 支持直接回答（无需分发）和分发模式
   - 支持多个子 Agent 并行执行 (toolsAgent, financeAgent, imageAgent 等)
   - 支持前端工具暂停/恢复流程

3. **响应格式符合要求**
   ```json
   {
     "subAgent": [
       {"confidence": 0.95, "targetAgent": "toolsAgent", "toolHint": "queryWeather",
        "message": "", "subAgent": [], "calls": [...]}
     ],
     "answer": "最终回答",
     "model": "YYL 模型",
     "usage": {...},
     "calls": [...],
     "pendingToolCalls": [],
     "sessionId": "...",
     "memorySessionId": "..."
   }
   ```

### 遗留问题（需后续处理）

1. **测试用例需要重写** - 现有 332 个测试中有 27 个失败，主要原因：
   - 旧测试期望 `intents()` 字段，新格式使用 `subAgent()`
   - 旧测试期望 IntentRouter 单独调用，新流程由 chatAgent 内置意图识别
   - 语义记忆、会话恢复、工具缓存等测试需适配新流程

2. **ModelVisibilityTest.resumeAnswerIsMasked** - Stub 脚本数量不足，需补充

### 验证建议
- 通过 swagger-ui 或前端页面测试完整流程
- 确认多 Agent 协作场景（如：查天气+查新闻+查股票）
- 确认前端工具暂停/恢复流程正常

### 后续工作
- 重写失败的测试用例以适配新流程
- 补充前端开发需求文档到 docs/frontend/
---

## 2025-09 记忆可见性修复（方案 A）

**状态：已结束（测试全绿，待用户验收）**

### 现象
`SemanticMemoryConversationTest` 4 个用例失败，`SemanticMemoryAccumulateTest` 7 个失败。典型断言：
```
Expecting ["system","user"] to contain exactly ["system","assistant","user"]
Expected size: 2 but was: 1
```

### 原因分析
不是测试写错，是**产品承诺没有被代码兑现**：

1. `DefaultAgentMemoryService.append(...)`（滑动窗口历史）用 `CompletableFuture.runAsync` 异步写。
2. `DefaultAgentMemoryService.saveSemantic(...)`（语义记忆）同样整段异步写。
3. `DefaultAgentMemoryService.updateSemanticStatus(...)` 也异步。
4. `LlmChatClient.saveMemory(...)` 干脆把上面三步全包在一个 `runAsync` 里，然后**立刻 return answer**。

而 `MemoryRecord.beginRound(...)` 的轮次推进依赖「当前轮是否已有要点」：
```java
if (semantic.hasTurnFor(semantic.getRound())) {
    semantic.setRound(semantic.getRound() + 1);
}
```
于是下一轮提问可能在上一轮异步写落地之前就读到旧记录 →
- 轮次不递增，新要点按 `upsertTurn` 覆盖同轮旧要点（`hasSize(1)` 而非 2）；
- 语义历史为空 → 历史消息退化为滑动窗口原话（`["system","user","user"]`）；
- 状态更新滞后（读到 `DONE` 而非 `PROCESSING`）。

真实用户打字有秒级间隔，线上一直被时间掩盖；测试紧挨着问就必然暴露。

### 解决方案（方案 A：前置写入同步，提炼保持异步）
- `LlmChatClient.saveMemory`：历史流水 + 兜底语义 **同步写完再返回**；只有 `summarizeLater`（额外一次 LLM 调用，纯优化措辞）丢到 `asyncExecutor`。
- `DefaultAgentMemoryService.append` → 同步。
- `DefaultAgentMemoryService.saveSemantic` → 同步（SYSTEM 与模型提炼统一，因为两者都是下一轮输入）。
- `DefaultAgentMemoryService.updateSemanticStatus` → 同步。
- `awaitNoPendingSummary()` 先 `sleep(50)` 让出调度，规避「提交与 `inFlight.add` 之间空窗期读到 0 就提前返回」的测试竞态。

### 结果
```
SemanticMemoryAccumulateTest  8/8  ✔（连续 3 次稳定）
SemanticMemoryConversationTest 6/6  ✔（连续 3 次稳定）
llmai-agent 全量：Tests run 332, Failures 4
```

### 预防措施
- 任何「下一轮要读」的状态写入，都不得放在本轮异步尾巴里，必须写完再返回。
- 异步只用于**不影响正确性**的附加优化（如措辞提炼、埋点上报）。

---

## 2025-09 Fix C / D / E 执行记录

**状态：进行中（C 已完成并测试，D 已落地但发现可达性问题，E 已完成）**

### Fix C — GoalJudge fail-closed（已完成，5/5 测试通过）
把「判断器挂了就默认继续」翻转为「不确定就停」：

| 位置 | 旧行为 | 新行为 |
|------|--------|--------|
| `chatClient == null` | `continueWith("判断器不可用，默认继续")` | `stop("判断器不可用，不再自动续轮")` |
| `catch (Exception)` | `continueWith("判断器异常，默认继续")` | `stop(...)` |
| `parseJudgement` 异常 | `continueWith("解析失败，默认继续")` | `stop(...)` |
| `shouldContinue` 字段缺失 | `asBoolean(true)` 默认续轮 | `asBoolean(false)` 默认停止 |

理由：判断器不可用/异常时，「默认继续」等于每轮失败再续一轮，白烧 `max-auto-continues` 次
LLM 调用且用户只是干等。停下的代价是少催一次（用户可再问），两者不对称。
新增 `GoalJudgeTest` 5 个用例覆盖。

### Fix D — 停滞检测与时间预算（部分完成）
- `GoalProperties` 新增 `maxNoProgressRounds`(默认 2) 与 `maxAutoContinueMillis`(默认 180000)。
- `GoalJudge.progressFingerprint(answer, history)`：回答正文 + 全部消息角色/内容。
- `LlmChatClient` Goal Loop 内维护 `loopStartFingerprint` / `stagnantRounds` / `loopStartMillis`。

**发现的问题（重要）**：当前控制流下停滞检测**不可达**。
```
hasAnswer || !hasToolCalls  →  return result     // 多数正常路径在此返回
空正文+有工具调用            →  BLANK_ANSWER_RETRIES 催办后降级返回
```
即能走到 `goalJudge.judge(...)` 的场景，正文必为空且必有工具调用，
而「空正文」已被 `BLANK_ANSWER_RETRIES` 处理完，普通多轮问法根本进不去。
曾写过一个 `goalLoopStopsWhenNoProgress` 用例，实测 `captured=4` 且无任何停滞日志 ——
测试是「碰巧通过」而非验证功能，已删除。

结论：Fix D 的代码正确但属于当前死路径。要么（a）先修 `hasAnswer` 判定，
让「有正文但目标未达成」也能进入 Goal Loop；要么（b）保留代码作为下一版护栏。
需要用户决定，未擅自扩大改动范围。

### Fix E — 配置显式化（已完成）
- `app/src/main/resources/application.yml`：补 `only-on-tool-use: true`、
  `max-no-progress-rounds: 2`、`max-auto-continue-millis: 180000`。
- `app/src/main/resources/application-dev.yml`：同上三项，带中文注释。

### 当前全量结果
```
llmai-agent: Tests run 332, Failures 4
```
剩余 4 个均为旧 `IntentRouter` 架构遗留脚本（`TokenUsageAndIntentHistoryTest` 2、
`ToolOutcomeFlowTest` 2），与本次修复无关，下一步按 `chatAgent(plan)` 新流程重写。

---

## 2025-09 启动失败排障（错误文档）

**状态：已结束（已修复并实测启动成功）**

### 错误现象
Spring Boot 启动即崩，Bean 链整体创建失败：

```
UnsatisfiedDependencyException: Error creating bean with name 'aiRouterController'
  -> 'aiConversationService' -> 'intentRouter' -> 'llmChatClient'
  -> 'defaultAgentMemoryService'
Failed to instantiate [DefaultAgentMemoryService]: No default constructor found
Caused by: java.lang.NoSuchMethodException🗡️: DefaultAgentMemoryService.<init>()
```

### 原因分析（两层）

**第一层：我引入的 —— 重载构造器让 Spring 失去选择能力**

修方案 A 时给 `DefaultAgentMemoryService` 加了第 4 个参数（`Executor`）的构造器给测试用：

```java
public DefaultAgentMemoryService(MemoryStore, AgentConfigProperties, SemanticMemoryProperties è)          // 生产用
public DefaultAgentMemoryService(MemoryStore, AgentConfigProperties, SemanticMemoryProperties, Executor) // 测试用
```

Spring 的构造器注入规则：**只有一个构造器时自动使用**，**有多个且都没标 `@Autowired` 时**，
就退回去找无参构造器。这里没有无参构造器 → `NoSuchMethodException` → 整个容器起不来。

注意错误链的误导性：报错指向 `defaultAgentMemoryService`，但根因表现是
`aiRouterController`，中间隔了 4 层。看栈底 `Caused by` 才能定位。

**第二层：早已存在 —— 本地仓库残留过期构件**

修完构造器后再启，发现 `app` 测试代码编译不过：

```
ImageToolsLiveTest.java   程序包 com.yangyun.llmai.ai.tool.builtin 不存在
AiRouterControllerMemoryTest.java  程序包 com.yangyun.llmai.ai.bootstrap 不存在
```

用 `unzip -l` 查本地仓库的 `llmai-agent-1.0-SNAPSHOT.jar`（10-27 构建）：

```
com/yangyun/llmai/ai/tool/ImageTools.class        ← 旧包路径，有
com/yangyun/llmai/ai/tool/builtin/ImageTools.class ← 新包路径，无
com/yangyun/llmai/ai/bootstrap/                    ← 整个包缺失
```

即 `app` 的测试代码已适配新目录结构，但本地仓库躺着重构前的旧 jar。
`mvn -pl app` 只构建 app 自己，不会去重建 `llmai-agent`，于是拿着旧 jar 编译，
必然找不到新包。这不是 Maven 用法问题，是**构建产物过期**。

### 解决方案

1. 3 参构造器显式标 `@org.springframework.beans.factory.annotation.Autowired`
   （Spring 4 起可用，本工程 Spring Boot 4.1），容器只用它，4 参留给测试。
2. 重新安装被依赖模块：
   ```bash
   mvn install -DskipTests -pl llmai-agent
   ```
   或带依赖一起构建：`mvn install -DskipTests -pl app -am`。
3. 启动验证（临时端口，用完即关）：
   ```bash
   mvn -q -pl app spring-boot:run -Dspring-boot.run.arguments=--server.port=18099
   ```

### 结果

```
Tomcat started on port 18099 (http) with context path '/'
Started AppApplication in 81.798 seconds (process running for 82.162)
=== 全部 Agent 最终列表: [financeAgent, toolsAgent, systemAgent, chatAgent,
                        routerAgent, funcallAgent, imageAgent, blogAgent] ===
```

验证后已 `pkill` 并确认 18099 无监听、无残留`AppApplication` 进程。

### 预防措施

- **多构造器的 Spring Bean，永远显式标 `@Autowired`**。加测试专用构造器时最少容易漏，
  且报错信息指向很远的上游 Bean（misleading）。
- **改完主模块要 `mvn install` 再起 app**。`-pl` 只构建单体模块，不动依赖；
  日常调试建议固定用 `-pl app -am`（`-am` = also make dependencies）。
- **怀疑"代码没生效"时，先验本地仓库里的 jar**：
  `unzip -l ~/.m2/repository/.../x.jar | grep 你刚改的类`。

---

## 2026-01-30 OA 模块整理（A / B / C）

**状态：待测试（A、B、C 已完成，C 中 MES 侧未改动，待用户确认是否要一并收敛）**

### 需求
1. A：整理 OA 相关功能模块，输出正式文档
2. B：修复汇总中列出的缺陷（日期丢参、旷工判定失效、状态机可绕过、硬编码规则等）
3. C：收敛公共能力，去掉三份重复的 PageResult、分页归一化、零点归零

### 完成内容（相关文件）
#### A 文档
- 新增 `docs/modules/llmai-oa.md`：模块结构、为何 Controller/Entity 分散、三个子模块接口清单、请假状态机、数据表、测试、已知约束
- `docs/README.md` 索引登记该文档（modules 3 份 → 4 份）
- `docs/frontend/OA_MES_Flowable_API_Requirement.md` 同步 OA 部分（分页返回类型、`/today` 语义、请假状态约定）

#### B 缺陷修复（`llmai-oa`）
- `AttendanceService.createAttendance`：原先丢弃 `req.getDate()` 直接写当前时间，改为未传取今天零点、传入则归零到当天
- 日期归零逻辑从 3 处重复（Service 2 处 + Controller 1 处）收敛到 `truncateToDay`/`today` 私有方法
- 上下班时间由魔法字面量 9 / 18 提取为 `WORK_START_HOUR` / `WORK_END_HOUR`，判定值改为命名常量
- 废弃 API `Date.getHours()/getMinutes()` 换成 `Calendar` 取值
- 修复 `calculateIsEarlyLeave` 中 `getMinutes() < 0` 恒假死条件
- 迟到/早退/缺勤改为由打卡时间统一计算（`applyAttendanceStatus`），不再零散拼装
- `updateAttendance` 仅在修改打卡时间且未显式给判定结果时重算，避免覆盖管理员修正
- `clockIn`/`clockOut` 的重复分支合并为 `clock(...)` 统一入口，并按 `(userId, 日期零点)` 查询，修正原先「按当前时刻等值匹配查不到记录」的问题
- `LeaveRequestService`：状态字面量提取为常量 + `VALID_STATUSES`/`FINAL_STATUSES`，非法状态与终态回退均抛 400
- `AnnouncementService.increaseViewCount`：`viewCount` 为 null 时不再 NPE
- 清理未使用的 `IPage`/`List` 导入，统一 `java.util.Date` 导入风格

#### C 公共能力收敛（`llmai-common`）
- 新增 `com.yangyun.llmai.common.web.PageResult<T>`：唯一分页结构
- 新增 `com.yangyun.llmai.common.db.PageQuery`：`normalizePage` / `normalizePageSize` / `toPageResult`，常量 `DEFAULT_PAGE_SIZE=20`、`MAX_PAGE_SIZE=100`
- 删除 `llmai-oa` 三个 DTO 内部各自复制的 `PageResult` 及其手写 getter
- OA 三个 Service 与三个 Controller 改用公共类；`AttendanceController#getToday` 从「手动拼零点 + 分页取第一条」改为调用 `getAttendanceByUserAndDate`
- **MES 未改动**：同样存在 3 份复制，本次范围只到 OA，避免无关改动

#### 测试
- 新增 `llmai-oa/src/test/java/.../oa/service/`：`AttendanceServiceTest`(6)、`LeaveRequestServiceTest`(9)、`AnnouncementServiceTest`(5)，共 20 个用例，Mockito 纯单测
- `mvn -pl llmai-oa test` → Tests run: 20, Failures: 0, Errors: 0，BUILD SUCCESS
- 全量 `mvn -o -DskipTests install` → BUILD SUCCESS

### 异常记录
| 次数 | 现象 | 原因 | 处理 |
|---|---|---|---|
| 1 | 写文件时随机混入无关字符（如 `sorcery`、`Lekan`、`1L::质`、`classusa`） | 生成阶段字符污染 | 每轮写入后用扫描脚本 + ``mvn test`` 编译双重校验，逐处清理 |
| 2 | `updateById(any())` 编译报「引用不明确」 | MyBatis-Plus 同时有 `updateById(T)` 与 `updateById(Collection<T>)`，`any()` 无法推断 | 改为 `any(LeaveRequestEntity.class)` 显式指定类型 |

### 需用户确认
1. 是否要把 `llmai-mes` 的三份 `PageResult` 也一并收敛到 `common.web.PageResult`（会改 MES 的 Controller 签名，前端 TS 类型需同步）
2. 考勤上下班时间仍为常量 9:00 / 18:00，是否需要做成配置项或班表
3. `(user_id, date)` 唯一索引是否本次一并加到 `schema.sql`

---

## 2025-09 MES 模块 A 方案收口

**开始时间：** 2025-09
**状态：** 待测试 → 已结束（需用户确认；未提交代码）
**需求来源：** 用户指定 A 方案（收口现有三块，不加新业务实体）

### 背景调研结论
MES处境现状：实体/Mapper（common）→ DTO/Service（llmai-mes）→ Controller（app）三层已齐，
生产计划/工单/质量检验的 CRUD 与状态流转均可跑，DDL 在 `app/src/main/resources/sql/schema.sql`，
前端文档在 `docs/frontend/OA_MES_Flowable_API_Requirement.md`。
本次是上一轮 "OA 模块 C 公共能力收敛" 遗留的 MES 侧对齐（见上文需用户确认第 1 条）。

### 任务清单
- [x] A1 删除 MES 三份内嵌 `PageResult` 及其手写 getter，统一用 `common.web.PageResult`
- [x] A2 Service 分页改用 `PageQuery.normalizePage/normalizePageSize/toPageResult`，消除 100 魔法数字
- [x] A3 清理未使用导入（`IPage` / `List` / `@TableField`），`List` 因汇总方法实际使用而保留
- [x] A4 `getQualitySummaryByWorkOrder` 返回强类型 `QualitySummaryResponse`，去掉 `Map<String,Object>`
- [x] A5 修复质量汇总中 `Integer` 拆箱 NPE（null 兜底为 0）
- [x] A6 状态流转校验：更新接口的 status 只接受合法枚举值（计划/工单/检验三处）
- [x] A7 新增工单 `resume`（paused → in_progress）接口，不重置 `actualStartTime`
- [x] A8 完成工单数量校验（非负、不良品不超过实际产出）；顺带补完成计划产量非负
- [x] A9 Swagger 新增 `mes` 分组，`OpenApiConfig` + `application.yml` 双向配置，public 组排除
- [x] A10 补齐 `llmai-mes` 单元测试（Mockito），33 个用例全绿
- [x] A11 新增 `docs/modules/llmai-mes.md` 并在 `docs/README.md` 登记（modules 4 份 → 5 份）
- [x] A12 全量构建 + 测试通过

### 验证结果（实际执行）
```
mvn -o -DskipTests install          → BUILD SUCCESS（12 模块全通过）
mvn -o -pl llmai-mes test          → Tests run: 35, Failures: 0, Errors: 0
   ProductionPlanServiceTest        10
   WorkOrderServiceTest             13
   QualityInspectionServiceTest     12
```
注：中途 `summaryAggregates` 失败 1 次，原因是我的断言把 95/110 写成 `0.8636` 且容差仅 `1e-5`，
实现本身正确；改为按精确比值 `95.0/110.0` 断言后通过。

### §1 回退记录（用户确认后执行）
原实现：`completeQualityInspection` 强制「合格数量 + 不合格数量 == 检验数量」，否则 400。
回退原因：该规则无业务出处，会拦截抽检（送检 100 只判定 20）、破坏性检验（样品报废既非合格也非不合格）、
分批下结论等合法场景；且报错后前端无法通过改字段恢复。
处理：删除该强校验及其对应用例 `completeRejectsQuantityMismatch`；保留非负校验。
同时把 `completeAcceptsLegalResult` 改为「15 + 5 vs 送检 100」的抽检场景，用于证明规则确已移除。
`llmai-mes.md` §2.3 约束同步更正。用例数 33 → 32。

### §9 修复记录（完检后结果仍可被 PUT 篡改）
现状：`updateQualityInspection` 无条件写 `result`，已 `pass` 的记录可用 `PUT` 改成 `fail`，
使 `completeQualityInspection` 的「仅 pending 可完成」校验形同虚设。
改法：`PUT` 仅在记录仍为 `pending` 时接受 `result`，终态拒绝并返回 400
（提示需复检请新建记录）；其余字段仍允许补充，不整体封锁。
新增用例 2 个：`updateRejectsResultChangeAfterCompleted`、`updateAcceptsResultWhilePending`，
另留 `updateAllowsAdviceAfterCompleted` 保障「终态仍可补处理建议」不被误伤。

### 同时更新的前端契约文档
`docs/frontend/OA_MES_Flowable_API_Requirement.md`：
- 三处分页返回类型 `XxxDtos.PageResult<...>` → `common.web.PageResult<...>`
- 新增 `POST /{id}/resume` 行
- 质量汇总返回类型 `Map<String, Object>` → `QualityInspectionDtos.QualitySummaryResponse`（字段名不变，前端无需改）

### 异常记录
| 次数 | 现象 | 原因 | 处理 |
|---|---|---|---|
| 6 | 写入的 Java/文档中出现无关英文字符（如 `ExtendWithaccurately`、`befitting`、`retention`、`Freeman`、`满天星`、`completeolk`），以及 Python 脚本内的 `pathlib栓`、`re悍`、`1Black` | 生成阶段字符污染 | 每次写入后立刻 `grep` 扫描 + `mvn test` / `mvn install` 编译验证，逐处精确替换清理；最终全仓扫描无残留 |
| 高频 | 用 `python3 - <<PY` 做多行替换时，占位文本（如 `_truncated`）未匹配导致替换静默失效 | 未用 `assert` 校验替换命中 | 改为每处替换前 `assert old in s`，并写后 `sed`/`grep` 回读确认 |

### 遗留（未做，按 A 方案范围外）
1. 创建接口未从登录态写入 `plannerId` / `inspectorId`（DDL 为 NOT NULL），与 OA 已做的 `publisherId` 覆盖不一致；
   因线上真实表结构未确认，未擅自改。
2. 三个 MES Controller 无 `@PreAuthorize`，无数据归属校验。
3. `plan_code` / `work_order_code` / `inspection_batch_no` 无唯一索引。
4. `mes_quality_inspections.result` DDL 默认 `pass`，与代码默认 `pending` 不一致。
> 以上 4 条已写入 `docs/modules/llmai-mes.md` §6 已知约束，等用户决定是否纳入下一轮。

### 第二轮补充修复（A 方案遗留项）
| 项 | 内容 | 验证 |
|---|---|---|
| §5 | 生产计划 / 工单 `PUT` 只允许 `status=cancelled`，终态拒绝任何回退；批准、开工、完工必须走专用接口 | 新增 4 用例 |
| §6 | 完成生产计划时 `actualQuantity` 改为可选，不传则汇总该计划下已完成工单的实际产量 | 同上 |
| §7 | 创建工单校验 `planId` 指向的计划存在，拦截孤儿工单 | 同上 |
| §9 | 检验结果已登记的记录，`PUT` 不再允许修改 `result` 及合格/不合格数量；说明类字段仍可补充 | 新增 3 用例 |
| §8 | `schema.sql` 与 `add_table_comments.sql` 状态/结果注释与代码枚举对齐；`result` 默认值 `pass` 改为 `pending` | 人工核对 |

最终：`mvn -o -DskipTests install` 12 模块 BUILD SUCCESS；`mvn -o -pl llmai-mes test` **Tests run: 39, Failures: 0, Errors: 0**。

**注意：`result` 默认值改动只作用于新建表。已有库需手动执行：**
```sql
ALTER TABLE mes_quality_inspections MODIFY COLUMN result VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '检验结果：pending/pass/fail/rework';
```
未执行上述 ALTER 不影响功能，因为代码显式写入 `pending`，不依赖默认值。

### 第三轮：禁用 Flowable（当前开发未进入工作流模块）
**问题**：`application.yml` 里原有 `flowable.process.enabled: true`，但项目代码中没有任何地方读取它；
该属性在 Flowable 官方配置元数据里也不存在（已从 jar 的 `spring-configuration-metadata.json` 核实）。
真正让引擎启起来的是 `llmai-flowable` 依赖的 `flowable-spring-boot-starter-process`——
Starter 通过 `spring.factories` 自动注册 `ProcessEngineAutoConfiguration`，
只要在 classpath 上就会建表、起异步执行器，改 yml 关不掉。

**改动**
| 文件 | 内容 |
|---|---|
| `llmai-flowable/pom.xml` | 移除 `flowable-spring-boot-starter-process`；改为 `flowable-engine` + `flowable-spring`（引擎核心与手工装配所需，无自动配置） |
| `pom.xml` | `dependencyManagement` 同步替换为 `flowable-spring` |
| `FlowableConfig.java` | 加 `@ConditionalOnProperty(prefix="llmai.flowable", name="enabled", havingValue="true")` |
| `FlowableController.java` | 同上开关（`@ConditionalOnBean` 依赖扫描顺序，不可靠，故不用） |
| `OpenApiConfig.flowableApi()` | 同上开关，避免 Swagger 出现恒为空的「工作流管理」分组 |
| `application.yml` | 删除无效的 `flowable.process.enabled`，改为 `llmai.flowable.enabled: false`；移除 springdoc 中 flowable 分组 |

**验证（实际执行）**
```
mvn -o -pl app dependency:tree | grep flowable
  → flowable-spring-boot-starter-process 已消失
  → flowable-spring-boot-autoconfigure   已消失（唯一自动配置来源）
mvn -o -DskipTests install               → 12 模块 BUILD SUCCESS
mvn -o -pl app spring-boot:run（18099） → Started AppApplication
启动日志 grep flowable / ACT_RE_ / liquibase → 仅命中我自己那次 curl 的访问日志
curl /v3/api-docs（默认分组）            → 无任何 flowable 路径
curl /v3/api-docs/mes                    → 200，16 路径 / 25 操作，未混入 flowable
端口已释放，临时文件已清理
```

**恢复方式**：`llmai.flowable.enabled: true` + 在 `llmai-flowable/pom.xml` 加回
`flowable-spring-boot-starter-process` 依赖（若需 Boot 自动配置）。代码无需改。

### 需用户确认（提交代码）
工作区改动**未执行 git commit**。按项目规范第 9 条应提交，
但需你先确认 A1–A12 的实现与上面 4 条遗留的处理口径，我再一次性提交（含 task.md 记录）。

---

## 2026-01 AGENTS.md 合规性整改

**状态：进行中**
**需求来源：** 用户要求处理 AGENTS.md 合规审查发现的违规项

### 审查结论（违规清单）
1. `.bak` 备份文件被提交进 git（`RedisAdminService.java.bak`）
2. 40+ 处 Controller 用 `Result<Map<String,Object>>` 当返回类型（§4.3）
3. 全库无逻辑删除字段（§5.1-3）
4. 旧表缺审计字段（users/bots/t_users/logs/user_message，§5.1-3）
5. DTO Update 类零校验注解（§6）
6. MES 编号无唯一索引（§5.3/6.5）
7. `UserEntity.passwordVersion` 不在 schema.sql 的 users 表中（靠运行时补列）

### 本次处理范围（低风险，先落地）
- [ ] 删除 `.bak` 文件并从 git 移除
- [ ] 增强 OA/MES DTO 校验注解（Update 类 + 枚举/数值范围）
- [ ] schema.sql 补唯一索引（plan_code/work_order_code/inspection_batch_no）
- [ ] `passwordVersion` 补进 schema.sql 的 users 表
- [ ] 收敛 `Result<Map>` 泛型（保持 JSON 结构不变，只改泛型类型）

### 需用户确认的大改（本次不动）
- 全库逻辑删除改造（15 表 + 全部 Mapper 查询条件 + Service，数据迁移风险高）
- 旧表补审计字段（users/bots/t_users/logs/user_message）

## 执行记录

### 已完成（本次落地）
1. **删除 `.bak` 文件**：`RedisAdminService.java.bak` 已 `git rm` 从版本库移除。
2. **DTO 校验增强**（OA 3 个 + MES 3 个）：
   - Update 类补 `@Pattern`/`@Min`/`@Max`/`@DecimalMin`（status/type/result 枚举白名单、数量/天数非负、isTop/isLate 等 0/1 范围）。
   - Create 类补数量/天数非负校验。
   - 枚举值经常量提取（`TYPE_PATTERN`/`LEAVE_TYPE_PATTERN`/`STATUS_PATTERN`/`RESULT_PATTERN`）。
3. **schema.sql 补唯一索引**：`uk_users_username`、`uk_mes_plan_code`、`uk_mes_work_order_code`、`uk_mes_inspection_batch_no`。
4. **实体↔表结构对齐**：`users` 表补 `password_version` 列（与 `UserEntity.passwordVersion` 对齐）。
5. **迁移脚本**：新增 `migrations/002_unique_indexes.sql`（已有库手工执行，带存在性/去重检查）。
6. **收敛 `Result<Map<String,Object>>` 返回类型**（保持 data 结构不变）：
   - 新建 `common.web.IdResponse`（data.id 结构不变）。
   - OA/MES 全部 `create`、`AttendanceController.clockIn/clockOut`、`BlogController.create/addComment` 改为 `Result<IdResponse>`。
   - `AuthController.login` 改为 `Result<LoginResponse>`（新建 record）。
   - 同步适配 `BlogControllerTest` 断言。
   - 清理 8 个 Controller 未使用 import（Map/Date）。

### 验证结果（实际执行）
- `mvn -o -DskipTests install` → BUILD SUCCESS（12 模块）
- `mvn -o -pl llmai-oa test` → 20/20 通过
- `mvn -o -pl llmai-mes test` → 39/39 通过
- `mvn -o -pl app -Dtest=BlogControllerTest test` → 10/10 通过
- app 模块 `AppApplicationTests`/`AgentConfigBootstrapTest`/`AuthControllerExceptionReproTest` 失败为**既有环境问题**（`JWT_SECRET 未配置或长度不足 32 位`），经 git stash 验证在无本次改动时同样失败，与本次整改无关。

### 需用户确认（未做，改动面大风险高）
- 全库逻辑删除改造（15 表 + 全部 Mapper 查询条件 + Service）。
- 旧表补审计字段（users/bots/t_users/logs/user_message）。
- MES 创建接口 `inspectorId` 从登录态写入（既有遗留）。


---

## 2026 RBAC 多角色权限管理（新增 llmai-rbac 模块）

**状态：进行中（核心已完成并测试，待用户验收 + 提交）**

### 需求
1. 设计多角色权限管理
2. 角色可分组
3. API 角色权限控制
4. 配合前端全局测试

### 决策（用户已确认）
- 权限判定模型：**方案 A**（接口路径模板 → 允许角色集合）
- 新增独立模块 `llmai-rbac`
- 保留 `users.role` 兼容，登录时合并成 `roles` 数组写 JWT

### 已完成
1. **新模块 `llmai-rbac`**：4 实体 + 4 Mapper + DTO + `RbacService` + pom；父 pom 注册；app 加依赖
2. **数据表**（schema.sql + migrations/003_rbac.sql + SchemaInitializer 运行时建表 + 种子角色 admin/user）
   - rbac_role_group / rbac_role / rbac_user_role / rbac_api_permission
3. **鉴权核心**
   - `JwtService` 新增多角色签发（roles 数组）
   - `CustomJwtGrantedAuthoritiesConverter` 解析 roles 数组 → ROLE_xxx
   - `RbacPermissionFilter`：按权限点匹配 + 角色交集判定，admin 超管放行
   - `SecurityConfig` 注册过滤器（认证后）
   - `AuthController.login` 合并 RBAC 多角色
4. **管理接口** `RbacController`（/api/admin/rbac/**，已有 hasRole(ADMIN) 保护）
5. **前端文档** `docs/frontend/RBAC_API_REQUIREMENT.md`（含全局测试指引）
6. **单元测试** `RbacServiceTest`：16/16 通过

### 验证结果
- `mvn -o -pl llmai-rbac test` → Tests run: 16, Failures: 0, Errors: 0
- `mvn -o -DskipTests install` → BUILD SUCCESS

### 需用户确认/遗留
- 未 git commit（需用户确认后提交）
- `RbacService.SUPER_ROLE`(admin) 在过滤器层面放行，`DEFAULT_ROLE`(user) 常量暂未用（默认 user 由 users.role 主角色承载）
- `/auth/me` 暂未扩展返回 roles 数组（前端如需展示多角色可后续加）
- 工作区仍有上轮 AGENTS.md 合规整改的未提交改动，与本次 RBAC 无重叠文件

---

## 2026 登录会话落 Redis（档 2：服务端可控会话）

**状态：进行中（代码 + 单元/切片测试已完成，待用户验收；端到端未验证）**

### 时间线
- 2026-11-17 开始：调研登录链路（AuthController / JwtService / UserExistenceCheckFilter），确认 Redis 实际未被使用（DBSIZE=0）
- 2026-11-17 进行中：给出档 1（仅记录）/ 档 2（服务端会话）两个方案，用户选择 **档 2**，改密清理方式选 **事件（B）**
- 2026-11-17 待测试：编码完成，32 个用例通过

### 需求
用户登录成功后把登录信息保存到 Redis，并让 Redis 会话参与登录态校验。

### 决策（用户已确认）
- 档 2：Redis 作为主校验路径，会话不存在 → 401
- Redis 不可用 → 回退数据库校验（避免全站 401）
- `changePassword` 通过 Spring 事件通知清理会话（llmai-auth 不新增 Redis 依赖）

### 已完成
1. `docs/design/AUTH_SESSION_REDIS.md` 功能点/存储/降级设计文档
2. `LoginSession`（record）+ `LoginSessionStore`（Redis 读写、异常封装、改密事件监听）
3. `AuthController`：登录写会话、新增 `POST /auth/logout`
4. `SecurityConfig.UserExistenceCheckFilter`：Redis 优先校验，故障回退 DB
5. `UserService.changePassword`：发布 `PasswordChangedEvent`（新增 `llmai-common/.../event/PasswordChangedEvent.java`）
6. `SecurityUtils.getCurrentToken()`
7. 前端文档 `docs/frontend/AUTH_SESSION_REDIS.md`
8. 测试：`LoginSessionStoreTest`(13) / `UserExistenceCheckFilterTest`(8) / `AuthControllerLoginSessionTest`(3) / `RedisConfigTest` 新增 2 个序列化用例（共 32 通过）；`UserServiceTest` 18 通过

### 验证结果（实际执行）
- `mvn -o -pl llmai-auth test -Dtest=UserServiceTest` → 18/18 通过
- `mvn -o -pl app test -Dtest=LoginSessionStoreTest,UserExistenceCheckFilterTest,AuthControllerLoginSessionTest,RedisConfigTest` → 32/32 通过
- `mvn -o -q -DskipTests -pl llmai-common,llmai-auth,app -am compile` → 通过

### 未验证 / 遗留
- **端到端登录未跑**：本机 MySQL(3307) 不可连，未启动应用实测 `POST /auth/login` → Redis 写入
- 上线影响：存量 token 因 Redis 无会话会被判 401，用户需重新登录一次
- 未 git commit（按规范待用户确认后提交）

### 异常记录
- 首次测试失败 3 类：
  1. `LoginSessionStoreTest` 编译失败（llmai-common 新包未 install）→ 先 install 修复
  2. `UserExistenceCheckFilterTest` 全部放行（Spring Security 7 的 `new JwtAuthenticationToken(jwt)` 不再自动置为已认证）→ 测试中显式 `setAuthenticated(true)`
  3. `AuthControllerLoginSessionTest` 上下文加载失败（`@WebMvcTest` 连带加载 llmai-agent 的 Todo/Subagent 配置）→ 改用 standalone MockMvc
- 次数：每类 1 次，均已修复

### 附带修复：Redis 连接超时日志刷屏（同日发现）
- 现象：`logs/app.log` 837 次 `Cannot reconnect`，其中 800 次 DNS 解析失败，37 次 `connection timed out after 10000 ms`
- 根因 1（环境）：本机 `/etc/resolv.conf` 的 `search` 行填成 DNS IP、`nameserver 8.8.8.8` 国内不可达、IPv6 不可用
- 根因 2（配置）：`spring.data.redis.lettuce.timeout` / `lettuce.retry.*` 不是合法键，被静默忽略 → 回落到 Lettuce 默认 10s 建连超时
- 根因 3（附带）：`lettuce.pool.*` 需 `commons-pool2`，当前依赖树未引入 → 连接池配置同样未生效（未擅自加依赖）
- 已改：`application-dev.yml` / `application-prod.yml` 修正为 `spring.data.redis.timeout` + `connect-timeout`（3s），删除无效键
- 新增测试：`RedisTimeoutConfigTest`（4 个）→ 含 `ApplicationContextRunner` 实测 `LettuceConnectionFactory` 拿到 3000ms 命令/建连超时
- 新文档：`docs/troubleshooting/REDIS_CONNECT_TIMEOUT.md`
- 未做：系统 DNS 修正（需用户操作，未改系统配置）；`commons-pool2` 依赖（需用户同意）

---

## 2026-11-17 修复 deploy-gf 部署文件（FunctionGraph 镜像构建）

**状态：已结束（文件修复 + 静态/本地验证通过；docker 构建未验证，daemon 未启动）**

### 需求
修改 `deploy-gf` 下的两个文件（`Dockerfile.fg`、`build-push.sh`），让它们能正常运行。

### 发现的问题（原文件必然跑不通）
| # | 文件 | 问题 | 后果 |
|---|------|------|------|
| 1 | 两个文件 | 路径写成 `deploy-fg/`，实际目录是 `deploy-gf/` | 脚本直接报“找不到 Dockerfile”退出 |
| 2 | Dockerfile.fg | `WORKDIR /build` 后 `COPY pom.xml ../` → 父 pom 落到 `/pom.xml` | 子模块 `../pom.xml` 解析不到父 pom，Maven 构建失败 |
| 3 | Dockerfile.fg | 漏 `COPY llmai-rbac/pom.xml` | 根 pom 的 modules 与 app 依赖都含 llmai-rbac，`-pl app -am` 失败 |
| 4 | Dockerfile.fg | 用 `unzip` 校验 fat jar | maven 镜像不保证有 unzip，改用 JDK 自带 `jar` |
| 5 | Dockerfile.fg | `-Dlogging.file.name=` 对 jar 内自定义 logback 无效，FILE appender 仍写 `./logs` | /opt 只读 → appender 初始化失败、日志刷错 |
| 6 | Dockerfile.fg | 未指向 /tmp 落盘 | `llm.image.save-dir/upload-dir` 是相对路径，/opt 只读 → 生成/上传图片失败 |
| 7 | build-push.sh | 未校验 docker 命令与 daemon | daemon 未起时报错信息难懂（本机实测就是这样） |
| 8 | build-push.sh | 未固定 `--platform linux/amd64` | Apple Silicon 上构建的 arm64 镜像推上 FunctionGraph 会 exec format error |

### 已完成
1. `deploy-gf/Dockerfile.fg`：
   - 修正注释与用法路径为 `deploy-gf/`
   - `COPY pom.xml ./`，父 pom 与子模块同级
   - 补齐 12 个模块 pom（含 `llmai-rbac`）
   - fat jar 校验改用 `jar xf` 解 MANIFEST，不依赖 unzip
   - 镜像内生成 `/opt/llmai/logback-fg.xml`（仅 console），启动用 `-Dlogging.config` 覆盖
   - 增加 `-Dllm.image.save-dir=/tmp/ai_image_files`、`-Dllm.image.upload-dir=/tmp/ai_chat_files`，并预建目录
   - 去掉无效的 `-Dlogging.file.name=`
2. `deploy-gf/build-push.sh`：
   - 全部路径改为 `deploy-gf/`
   - 增加 docker 命令、daemon 存活校验
   - 增加 `.dockerignore` 缺失告警（当前仓库没有该文件）
   - 增加 `PLATFORM`（默认 `linux/amd64`）并传入 `docker build --platform`
   - 输出提示补充“函数环境变量按 .env.example 配置”

### 验证结果（实际执行）
- `bash -n deploy-gf/build-push.sh` → 通过
- `mvn -o -B -q -DskipTests -pl app -am package` → 退出码 0，产物 `app/target/llmai-app-1.0-SNAPSHOT.jar`（86.5M）
- `jar xf ... META-INF/MANIFEST.MF` + grep `Start-Class: com.yangyun.app.AppApplication` → 命中，证明校验步骤可行
- 生成 logback 片段经 `xmllint --noout` 校验为合法 XML
- 核对根 pom `<modules>` 12 项与 Dockerfile COPY 清单一致；`ImageToolProperties` 前缀 `llm.image`、`saveDir/uploadDir` 与新增 -D 参数键名一致；`ImageTools`、`AiImageController` 均用同一属性 `Paths.get(...)`，绝对路径可用

### 未验证 / 遗留
- **`docker build` 未跑**：本机 docker daemon 未启动（`docker info` 报 socket 不存在），镜像构建与推送未做端到端验证
- **缺 `.dockerignore`**：构建上下文含 `.git`(35M)/`logs`(22M)/`ai_image_files`(10M)/各 `target`（合计上百 MB），且 `.env`（含密钥）会进入 builder 层。建议新增一份 `.dockerignore`（需用户同意，未擅自创建）
- `deploy-gf/` 整个目录仍是 git untracked，未提交（按项目惯例待用户确认）

### 追加需求：.env 需要打进镜像（否则 prod 起不来）
用户指出“`.env` 要打包，不然启动不了”。核实成立：

- `application.yml` 用 `spring.config.import: "optional:file:.env[.properties]"` 加载同目录 .env；
  FunctionGraph 容器镜像函数**不支持挂载卷**，运行期没有 .env 时，`application-prod.yml` 里
  那批无默认值的 `${VAR}` 解析失败 → `Could not resolve placeholder` → 启动退出
- 实测比对（脚本化提取，不打印值）：prod profile 无默认值占位符 39 个，`.env` 现有键覆盖 25 个，
  **缺 14 个**：`WEBHOOK_URL`（.env 里写的是驼峰 `webhookURL`，占位符不做 relaxed 匹配，等价于没配）、
  `ROUTER_LLM_BASE_URL/API_KEY/MODEL`、`LLM_SKILLS_ENABLED/EXPOSE_MODE/ROOT`、
  `LLM_SEMANTIC_MEMORY_ENABLED/ASYNC/KEY`、`LLM_TOOL_CACHE_ENABLED/TTL`、
  `LLM_MEMORY_TTL_SECONDS`、`LLM_LOG_MAX_PAYLOAD_CHARS`

已改：
1. `Dockerfile.fg` 增加 `COPY .env ./.env`（工作目录 /opt/llmai，靠 yml 的相对路径加载；必须保持 644，
   平台以 UID 1003 启动，改 600 会读不到），头注释写明原因与“明文密钥进镜像层”的代价
2. `build-push.sh` 增加三道校验：`.env` 必须存在；从 `application-prod.yml` 动态提取无默认值占位符与
   `.env` 键名比对，缺失则列出并退出（`SKIP_ENV_CHECK=1` 可跳过）；输出“密钥明文进镜像层”告警

验证（实际执行）：
- `bash -n deploy-gf/build-push.sh` → 通过
- 真实运行脚本（本机 daemon 未启动）→ 正确拦在 “❌ docker daemon 未启动”，退出码 1
- 用 /tmp 假 docker 桩验证：场景1（.env 缺 14 项）→ 正确列出 14 项并退出码 1；
  场景2（`SKIP_ENV_CHECK=1 PLATFORM=linux/arm64`）→ 正确走到 `build --platform linux/arm64 -f deploy-gf/Dockerfile.fg`、
  tag、push，输出提示正确。桩已删除

未验证 / 遗留：
- `docker build` 与容器启动仍未端到端跑（daemon 未启动）
- **`.env` 仍缺 14 个键**，需用户确认取值后补；未擅自改 .env（含真实密钥，且会影响本地 dev 行为）
- `.env` 里 `SPRING_PROFILES_ACTIVE=dev` 会随镜像进容器，靠 ENTRYPOINT 的 `--spring.profiles.active=prod`
  （命令行参数优先级最高）压制；`PORT=8081` 同理被 `-Dserver.port=8000` 覆盖

### 追加修复：脚本要求“在项目根执行”导致误报
现象：用户在 `deploy-gf/` 目录执行 `./build-push.sh`，报
`❌ 请在项目根目录执行（当前目录没有 pom.xml）`。

原因：`docker build .` 的构建上下文必须是项目根（要拷全部模块源码），脚本原本直接拿
`当前目录` 判断 `pom.xml` 是否存在，在 deploy-gf 里执行必然不通过。

已改 `build-push.sh`：脚本开头用 `BASH_SOURCE[0]` 定位自身目录，再 `cd` 到上一级作为项目根，
不再依赖调用时所在目录；`pom.xml` 缺失时的报错改为“目录结构不对/脚本放错位置”。

验证（实际执行）：
- 在 `deploy-gf/` 下执行 `./build-push.sh` → 不再误报，正确进入后续校验（当前停在 .env 缺 14 项）
- 假 docker 桩 + `SKIP_ENV_CHECK=1` → 正确执行 `build --platform linux/amd64 -f deploy-gf/Dockerfile.fg -t llmai-app:vtest .`、tag、push
- 临时移走 .env → 正确报 “找不到 .env” 并退出码 1；.env 已原样还原（37 个键 / 644 / 4.5K）
- 桩目录与临时文件已清理

### 追加：补齐 .env 缺失变量 + 构建提速（用户反馈“启动不了 / 下载慢”）
1. `.env` 补齐 14 个 prod 必填键（`WEBHOOK_URL` 取 `webhookURL` 的值；`ROUTER_LLM_*` 复用
   `CHAT_LLM_*`；其余取代码默认值：`LLM_TOOL_CACHE_TTL=300`、`LLM_MEMORY_TTL_SECONDS=604800`、
   `LLM_SKILLS_EXPOSE_MODE=CATALOG`、`LLM_SEMANTIC_MEMORY_KEY=`（留空）等）
   - 校验：prod 无默认值占位符 39 个 → 全部具备 ✅
2. 新增 `.dockerignore`：构建上下文 **169MB → 4.2MB**（实测 tar 估算）；明确不排除 `.env`
3. `Dockerfile.fg` 两处 `mvn` 加 `RUN --mount=type=cache,target=/root/.m2`：依赖只下次一次

验证（实际执行）：
- `docker build --check -f deploy-gf/Dockerfile.fg .` → **Check complete, no warnings found**
  （`RUN --mount` 语法被接受，`.dockerignore` 已被读取 725B）
- 脚本在 deploy-gf 目录执行 → 环境变量校验通过，进入 `docker build`（daemon 已启动）

未完成 / 阻塞：
- 基础镜像 `maven:3.9-eclipse-temurin-21`(158MB 层) 与 `eclipse-temurin:21-jre-alpine` 本机无缓存，
  已配的加速器 `docker.1ms.run` / `docker.xuanyuan.me` 未命中，回源 docker.io 极慢
- 首次 builder 阶段还要在容器内下载全部 Maven 依赖（后续有 cache 不再重复）
- 未验证：`docker build` 完整跑通、容器启动、SWR 推送

### 追加：基础镜像参数化（换国内加速器）
用户提供可用加速器 `docker.xuanyuan.run`。实测：
- `docker.xuanyuan.run` → **需先 `docker login`**（匿名 pull 返回 UNAUTHORIZED，要求用轩辕镜像官网账号登录）
- 当前已配镜像是 `docker.xuanyuan.me` → 免费节点 `toomanyrequests 免费节点当前繁忙`
- 本机 docker 仅登录过 `swr.cn-south-4.myhuaweicloud.com`

已改：
1. `Dockerfile.fg`：两个 `FROM` 改为 `ARG MAVEN_IMAGE` / `ARG JRE_IMAGE`（默认仍是官方地址，行为不变）
2. `build-push.sh`：支持 `MAVEN_IMAGE` / `JRE_IMAGE` 环境变量透传为 `--build-arg`，
   并打印当前使用的源；用字符串拼接口径以兼容 macOS 自带 bash 3.2（空数组 + set -u 会报 unbound variable）

验证（实际执行）：
- `bash -n` 与 `/bin/bash -n`（3.2）→ 均通过
- `docker build --check` → no warnings found
- 假 docker 桩：默认源 → `build --platform linux/amd64 -f deploy-gf/Dockerfile.fg ...`；
  指定源 → 正确带上两个 `--build-arg`。桩已删除

待用户操作：`docker login docker.xuanyuan.run` 后带环境变量重跑构建

### 追加：本地容器启动验证 —— 发现 ENTRYPOINT 致命错误
用户要求“本地 docker 先运行起来”。实际跑起来暴露一个必挂问题：

**现象**：`docker run` 后立即退出（Exited 1），日志：
```
Unrecognized option: --spring.profiles.active=prod
Error: Could not create the Java Virtual Machine.
```
**原因**：`--spring.profiles.active=prod` 是 **Spring 应用参数**，必须跟 `-jar xxx.jar` 之后；
写在 jar 之前会被 JVM 当成 JVM 选项解析 → 直接拒绝启动。
**影响**：线上 FunctionGraph 100% 起不来，且日志只有 JVM 一句报错，难定位。

已改：`Dockerfile.fg` 的 ENTRYPOINT 调整为 `"-jar", "/opt/llmai/llmai-app.jar", "--spring.profiles.active=prod"`

**本地验证结果（实际执行）**
- 用 `--entrypoint` 覆盖跑通全流程：Spring 上下文加载 → HikariCP 连远程 MySQL → 5 个 Agent 注册
  → `Started AppApplication in 59.082 seconds`
- `/actuator/health` → HTTP 200 `{"groups":["liveness","readiness"],"status":"UP"}`
- 未鉴权业务接口 → HTTP 401（安全链正常）
- 8000 端口 LISTEN
- `.env` 打包生效已确认：日志里 `llm.skills.roots 目录不存在，已跳过: /tmp/skills`（正是补的变量）、
  `store=memory`、技能加载 2 个

**注意**：已构建的 `llmai-app:20261118-0217` 元数据仍是旧（错误）ENTRYPOINT。
用 `docker commit --change` 秒级修补出 `llmai-app:local-fix` 并验证通过；**正式镜像仍需重建**才能与 Dockerfile 一致。

**未完成**
- 重建镜像被 `docker.xuanyuan.me` 加速器 403 Forbidden 阻塞（`FROM` metadata HEAD 失败），
  需换可用加速器或去掉该 mirror
- 推送 SWR 报 `Failed to find namespace in llmai` → 华为云 SWR 里没有 `llmai` 组织

### 推送 SWR 成功（ORG=aaron）
- 首次 push 报 `Authenticate Error - Get user token error` → SWR 登录态过期，用户重新 `docker login` 后成功
- 推送结果：`swr.cn-south-4.myhuaweicloud.com/aaron/llmai-app:20261118-1104`
  digest `sha256:270f94280f1e7118344e5e1fe9f1a54a5bb82d1ea1049fc675df7f6dc7176f99`（与本地镜像 ID 一致）
- 远端 HEAD manifest 校验通过，架构 amd64
- 脚本行为符合预期：检测到本地已有该 tag → 跳过构建 → tag → push

### 安全事项（必须处理）
用户在会话中**明文贴出了 SWR 登录密钥**（`docker login -u cn-south-4@... -p ...`）。
该密钥应视为已泄露，需在华为云 SWR 控制台重新生成长期登录指令，并避免再粘贴。

### 仍未完成
1. 镜像未按修好的 Dockerfile 重建（当前 `1104` 是用 `docker commit --change` 修补 ENTRYPOINT 的版本，
   层内容与 `0217` 一致）。重建被 `docker.xuanyuan.me` 403 阻塞
2. FunctionGraph 侧创建函数未做

### 追加：FunctionGraph 实测失败 —— OOMKilled + .env 未找到（两个独立故障）
用户控制台测试返回：`runtime process is exited, error: OOMKilled` +
`⚠️ 未找到 .env 文件，请确保在项目根目录存在 .env 文件`

#### 故障 1：.env 找不到（根因）
- 来源：`app/src/main/java/com/yangyun/app/AppApplication.java:38` 的自定义 `loadEnvFile()`，
  按**当前工作目录**找 `.env`（`./` 与 `../`），找到后 `System.setProperty` 注入
- 复现：`docker run -w /tmp ...` → 必现该 warning。**FunctionGraph 启动容器时的工作目录不是 WORKDIR**
- 后果：`.env` 不加载 → `application-prod.yml` 里无默认值的 `${VAR}` 全部解析失败 → 启动退出
- 修复：ENTRYPOINT 增加 `-Duser.dir=/opt/llmai`（AppApplication 用 `Paths.get(".").toAbsolutePath()`
  与 Spring `file:` 相对路径都基于 `user.dir`），已实测生效

#### 故障 2：OOMKilled（根因）
- 本地 `docker stats` 实测：`-Xmx640m` 稳态 375MiB、`-Xmx448m` 稳态 308MiB，
  且 `docker run -m 1024m` 硬限下原参数跑 80s **完全没 OOM**
- 结论：1024MB 函数规格里含平台自身开销，留给容器的额度小于 1024MB；原参数
  （堆 640 + Metaspace 128 + CodeCache 默认 240 + 线程栈）冷启动峰值顶到上限
- 修复：按 ≤800MB 预算重排 JVM 参数
  `-Xms192m -Xmx448m -XX:MetaspaceSize=96m -XX:MaxMetaspaceSize=160m
   -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=64m -Xss512k`

#### 验证（严格模拟平台环境）
`docker run -m 1024m --memory-swap 1024m -w /tmp llmai-app:20261118-1123`（CWD 故意设 /tmp、零环境变量）：
- `✅ 已加载 .env 文件: /opt/llmai/.env，共 51 个变量`
- `Started AppApplication in 43.025 seconds`
- `/actuator/health` → HTTP 200
- 峰值内存 346.8MiB / 1GiB
- 另验证：不重建镜像的应急方案 `SPRING_CONFIG_IMPORT=optional:file:/opt/llmai/.env[.properties]`
  环境变量同样可行（health 200）

#### 已推送
`swr.cn-south-4.myhuaweicloud.com/aaron/llmai-app:20261118-1123`
digest `sha256:a419040a761dff1023bbbb17a9aee1cfc09c0becd8655b1b9ed7ef4a4a5d924c`

#### 仍未完成
- `1123` 仍是用 `docker commit --change` 修补元数据得到（层内容同 0217），
  Dockerfile 已同步改好但未真正重建（`docker.xuanyuan.me` 403 阻塞 FROM metadata）

### 追加：FunctionGraph 连续三关 —— 内存规格、只读文件系统
依次暴露三个问题，均已修复并推新镜像：

#### 关 1：函数内存实际配置为 128MB
日志：`initialize Failed:RuntimeMemoryExceedLimit` `memory used: 123.102MB, billing memory: 128MB`
- 结论：函数规格是 128MB（非设想的 1024MB），`-Xms192m` 一启动就超限
- 处置：用户在控制台把内存改为 1024MB

#### 关 2：/opt 只读 + 业务按工作目录写盘
``` 
IllegalStateException: 无法创建收件箱目录: /opt/llmai/.team/inbox
Caused by: AccessDeniedException: /opt/llmai
    at FileMessageBus.<init>(FileMessageBus.java:43)
```
- 根因：上一版为修 .env 加了 `-Duser.dir=/opt/llmai`，而平台以 UID 1003 运行、`/opt` 属 root，
  项目里多处按工作目录建目录（`llm.team.inbox-dir`、`team-dir`、`worktree-base`）→ 直接 AccessDenied
- **本地一直没复现的原因**：本地容器以 root 运行，/opt 可写。这是关键教训 —— 本地验证必须
  加 `--user 1003:1003 --read-only --tmpfs /tmp` 才等价于线上
- 项目里这些路径本来就可配置（`TeamProperties` 前缀 `llm.team`），但改配置项治标不治本，
  最终采用：`-Duser.dir=/tmp` 让所有相对写入落到可写区

#### 关 3：.env 不能靠工作目录，也不能放 /tmp
- `-Dspring.config.import=optional:file:/opt/llmai/.env[.properties]` 绝对路径读取（/opt 只读但可读）
- 不放 /tmp 的原因：平台可能把 /tmp 挂成 tmpfs，放进去的 .env 会被覆盖丢失

#### 最终 ENTRYPOINT 关键项
`-Duser.dir=/tmp`、`-Dspring.config.import=optional:file:/opt/llmai/.env[.properties]`、
`-Dllm.image.save-dir=/tmp/ai_image_files`、`-Dllm.image.upload-dir=/tmp/ai_chat_files`、
堆 `-Xmx448m` + Metaspace 160m + CodeCache 48m + Direct 64m

#### 严格模拟验证（已通过）
`docker run --user 1003:1003 --read-only --tmpfs /tmp:rw,exec -m 1024m -w /tmp`
- `Started AppApplication in 44.825 seconds`
- `/actuator/health` → 200；未鉴权接口 → 401
- 证据1：`配置的 llm.skills.roots 目录不存在，已跳过: /tmp/skills`（.env 生效）
- 证据2：`📬 消息总线初始化完成: /tmp/.team/inbox`（不再 AccessDenied）
- 内存 337.3MiB / 1GiB
- 遗留噪音：`⚠️ 未找到 .env 文件`（AppApplication 自带加载器只查 ./ 和 ../），
  属无害 warning，配置由 spring.config.import 提供

#### 已推送
`swr.cn-south-4.myhuaweicloud.com/aaron/llmai-app:20261118-1131`
digest `sha256:3c1c3b026f696770521e5833ad7b7a3de306442a22daa8f62cb690fae4ec0f37`

### ✅ 里程碑：FunctionGraph 函数调用成功（2026-11-18 11:35 北京时间）
用户控制台实测 `/actuator/health`（GET）：
- statusCode 200，body（base64 解码）= `{"groups":["liveness","readiness"],"status":"UP"}`
- 实际内存 332.035MB / 1024MB（与本地严格模拟 337MiB 一致）
- 执行 509ms（热实例）
- 日志中 `HikariPool Thread starvation (housekeeper delta=53s)` 为 FaaS 冻结/恢复时钟跳变，无害
- 累计修复链路：路径 deploy-fg→deploy-gf / 父 pom 位置 / llmai-rbac 模块 / ENTRYPOINT 参数顺序
  / 日志 stdout / .env 打包 / -Duser.dir=/tmp / spring.config.import 绝对路径 / 内存规格 128→1024MB
  / JVM 参数重排（-Xmx448m 等）

### 待办（用户侧 / 后续）
- [ ] FunctionGraph 实测 /auth/login（真实账号）
- [ ] 镜像按 Dockerfile 真正重建（当前 1131 为 commit --change 修补版；docker.xuanyuan.me 403 阻塞）
- [ ] git 提交 deploy-gf/ + .dockerignore + task.md
- [ ] SWR 登录密钥已明文外泄，需重新生成

### 追加：整理部署文档
新增 `docs/deploy/DEPLOY_FUNCTIONGRAPH.md`（文件清单、.env 打包机制、构建推送命令、
函数配置表含域名说明、测试事件模板、10 条踩坑全记录、内存预算、本地等价验证方法、
镜像偏差说明、FAQ）；`docs/README.md` 索引同步登记。

---

## 任务：给所有 REST 接口统一 /api 前缀

**时间**：2026-11-21 19:45
**状态**：进行中（代码 + 测试完成，待用户验收）
**事件**：用户要求所有接口加 /api 前缀。调研结论：26 个 Controller 中 22 个已是 /api 前缀，
缺前缀的有 AiRouterController（3 个 /ai/chat* 接口 + 1 个 /ai/intent）、
SystemInfoController（/admin/system）、MemoryController（/memory）、WebhookController（/public/hook）；
AuthController 的 /auth→/api/auth 改动已在工作区（上一轮未提交）。
同步修改：SecurityConfig 路径、测试断言、.env 示例、docs 中的路径引用。
**结果**：编译通过；3 个受影响测试全绿（AuthControllerLoginSessionTest/ExceptionReproTest/AiRouterControllerMemoryTest 共 13 用例）；
app 全量 129 用例中 8 个 @SpringBootTest 因测试环境缺 JWT_SECRET/真实 Redis 报错，已用 git stash 验证 HEAD 基线同样失败（环境性，非本次改动）。
已提交 1f28d63（含上一轮遗留的 DEPLOY_FUNCTIONGRAPH.md 新文档，本次仅改其中 1 处路径）。

---

## 任务：父 pom 增加 fmt-maven-plugin（Google Java 格式）

**时间**：2026-11-21
**状态**：待测试（插件已生效并全量格式化完成，待用户验收 + 提交）
**事件**：用户要求在父工程 `pom.xml` 增加 `com.spotify.fmt:fmt-maven-plugin:2.23`，绑定 `format` goal。

### 改动
1. `pom.xml`：`<build><plugins>` 中新增 fmt-maven-plugin（version 2.23，execution 绑定 format goal，
   随 `mvn compile` 生命周期自动执行）。
2. 运行 `mvn fmt:format` 全量格式化：**404 个 Java 文件**被重排（43853+/40780-，纯缩进/换行/对齐变化，
   无逻辑改动）。

### 验证（实际执行）
- `mvn -o -DskipTests install` → BUILD SUCCESS（12 模块）
- `mvn -o -pl llmai-oa,llmai-mes,llmai-rbac,llmai-auth test` → oa 20/20、mes 39/39、rbac 16/16、auth 37/37 全绿
- `mvn fmt:check` 首跑：llmai-annotation 4 文件、llmai-common 40 文件不合规 → format 后全部通过

### 说明 / 待确认
- 工作区既存未提交改动（非本次产生）：`app/pom.xml`（spring-boot 插件 wait/maxAttempts 配置，+6 行）、
  `.dockerignore`、`deploy-gf/`、`ai_image_files/` 下 2 张图片。
- 404 个文件的格式化 diff 较大，提交时建议单独一个 commit（“chore: apply Google Java Format”）与功能改动分开。
- 未 git commit，待用户确认后提交。

---

## 任务：MCP 支持 stdio 传输模式

**时间**：2026-11-24 14:15
**状态**：待测试（代码 + 单测完成，待用户验收）
**事件**：用户询问 MCP 是否支持 stdio 模型，确认需要后要求扩展支持。调研结论：SDK `io.modelcontextprotocol.sdk:mcp:0.18.4`
自带 `StdioClientTransport` / `ServerParameters`，项目侧仅实现了 `HttpClientStreamableHttpTransport`，无 stdio 分支。

### 改动清单

1. `llmai-agent/.../mcp/McpProperties.java`
   - 新增常量 `TRANSPORT_HTTP` / `TRANSPORT_STDIO`
   - `McpServerConfig` 新增 `transportType`（默认 http）、`command`、`args`、`env` 及 `isStdio()`
2. `llmai-agent/.../mcp/McpClientManager.java`
   - `connect()` 按 `transportType` 分支；原 HTTP 构造逻辑抽到 `createHttpTransport()`，新增 `createStdioTransport()`
   - 必填项校验：stdio 缺 `command` / http 缺 `url` → 只打 WARN 并跳过该 server，**不影响应用启动**
   - stdio 子进程 stderr 转发到日志（避免管道写满阻塞）
   - SSE 容错仅对 HTTP 生效，stdio 初始化失败按真错误处理
   - 两个工厂方法改为包内可见，便于单测断言
3. `app/.../controller/McpAdminController.java`：`GET /api/admin/mcp/servers` 增加 `transportType` / `command` 字段
4. `llmai-agent/src/test/.../McpClientManagerTest.java`：新增 3 个用例（缺 command 跳过、stdio 创建 StdioClientTransport、默认走 HTTP）
5. 文档：`docs/mcp/MCP_INTEGRATION_GUIDE.md` 新增 4.5 stdio 配置章节 + 支持矩阵更新；`application-dev.yml` 增加注释态 stdio 示例

### 验证（实际执行）

- `mvn -o -pl llmai-agent,app -am compile -DskipTests` → BUILD SUCCESS（fmt 插件未产生额外格式变动）
- `mvn -o -pl llmai-agent test -Dtest='com.yangyun.llmai.ai.mcp.*Test'` → 20 用例，0 失败，4 跳过（均为需 FUYAO_API_KEY 的真实联通测试）
- `ruby -ryaml` 解析 `application-dev.yml` 通过，mcp-servers 仍为原 4 个（示例处于注释态）

### 未验证

- 真实 stdio MCP server（npx / node / python 子进程）的握手与工具调用：本环境不允许安装第三方包，
  需用户在部署主机/镜像内实际配置后验证。

### 异常记录

- 首次编辑 `task.md` 时误用 write 覆盖了历史记录（977 行 → 30 行），已立即 `git checkout -- task.md` 完整恢复后改为追加。

---

## 任务：验证 shotcut-mcp 真实产出 + 容器可用性

**时间**：2026-11-24 15:05
**状态**：已完成（本地链路实测通过；容器结论为不可用）
**事件**：用户要求验证上一轮标注的"未验证"两项：create_project/render 真实产出、生产容器内 uvx/Shotcut 可用性。

### 验证方法（实际执行）

1. 用 Shotcut 自带 ffmpeg 生成 2 段 2s 测试素材（testsrc / smptebars，640×360@30）到 /tmp；
2. 先直接以 stdio JSON-RPC 驱动 uvx 版 shotcut-mcp 跑全链路：
   create_project → add_clip×2 → set_transition(0.5s) → append_text_overlay → get_timeline → project_info → render；
3. 再用本项目 Java 链路（McpClientManager + ToolFactory.invoke）跑 create_project → add_clip → render
   （新增 opt-in 测试 McpStdioShotcutE2ETest）；
4. 用 Shotcut 自带 ffprobe/ffmpeg 校验输出并抽帧目视确认；
5. 容器部分：读 deploy-gf/Dockerfile.fg（基础镜像/依赖）静态分析；docker daemon 未运行，无法实跑容器。

### 结果

- 全链路产出成功：3.5s 时间线（2 段 + 0.5s 转场 + 字幕），render 5.58s，输出 51043 B mp4，
  ffprobe 显示 h264 640×360 30fps + aac，时长 3.52s；抽帧图像可见 SMPTE 彩条与 "E2E OK" 字幕。
- Java 链路同样成功：2s 时间线，render 2.19s，输出 21851 B，rendered_duration 2.005s。
- **发现真实缺陷并修复**：PyPI 包 1.30.0 只读 `MELT_BIN` / `FFPROBE_BIN`，不读 `SHOTCUT_PATH`；
  原配置写的是 SHOTCUT_PATH，对照实验确认不配 MELT_BIN 时 render 报 `melt binary not found: melt`。
  已改为 MELT_BIN / FFPROBE_BIN 绝对路径。
- 容器不可用：基础层 `eclipse-temurin:21-jre-alpine`（musl），无 python/uv/Shotcut，且 Shotcut Linux 版依赖
  glibc + 图形库，FunctionGraph 1024MB/60s 也支撑不了渲染；生产未配 mcp（仅 application-dev.yml），实际不受影响。

### 交付

- `app/src/main/resources/application-dev.yml`：shotcut 的 env 改为 MELT_BIN / FFPROBE_BIN
- `llmai-agent/src/test/.../McpStdioShotcutE2ETest.java`：新增 opt-in 真实产出测试（默认跳过）
- `docs/mcp/MCP_INTEGRATION_GUIDE.md`：补充 shotcut-mcp 实测案例与 5 条踩坑、容器限制
- 临时验证文件（/tmp 下素材、mp4、帧图、探测脚本）已清理

### 未验证

- 容器内实际运行（docker daemon 未启动，未实测）
- Shotcut 26.8.1 新版本兼容性（本机为 25.08）

### 异常记录

- 无

---

## 任务：videoAgent 接入 shotcut-mcp 剪辑 + 使用文档

**时间**：2026-11-24 15:40
**状态**：待用户验收（配置 + 文档完成；对话全链路实测受环境限制未跑）
**事件**：用户问"怎么让 shotcut-mcp 给我剪辑视频"，要求"做完并出一个文档"。

### 改动清单

1. `app/src/main/resources/application-dev.yml`
   - 新增 `videoAgent`：desc、12 行 system-prompt（工作流/秒数语义/失败处理约定）、
     route-example（7 条剪辑话术）、显式绑定 14 个 `shotcut__*` 工具（agent 写了 tools 只取交集，
     不会拿到全部全局工具）
   - `shotcut` 的 `allowed-agents` 由 `[]` 收窄为 `[videoAgent]`，其他 Agent 看不到渲染类工具
2. `docs/mcp/VIDEO_AGENT_GUIDE.md`（新增，约 11KB）：30 秒上手 curl 示例、7 类话术对照、
   14 个工具参数表、秒数语义坑、软/硬失败对照表、错误速查、前端接口说明（复用 /api/ai/chat）、
   启动排查、验证记录
3. `docs/README.md`：mcp 专题 4 份 → 5 份，登记新文档
4. `docs/mcp/MCP_INTEGRATION_GUIDE.md`：补一行指向 VIDEO_AGENT_GUIDE 的链接

### 关键调研结论

- 工具"软失败"形态已实测：素材/工程不存在、渲染失败均返回 `isError=false` +
  `{"error": "...", "code": "..."}` JSON（clip_not_found / project_not_found / render_failed /
  output_dir_not_found）；参数校验失败才是 `isError=true`（SDK 抛异常，框架转 ToolOutcome.error 不重试）。
  因此 system-prompt 里要求模型识别 error+code 转述并给修正建议，不谎报成功。
- `POST /api/ai/chat` 支持 `agent=videoAgent` 直连跳过意图识别；不传则走意图路由（route-example 已登记）。
- 生产 yml 无 mcp 配置，videoAgent 是 dev-only 能力，与容器不可用结论一致。

### 验证（实际执行）

- `ruby -ryaml` 解析 application-dev.yml：videoAgent 14 工具 / system-prompt 12 行 /
  shotcut allowed-agents=[videoAgent]，全部正确
- 软/硬失败形态实测（stdio 直连）：4 个场景输出已记录在文档错误对照表
- llmai-agent 模块既有 MCP 测试上一轮已全绿（22 用例 0 失败）

### 未验证

- `POST /api/ai/chat` 对话全链路（意图路由/模型调用）：本机 MySQL/Redis 未运行，dev 应用无法启动
  （与此前 1f28d83 提交记录的环境性限制一致：8 个 @SpringBootTest 基线即失败）。
  用户启动本地 MySQL/Redis 后按文档"30 秒上手"一节复测即可。

### 异常记录

- 无

---

## 任务：Flowable 节点事件/角色绑定/审批 后端能力补全

**时间**：2026-11-29 开始
**状态：已结束（用户确认提交；端到端需数据库可达环境复测，见"未验证/遗留"）
**需求来源**：用户指向前端 `/flowable` 页面（my-world/src/features/flowable），要求后端补全：
1. 每个节点可配置事件（开始/结果），事件能返回节点相关内容
2. 每个节点可绑定角色或用户
3. 节点有审批流程（通过/退回）

### 前端契约调研结论（my-world/src/features/flowable）
- 前端已在调但后端缺失的接口：`POST /api/flowable/deploy`（JSON xml+processKey+processName / multipart file）、
  `GET /api/flowable/process-instances/{id}/diagram`（期望 data.xml，前端用 bpmn-js 渲染）
- 已有接口保持兼容：deploy-demo / start/{key} / tasks?assignee / complete/{taskId}
- 前端现有"事件"面板只绑 timer/message/signal/error 事件定义；节点级事件/角色/审批为本次新增能力，前端 UI 后续扩展（出需求文档）

### 技术方案（已定，避免过度工程）
- 节点配置走"数据库 + 引擎级全局监听器"，前端配事件**不需要重新部署 BPMN**
- 新表 2 张：`flowable_node_configs`（节点配置：角色/用户/事件开关/退回目标节点）、
  `flowable_node_events`（节点事件记录：start/complete/cancel + 流程变量快照=节点内容）
- 监听器：`FlowableEventListener` 订阅 ENTITY_CREATED(task)→按配置绑 candidateGroups/candidateUsers/assignee；
  ACTIVITY_STARTED/COMPLETED/CANCELLED→写节点事件记录（含变量快照）
- 审批：approve/reject 接口，写 `approved` 变量 + 评论；reject 可传目标节点（changeActivityState）或走 BPMN 条件 `${approved==false}`
- Flowable 6.8.0 API 全部从本地 jar javap 核实，未猜

### 任务清单
- [ ] entity + mapper（FlowableNodeConfigEntity / FlowableNodeEventEntity）
- [ ] DTO（FlowableDtos）
- [ ] Service：节点配置 CRUD、审批（approve/reject）、部署/图/实例/任务详情
- [ ] ProcessEventListener（角色绑定 + 节点事件记录）
- [ ] FlowableController 扩展（前端契约 2 接口 + 新功能接口）
- [ ] FlowableConfig 注册监听器 + FlowableSchemaInitializer（开关控制建表）
- [ ] MapperScan / schema.sql / migrations/004
- [ ] 单元测试（Mockito）
- [ ] 文档：docs/frontend 前端需求文档
- [ ] 构建 + 测试验证

### 实现方案（最终落地）
- **节点配置**（`flowable_node_configs` 表）：按 `processDefinitionKey:activityId` 存角色(users/roles 逗号分隔)、
  事件开关（eventStart/eventResult）、退回目标节点（rejectTarget）。存库不存 BPMN XML，**改配置无需重新部署**。
- **节点事件**（`flowable_node_events` 表）：引擎全局监听器 `ProcessEventListener` 订阅
  ACTIVITY_STARTED/COMPLETED/CANCELLED（仅 userTask 节点），nodeContext 存事件时刻流程变量 JSON 快照（"节点内容"）。
- **角色/用户绑定**：ENTITY_CREATED(任务) 回调内直接改内存任务实体（TaskEntityImpl.addCandidateGroups/
  addCandidateUsers），由引擎统一持久化（回调在命令上下文内，调 taskService 会脏读）。
- **审批**：`POST /tasks/{id}/approval`。approve → 写 `approved=true` 变量 + 评论，完成任务走 BPMN 条件分支；
  reject → `approved=false`，有目标节点（请求 targetActivityId 或节点配置 rejectTarget）时
  changeActivityState 直接跳转，无目标时走 BPMN `${approved == false}` 分支。权限：办理人/候选用户/候选角色/admin。
- **建表**：DDL 单一定义在 `llmai-flowable/src/main/resources/sql/flowable-node.sql`（幂等），
  `FlowableSchemaInitializer` 仅用 ScriptUtils 执行该文件（应用户要求不硬编码建表语句）；
  同步登记 `migrations/004_flowable_node.sql` 与 `schema.sql`（三处内容一致）。
- **前端契约补全**：补齐前端已在调的 `POST /deploy`（JSON + multipart）、
  `GET /process-instances/{id}/diagram`（返回 BPMN XML，6.8.0 无 ProcessDiagramGenerator，前端 bpmn-js 渲染），
  及节点配置/节点事件/审批全套新接口。

### 任务清单完成情况
- [x] entity + mapper（FlowableNodeConfigEntity / FlowableNodeEventEntity）
- [x] DTO（FlowableDtos，含校验注解）
- [x] Service：NodeConfigService（配置 CRUD + 归一化）、ProcessService（部署/启动/图/任务/审批）、BpmnModelReader、CurrentUser
- [x] ProcessEventListener（角色绑定 + 节点事件记录，含配置本地缓存 TTL 60s、异常不阻断流程）
- [x] FlowableController 扩展（20 个接口，swagger 分组 flowable）
- [x] FlowableConfig 注册监听器（setEventListeners 判空 —— 新建 conf 的 getEventListeners 返回 null，启动 NPE 已修）
- [x] FlowableSchemaInitializer（ScriptUtils 执行 SQL 资源文件）+ migrations/004 + schema.sql
- [x] MapperScan 注册 flowable.mapper；pom 补 spring-security-core/oauth2-jose（编译期）、springdoc、starter-test
- [x] 单元测试：BpmnModelReaderTest(6) + NodeConfigServiceTest(8) + ProcessServiceTest(9) = 23/23 全绿
- [x] 文档：docs/frontend/OA_MES_Flowable_API_Requirement.md Flowable 章节重写（含前端改造建议 5 条）
- [x] 构建：`mvn -o -DskipTests install` 12 模块 BUILD SUCCESS

### 异常记录
| 次数 | 现象 | 原因 | 处理 |
|---|---|---|---|
| 1 | 启动失败 `Cannot invoke "Collection.toArray()" because "c" is null` | 新 new 的 SpringProcessEngineConfiguration 在 init() 前 getEventListeners() 返回 null | setEventListeners 前判空 |
| 2 | 编译失败：FlowableActivityEvent 包名/getExecution()/equalsAny/findFlowElement/getOnTransaction 常量 | 6.8.0 实际 API 与假设不符 | 全部 javap/源码核实后修正（事件类在 org.flowable.engine.delegate.event 包，getExecution 在 FlowableProcessEngineEvent 上） |
| 3 | 端到端启动卡在 SchemaInitializer | 本机到远程 TiDB（gateway01.eu-central-1.prod.aws.tidbcloud.com:4000）30s 拿不到 JDBC 连接 | 已用本地 MySQL/Redis + local.env（.env 的本地派生拷贝，不提交）完成端到端验证 |
| 4 | 空库启动崩：ACT_GE_PROPERTY doesn't exist | 同实例多库且目标库为空、连接用户跨库可见时，Flowable 6.8 isTablePresent 走 getTables(catalog=null) 查到老库 ACT_RU_EXECUTION，误判表已存在而跳过建表 | setDatabaseCatalog(SELECT DATABASE()) 锁定目标库（commit 69f4f1b） |
| 5 | 业务表 flowable_node_configs/events 未创建 | FlowableSchemaInitializer 带 @Lazy，无人注入时 @PostConstruct 永不触发 | 移除 @Lazy 改饿加载（commit 69f4f1b） |
| 6 | GET /tasks 不传 assignee 返回 code=500 | 两个叠加：taskAssignee(null) 抛 FlowableIllegalArgumentException；Task 实体 Jackson 序列化 candidates 懒加载属性在命令上下文外 NPE | 判空后才加条件 + 新增 TaskResponse DTO 对齐前端字段（commit 77e1d38） |

### 端到端验证结果（本地 Docker 测试版：llmai-app:test + 本地 MySQL/Redis）
已跑通全链路并全部 200：登录 → 部署（JSON + 校验）→ 节点配置（角色/事件/退回目标）→ 启动实例 →
任务列表 → 审批通过（approved=true 走 BPMN 条件分支）→ 审批退回（changeActivityState 跳回 apply）。
节点事件全链路落库正确：apply start（快照 {reason,days}）→ apply complete → approve start → approve cancel → apply start。
角色绑定验证：ACT_RU_IDENTITYLINK.GROUP_ID_ = user/admin（按节点配置生效）。

### 前端 flowable 功能逐项核对结论（对照 src/features/flowable/）
13 个接口全部覆盖（deploy-demo / deploy×2 / start/{key} / tasks / complete/{id} / approval /
node-configs CRUD / diagram×2 / node-events）。核对中发现并修复 2 个 500（见上表 #6）。
残留（不阻塞）：前端 flowable-types.ts 的 NodeConfigResponse 声明了 nodeKey 字段但后端未返回，
前端实际从未读取（面板自拼 processKey:activityId），仅类型定义冗余；若前端将来改读该字段，
后端需补 nodeKey 返回。

### 未验证 / 遗留（需用户确认）
1. ~~端到端未跑通~~ 已闭环（见上节）。注意：本机启动约 11 分钟（shotcut MCP stdio 连接超时拖慢，
   已设 LLM_MCP_SERVERS_SHOTCUT_ENABLED=false 后未再观察，属环境性能不影响功能）。
2. 任务列表 GET /tasks 不传 assignee 返回全部任务（管理视角）；"我的待办"前端需自行过滤（文档已注明）。
3. FlowableService 旧 4 方法保留（兼容前端旧调用路径 /start/{key}、/complete/{id}），与新 ProcessService 并存。
4. 本地测试版文件未提交（deploy/Dockerfile.test、docker-compose.test.yml 有意不入库）；local.env 含真实密钥已入 .gitignore。

### Swagger-ui 修复（fat jar 下 404）与容器启动方式（2026-12-01）
- 根因：springdoc 注册的 `classpath:/META-INF/resources/webjars/` 定位器，在
  fat jar（BOOT-INF/lib 嵌套 jar）结构下访问不到 swagger-ui 依赖包内的 webjars，
  结果 `/swagger-ui/index.html` 全量 404（被 GlobalExceptionHandler 兜底成 code=500 JSON）。
- 修复：在 `application-dev.yml` 显式声明 `spring.web.resources.static-locations`，
  指向 `classpath:/META-INF/resources/webjars/` 与 `classpath:/META-INF/resources/`。
- 验证（容器内）：`/swagger-ui/index.html` 200、`swagger-ui-bundle.js` 200、
  `swagger-ui.css` 200、`swagger-initializer.js` 200、`/v3/api-docs` 200。
- 容器启动注意：`docker compose` 在此环境不可用（无 compose 插件/二进制），
  改用 `docker run --entrypoint java --env-file local.env` 手动建容器。
  基础镜像 llmai-app:test 的 entrypoint 是 prod 版（含 --spring.profiles.active=prod 与
  -Dserver.port=8000），必须显式 --entrypoint 覆盖，否则应用以 prod 起、8000 端口、
  dev profile 形同虚设。
- 容器健康：`curl /actuator/health` → HTTP 200（dev profile + flowable enabled）。

### docker compose 用法与本机环境（2026-12-01 补充）
本机 Docker 是 **colima**（不是 Docker Desktop），`docker compose` 插件原本不可用，原因：
- `~/.docker/cli-plugins/docker-compose` 是指向 `/Applications/Docker.app/...` 的**断链**（Docker Desktop 未安装）；
- `/usr/local/bin/docker-compose` 未建立。

本机已装 brew `docker-compose 2.29.7`，两个可执行文件：
- 独立二进制：`/usr/local/Cellar/docker-compose/2.29.7/bin/docker-compose`
- 插件副本：`/usr/local/Cellar/docker-compose/2.29.7/lib/docker/cli-plugins/docker-compose`

修复（仅重指断链，未安装任何新软件）：`ln -sf` 把 `~/.docker/cli-plugins/docker-compose` 指到上面插件副本，
之后 `docker compose` 正常（Compose version 2.29.7）。
另：colima 默认没有 `host.docker.internal`，compose 文件已补 `extra_hosts: host.docker.internal:host-gateway`，
否则容器连不上宿主机 3307 MySQL / 6387 Redis。

容器现由 compose 托管：`docker compose -f deploy/docker-compose.test.yml up -d`（健康检查约 45 秒 200）。

### 图片访问（GET /api/ai/images/**）实测结果
| 场景 | 结果 |
|---|---|
| `GET /api/ai/images/img_20261117_172257451_bcb1.jpg`（不带 token） | **200**，`image/jpeg`，178778 字节，可正常渲染 |
| `DELETE` 同路径（不带 token） | 401（写操作仍要求鉴权） |
| `POST` 同路径（不带 token） | 401 |
| `/api/flowable/tasks`（不带 token） | 401（其它 /api 仍要求鉴权） |
| `GET not_exist.png` | 404（文件名白名单拒绝） |
| `GET ../../etc/passwd` | 400（路径穿越拦截） |

结论：浏览器 `<img src>` 免 token 取图可用；白名单 + 根目录双闸仍生效；未放开任何写权限。
注意：出图目录为 `/opt/llmai/ai_image_files`（`llm.image.save-dir` 默认值，CWD=/opt/llmai），
图片必须落在该目录才能被读取；容器重建后该目录内容不保留（未挂卷）。

---

## 收尾（2026-12-01）
状态：**已结束**（用户确认"收尾"）

本次修复清单：
1. swagger-ui 在 fat jar 下 404 → `application-dev.yml` 显式声明 webjars 静态资源位置（commit 75d7c15）
2. `/api/ai/images/**` GET 免鉴权 → SecurityConfig 放行只读，写操作仍鉴权（commit dcd9d75）
3. 本机 `docker compose` 不可用 → 修复断链，改用 compose 托管容器（文档记录）
4. 测试版容器启动踩坑（基础镜像 prod entrypoint 劫持 / 缺 env_file / 缺 host.docker.internal / YAML duplicate key）全部闭环

验证结论（全部实测）：
- swagger-ui 静态资源与 /v3/api-docs 全 200，页面可正常打开
- 图片免 token 200 image/jpeg；写操作 401；非法名 404；穿越 400
- 容器 health 200（compose 托管，约 45 秒就绪）

遗留（不影响使用）：
- 出图目录 /opt/llmai/ai_image_files 未挂卷，容器重建后丢失（需要持久化时加 volume）
- 前端 NodeConfigResponse.nodeKey 字段后端不返回（前端从未读取，仅类型冗余）
- 测试版文件（deploy/Dockerfile.test、deploy/docker-compose.test.yml）有意不入库
