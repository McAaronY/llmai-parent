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
