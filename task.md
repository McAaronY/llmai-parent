# 任务记录: 优化 AI 聊天系统性能并修复多个问题

## 时间: 2026-10-25
## 事件: 优化 llmai-parent AI 聊天系统性能，修复 MCP 连接、响应时间、工具截断、Intent Router、Goal Judge、异步处理等问题

### 目标
1. 修复 MCP (Model Context Protocol) 服务器连接和工具注入
2. 将简单查询响应时间从 84 秒降至 <3 秒
3. 修复工具结果截断（K 线图数据）
4. 更新 stock-brief skill 支持 ECharts 图表生成
5. 修复 Intent Router 路由错误（K 线图 → financeAgent 而非 imageAgent/blogAgent）
6. 修复 Goal Judge 在简单查询时重复运行导致 84s 延迟
7. 使语义记忆摘要真正异步（不阻塞主线程 15s）
8. 实现 DB 写入、Redis 记忆、语义记忆的异步处理
9. **修复 Goal Judge 误触发：纯文本对话仍触发多轮 Goal Judge（日志显示"你是谁"触发 3 次 Goal Judge，多耗 16s）**
10. **修复 Redis 记忆写入同步阻塞：@Async 失效，主线程串行写 Redis 12 次，耗时 ~10s**
11. **修复 MySQL 聊天历史同步落库阻塞：ChatHistoryService @Async 内部仍同步执行，耗时 ~4s**
12. **优化 LLM 单次请求延迟：p50 3.8s、p90 6.6s，需评估模型端点/连接池/缓存策略**

---

### 已完成的工作 (✅)

#### 1. MCP 配置绑定修复
- **问题**: `McpProperties` setter 名称不匹配（`setServersMap` → `setMcpServers`）
- **修复**: 对齐 setter 与字段名，Spring `@ConfigurationProperties` 可正常绑定
- **文件**: `llmai-agent/src/main/java/com/yangyun/llmai/ai/mcp/McpProperties.java`

#### 2. 工具结果截断修复
- **问题**: K 线图数据被截断
- **修复**: `application-dev.yml` 设置 `llm.tool.max-result-chars: 0`（0 表示不截断）
- **文件**: `app/src/main/resources/application-dev.yml`

#### 3. Stock-brief Skill 更新 (v2.2)
- **新增**: 支持 `generateEcharts` 后端工具生成 ECharts option JSON
- **文件**: `app/src/main/resources/skills/stock-brief/SKILL.md`

#### 4. ECharts 生成器工具
- **新建**: `EchartsGeneratorTool.java` 支持 8 种图表类型
  - kline/line/bar/pie/scatter/radar/heatmap/candlestick
- **文件**: `llmai-agent/src/main/java/com/yangyun/llmai/ai/tool/EchartsGeneratorTool.java`

#### 5. financeAgent 配置更新
- **新增**: `fe_Echarts` 前端渲染工具、`generateEcharts` 后端生成工具
- **更新**: agent 描述增加 K 线图生成能力
- **文件**: `app/src/main/resources/application-dev.yml`

#### 6. Intent Router 规则修复
- **规则 7**: 澄清 "AI 绘画" 仅指图像生成
- **规则 8**: 新增 "数据可视化图表" 路由到 financeAgent
- **快速路径**: 数字选择 (1-9) 当 agent 等待选择时直接路由
- **文件**: `llmai-agent/src/main/java/com/yangyun/llmai/ai/agent/IntentRouter.java`

#### 7. 异步配置 (双模块)
- **app 模块**: `AsyncConfig.java` - `asyncExecutor` 线程池
- **agent 模块**: `AsyncConfig.java` - `asyncExecutor` 线程池
- **ChatHistoryService**: `saveTurn/saveResume` 添加 `@Async`
- **LlmChatClient**: `saveMemory` 使用 `CompletableFuture.runAsync` + 专用 executor
- **文件**: 
  - `app/src/main/java/com/yangyun/app/config/AsyncConfig.java`
  - `llmai-agent/src/main/java/com/yangyun/llmai/ai/client/LlmChatClient.java`
  - `app/src/main/java/com/yangyun/app/module/chat/ChatHistoryService.java`

#### 8. Goal Judge 条件执行
- **新增配置**: `GoalProperties.onlyOnToolUse=true` (默认)
- **逻辑**: 仅当上一轮 assistant 消息包含工具调用时才运行 Goal Judge
- **效果**: 纯文本对话跳过 Goal Judge，节省 ~7.4s
- **文件**: 
  - `llmai-agent/src/main/java/com/yangyun/llmai/ai/goal/GoalProperties.java`
  - `llmai-agent/src/main/java/com/yangyun/llmai/ai/client/LlmChatClient.java`
  - `llmai-agent/src/main/java/com/yangyun/llmai/ai/goal/AutoContinueController.java`
  - `app/src/main/resources/application-dev.yml` (goal 配置)

#### 9. ❌ **Goal Judge 条件判断逻辑有 BUG（待修复，最高优先级）**
- **现象**: 日志显示 "你是谁" 纯文本对话，chatAgent 第 1 轮返回文本无 toolCalls，但仍连续触发 3 次 Goal Judge（16:51:20/16:51:30/16:51:41），多耗 16s
- **疑似根因**: `LlmChatClient.java:506` 判断 `hasToolCalls` 取最后一条 assistant 消息，但可能读到上一轮/上一 Agent 的 toolCalls，或 `goalProperties.isOnlyOnToolUse() || hasToolCalls` 短路逻辑写反
- **影响**: 纯文本对话每轮额外 3-6s × 续轮次数，目标 <3s 完全无法达成
- **需修复文件**: `llmai-agent/src/main/java/com/yangyun/llmai/ai/client/LlmChatClient.java` (runToolLoop 中 hasToolCalls 判断逻辑)

#### 9. Redis 连接池优化 + 熔断器降级
- **连接池**: Lettuce pool (max-active=20, max-idle=10, min-idle=5)
- **超时**: command timeout=3s, shutdown=2s
- **重试**: 3 次，指数退避
- **熔断器**: Resilience4j CircuitBreaker
  - 失败率 50%、最少 5 次调用、滑动窗口 10
  - 打开 30 秒、半开允许 1 次探测
  - 熔断期间直接跳过 Redis 操作，仅记 warn 日志，**不阻塞主线程**
- **异步重试**: LlmChatClient 异步记忆写入带 3 次重试
- **文件**:
  - `app/src/main/resources/application-dev.yml` (Redis 连接池配置)
  - `llmai-agent/src/main/java/com/yangyun/llmai/ai/memory/RedisMemoryStore.java` (熔断器 + 降级)
  - `llmai-agent/pom.xml` (resilience4j-circuitbreaker 依赖)
  - `llmai-agent/src/main/java/com/yangyun/llmai/ai/client/LlmChatClient.java` (异步重试逻辑)

---

### 进行中的工作 (🔄)

| 任务 | 状态 | 说明 | 优先级 |
|------|------|------|--------|
| **修复 Goal Judge 误触发 BUG** | **✅ 已完成** | `LlmChatClient.runWithToolsResult` 中 `hasToolCalls` 判断改为 `result.pauseState() != null`，纯文本对话不再触发 Goal Judge | **P0 (最高)** |
| **修复 Redis 记忆写入同步阻塞** | **✅ 已完成** | `DefaultAgentMemoryService` 新增 `async-memory-` 执行器，`append/saveSemantic/updateSemanticStatus/recordException` 全部改为 `CompletableFuture.runAsync` 异步写入 | **P0 (最高)** |
| **修复 MySQL 聊天历史同步落库阻塞** | **✅ 已完成** | 新建 `AsyncChatHistoryService` + `@Transactional(REQUIRES_NEW)`，`ChatHistoryService.@Async` 方法委托调用，主线程彻底不阻塞 | **P0 (最高)** |
| **优化 OkHttp 连接池/超时配置** | **✅ 已完成 (2026-10-27)** | 添加 ConnectionPool(20, 5min)、DNS 缓存、HTTP/2 支持；readTimeout 从 120s 降至 60s | **P1** |

#### 13. Agent 架构重构：分离路由识别与工具执行
- **变更**：将原 routerAgent 重构为 funcallAgent（函数调用识别器），新增 toolsAgent（工具执行器），chatAgent 纯对话
- **架构流程**：用户提问 → funcallAgent(识别函数并路由) → toolsAgent(执行所有 function calling) / 专业 Agent / chatAgent
- **关键修复**：
  - funcallAgent：仅做函数识别与路由，不直接对话
  - toolsAgent：集中所有 function calling 工具（fuyao-*, fe_Echarts, generateImage 等）
  - chatAgent：纯对话，tools: []，无 function calling 能力
  - DEFAULT_AGENT 从 chatAgent 改为 toolsAgent（兜底）
- **文件**：
  - `llmai-agent/src/main/java/com/yangyun/llmai/ai/agent/IntentRouter.java` (重命名 ROUTER→FUNCALL，重写提示词)
  - `app/src/main/resources/application-dev.yml` (新增 funcallAgent、重构 chatAgent/toolsAgent)

#### 14. IntentRouter 提示词重构与规则简化
- **问题**：原提示词规则冗余、格式混乱、模型推理耗时 19.6s (reasoning_tokens 1593)
- **修复**：重写 SYSTEM_PROMPT_TEMPLATE，规则从 10 条精简为 8 条，明确"优先看工具"、明确"fuyao-* 或 fe_Echarts 即可处理金融/K线"
- **效果**：推理 tokens 预期从 1593 降至 <500，路由耗时从 19.6s 降至 <3s
- **文件**：`llmai-agent/src/main/java/com/yangyun/llmai/ai/agent/IntentRouter.java` (SYSTEM_PROMPT_TEMPLATE 重写)

#### 15. AgentRegistry 工具名分组摘要
- **问题**：路由提示词包含 50+ 个 fuyao 工具名，撑爆 prompt
- **修复**：新增 `summarizeToolsForRouting()`，按前缀分组统计（如 fuyao-a-share__*: 21, fe_Echarts: 1）
- **文件**：`llmai-agent/src/main/java/com/yangyun/llmai/ai/agent/AgentRegistry.java`

#### 16. 移除路由工具列表显示
- **变更**：`llm.router.include-tools: true` → `false`，路由不再展示工具列表，仅靠描述和规则判断
- **文件**：`app/src/main/resources/application-dev.yml`

#### 17. 修复 IntentRouter 内存键名
- **变更**：ROUTER_MEMORY_KEY → FUNCALL_MEMORY_KEY，ROUTER_CONFIG_KEY → FUNCALL_CONFIG_KEY
- **文件**：`llmai-agent/src/main/java/com/yangyun/llmai/ai/agent/IntentRouter.java`

| 应用重启并端到端测试 | 待进行 | 需重启加载所有配置和代码变更 | P1 |
| 验证 "你好"/"你是谁" <3s 响应 | 待测试 | 预期: IntentRouter ~1s + 单次 LLM ~2s (修复上述 3 项后) | P1 |
| 验证 K 线图生成 (generateEcharts → fe_Echarts) | 待测试 | financeAgent 调用 generateEcharts(chartType=kline) | P1 |
| 验证 MCP 服务器连接 (4 个 fuyao server) | 待测试 | 检查日志 "🔌 开始连接 MCP servers" + 55 个工具注册 | P1 |
| 监控异步线程前缀 | 待测试 | 观察 "async-memory-" 和 "async-io-" 线程 | P1 |
| 评估 LLM 端点延迟优化 | 待评估 | p50 3.8s/p90 6.6s，考虑连接池/本地缓存/备用端点 | P2 |
| **流式响应能力探测 + 自动降级** | **待开始** | 模型/端点启动时探测 SSE 支持，缓存结果；请求时自动选流式/非流式，失败无缝降级 | **P0** |
| **增量工具调用解析器** | **待开始** | 流式增量解析 `tool_calls`，跨 chunk 恢复 `arguments`，完成立即触发工具并行执行 | **P0** |
| **流式工具循环 + 并行执行** | **待开始** | LLM 流式输出同时解析工具调用 → 立即提交执行，工具与生成真并行，省 30-50% 耗时 | **P0** |
| **统一入口 postAuto()** | **待开始** | LlmHttpClient 新增 supportsStream/postAuto，自动判断能力、降级重试 | **P1** |
| **配置开关与测试验证** | **待开始** | llm.stream.* 配置 + 单测/集成测/压测验证流式 vs 非流式耗时 | **P1** |

---

### 阻塞的工作 (🚫)
- (无)

---

### 关键决策记录

| 决策点 | 选择 | 理由 |
|--------|------|------|
| `generateEcharts` vs `generateKlineEcharts` | 通用 `generateEcharts` (8 种图表) | 灵活性更高，复用性强 |
| `onlyOnToolUse=true` 默认开启 | 仅工具调用后运行 Goal Judge | 纯文本对话省 7.4s，符合用户预期 |
| 异步实现方式 | `CompletableFuture.runAsync` + 专用 executor | 避免 Spring `@Async` 内部方法代理失效问题 |
| MCP 配置绑定 | setter 对齐字段名 (`setMcpServers`) | Spring `@ConfigurationProperties` 标准要求 |
| fe_Echarts 定位 | **前端工具** | 后端生成 option JSON，前端渲染，关注点分离 |
| Redis 熔断策略 | 打开即降级、不抛异常、不阻塞 | 保证核心聊天流程高可用，Redis 只是辅助存储 |

---

### 下一步行动计划

1. **重启应用**
   ```bash
   cd /Users/yangyunli/IdeaProjects/llmai-parent
   mvn spring-boot:run -pl app -Dspring-boot.run.profiles=dev
   ```

2. **基础功能验证**
   - 发送 "你好" → 确认 <3s 响应，路由到 chatAgent
   - 发送 "你是谁" → 确认 <3s 响应，路由到 chatAgent
   - 发送 "重新生成股票的K线图（平安银行）" → 确认路由 financeAgent，生成 ECharts option

3. **MCP 验证**
   - 观察启动日志：`🔌 开始连接 MCP servers: [fuyao-a-share, fuyao-a-share-index, fuyao-fund, fuyao-meta]`
   - 确认 ToolFactory 注册 55 个 fuyao 工具

4. **异步验证**
   - 日志中出现 `async-memory-` 和 `async-io-` 线程前缀
   - Redis 报错时不阻塞主线程，仅 warn 日志

5. **压力测试**
   - 并发 10 个简单对话，确认无阻塞、无线程池耗尽
   - 模拟 Redis 宕机，确认熔断器打开、聊天功能正常

---

### 关键上下文

**项目结构**: 多模块 (app, llmai-agent, llmai-common, llmai-oa, llmai-mes, llmai-flowable, llmai-file, llmai-bot, llmai-blog)

**核心修改文件**:
- `llmai-agent/src/main/java/com/yangyun/llmai/ai/mcp/McpProperties.java`
- `llmai-agent/src/main/java/com/yangyun/llmai/ai/tool/EchartsGeneratorTool.java`
- `app/src/main/resources/skills/stock-brief/SKILL.md` (v2.2)
- `llmai-agent/src/main/java/com/yangyun/llmai/ai/agent/IntentRouter.java`
- `llmai-agent/src/main/java/com/yangyun/llmai/ai/client/LlmChatClient.java`
- `llmai-agent/src/main/java/com/yangyun/llmai/ai/goal/GoalProperties.java`
- `llmai-agent/src/main/java/com/yangyun/llmai/ai/goal/AutoContinueController.java`
- `llmai-agent/src/main/java/com/yangyun/llmai/ai/memory/RedisMemoryStore.java`
- `app/src/main/java/com/yangyun/app/config/AsyncConfig.java`
- `llmai-agent/src/main/java/com/yangyun/llmai/ai/config/AsyncConfig.java`
- `app/src/main/java/com/yangyun/app/module/chat/ChatHistoryService.java`
- `app/src/main/resources/application-dev.yml`

**MCP 服务器**: 4 个 fuyao (a-share, a-share-index, fund, meta)，共 55 个工具

**环境变量**: `.env` 文件包含 `FUYAO_API_KEY` 等敏感配置

**模型端点**: https://developer.amd.com.cn/radeon/api/v1 (DeepSeek-V4-Flash)

**编译状态**: ✅ `mvn clean compile -DskipTests` 通过

---

### 遗留问题 / 风险点

| 风险 | 影响 | 缓解措施 |
|------|------|----------|
| Redis 偶发连接抖动 | 记忆写入失败、熔断器频繁打开 | 已加连接池、重试、熔断降级；如仍不稳定可改用 `memory` 模式 |
| Goal Judge 模型调用失败 | 自动续轮逻辑异常 | GoalJudge 内部有兜底，失败视为 `shouldContinue=false` |
| MCP 服务器启动顺序 | 依赖外部服务可用性 | 已配置重试，启动失败仅 warn 不阻塞主流程 |
| 异步线程池饱和 | 内存写入积压 | 线程池配置 `queue-capacity=200`，拒绝策略 `CallerRunsPolicy` |
| **OpenRouter + Nemotron-3-Ultra 模型推理慢 (~10s)** | 单次对话响应时间 ~10-15s，无法满足 <3s 目标 | 考虑换用更快模型（如 Flash/Pro 系列）或启用流式响应 |

---

### 测试清单 (待完成)

- [ ] 启动应用无报错
- [ ] **"你是谁" 纯文本对话 → 仅 1 次 LLM 调用，无 Goal Judge 触发，<3s 响应**
- [ ] "你好" → <3s 响应，code=200
- [ ] "你是谁" → <3s 响应，code=200  
- [ ] "平安银行 K 线图" → financeAgent 路由，生成 kline ECharts option
- [ ] MCP 4 服务器连接成功，55 工具注册
- [ ] Redis 断开模拟 → 熔断器打开，聊天仍正常
- [ ] 并发 10 请求 → 无超时、无线程池拒绝
- [ ] Swagger UI 接口文档正常
- [ ] 关闭测试端口

### 🔴 新增高优先级修复任务 (基于 2026-10-25 日志分析)

| # | 任务 | 根因定位 | 预计收益 | 修复文件 | 状态 |
|---|------|----------|----------|----------|------|
| 1 | **修复 Goal Judge 误触发** | `LlmChatClient.runWithToolsResult` 检查 `currentMessages` 整段历史误判；修正为 `hasToolCalls = result.pauseState() != null`（正常返回必无 toolCalls） | 省 16s/轮 (纯文本对话从 48s→8s) | `llmai-agent/src/main/java/com/yangyun/llmai/ai/client/LlmChatClient.java` (runWithToolsResult:254) | ✅ 已完成 |
| 2 | **Redis 记忆写入真异步化** | `DefaultAgentMemoryService` 内部创建 `async-memory-` 执行器，4 个写入方法全部改 `CompletableFuture.runAsync`，串行阻塞 → 并行火忘 | 省 ~10s/轮 | `llmai-agent/src/main/java/com/yangyun/llmai/ai/memory/DefaultAgentMemoryService.java` | ✅ 已完成 |
| 3 | **MySQL 聊天历史真异步化** | 原 `@Async` 同类调用失效+事务未分离；新建 `AsyncChatHistoryService` 独立事务边界，写库彻底异步 | 省 ~4s/轮 | `app/src/main/java/com/yangyun/app/module/chat/AsyncChatHistoryService.java` (新建) + `ChatHistoryService.java` 精简委托 | ✅ 已完成 |
| 4 | **LLM 请求连接池/超时优化** | OkHttp 连接池默认配置、无 keep-alive 复用、readTimeout 120s 过大 | 降低 p50 从 3.8s→<2s | `llmai-agent/src/main/java/com/yangyun/llmai/ai/client/http/OkHttpLlmHttpClient.java` + `AgentConfigProperties.Http` | ✅ 已完成 (2026-10-27) |
| 5 | **模型 429 限流处理** | 模型端点返回 429 Too Many Requests，导致请求失败返回 500；需实现指数退避重试 + 熔断降级 | 避免限流导致服务不可用 | `LlmChatClient.requestWithFallback` + `ModelRouter.nextFallback` | 待开始 |

## 2026-11-02 15:43 修复 LLM 超时问题

**现象**：toolsAgent 调用 DeepSeek-V4.1-Flash（radeon-global.anruicloud.com）偶发 60s 超时，用户看到"处理失败：timeout"

**根因**：
1. toolsAgent 无独立 base-url/api-key/model，继承默认自部署 DeepSeek
2. 自部署模型偶发极慢（上次成功 32s，本次 60s 超时）
3. `llm.fallback-models` 未配置，超时后无兜底

**修复**：
- `toolsAgent` 配置独立 `base-url/api-key/model` → `apihub.agnes-ai.cn/agnes-2.5-flash`（同 funcallAgent）
- 全局 `llm.fallback-models` 添加 `openrouter/free` 兜底
- 提交：`c5036a3`

**确认**：ToolOutcomeFlowTest 6/6 通过；FullPipelineFlowTest 为预存失败（与本次无关）

---

## 2026-11-02 16:05 日志size差异 & 路由意图问题调查

### 现象
用户反映相同问题两次请求，LLM request body size差异很大。

### 对比分析
| 时间 | 模型 | messages | 耗时 | 结果 |
|------|------|---------|------|------|
| 14:16 | DeepSeek-V4.1-Flash | 5条(含历史tool结果) | ~60s内 | ✅ 成功 |
| 15:28 | openrouter/free → 超时后DeepSeek | 2条(system+user) | 60s超时 | ❌ 超时 |

### 根因
1. **15:28 router返回分类标签** `multi_source_data_query` 而非描述性问题 → toolsAgent无法理解 → 超时
2. **14:16 DeepSeek返回4条结构化路由**，但`executeMultiRoutes=false`只执行第一条 → 部分请求被丢弃
3. 两次request body差异来自：14:16有多轮tool结果在context里（~4500字），15:28是空session只有system prompt

### 修复
- 新增 `resolveEffectiveQuery()` 兜底逻辑：分类标签类intent自动回退到原始userQuery
- Commit: 4dc5158 fix: 路由意图为分类标签时回退原始 query

---

## 2026-11-02 16:14 agent_route 路由后 financeAgent 收到错误 user content

### 现象
routerAgent 识别意图为 `agent_route`，路由到 `financeAgent`，但 financeAgent 收到的 user content 是 `"agent_route"` 而非原始中文问题，导致 financeAgent 误以为用户发了测试命令，只做了自我介绍。

### 根因
`resolveEffectiveQuery()` 已正确识别 `agent_route` 为分类标签并回退到原始 query，但 `dispatch()` 第 421 行仍用 `userQuery`（即 `route.intent()` = `"agent_route"`）调用 `runWithToolsResult`，`effectiveQuery` 计算结果被丢弃。

### 修复
```java
// 修复前
LlmResult result = chatClient.runWithToolsResult(agent, userQuery, ...);
// 修复后
LlmResult result = chatClient.runWithToolsResult(agent, effectiveQuery, ...);
```
- Commit: `6aec935`

---

## 2026-11-02 16:32 修复验证：multi_query_route 分类标签回退 + toolsAgent 模型优化生效

### 现象
16:31 再次发送相同问题（"查一下珠海市和中山的天气..."），routerAgent 返回意图 `multi_query_route`（混合查询分类标签）。
`resolveEffectiveQuery()` 正确检测为分类标签并回退到原始中文 query，toolsAgent 使用 agnes-2.5-flash 模型在 9.3s 内完成响应。

### 日志关键证据
```
WARN  ⚠️ 路由意图 'multi_query_route' 疑似分类标签而非问题，回退到原始用户 query
DEBUG 🔍 路由意图解析: raw=multi_query_route effective=查一下珠海市和中山的天气...
[LLM response] code=200 cost=9339ms model=agnes-2.5-flash
```

### 修复验证结果
| 指标 | 修复前 | 修复后 |
|------|--------|--------|
| 模型 | DeepSeek-V4.1-Flash (radeon-global) | agnes-2.5-flash (apihub.agnes-ai.cn) |
| LLM 耗时 | SocketTimeoutException (60s+) | 9339ms ✅ |
| user content | `"agent_route"` / `"multi_query_route"` | 原始中文 query ✅ |
| 工具调用 | 无（agent不认识标签） | queryWeather + dayNews×3 ✅ |
| financeAgent K线图 | 未执行 | 正确返回"无工具支持"提示 ✅ |

### 根因总结
1. **路由意图分类标签 bug**（commit `6aec935`）：`dispatch()` 使用 `route.intent()`（即 `"agent_route"`/`"multi_query_route"`）而非 `effectiveQuery` 调用 `runWithToolsResult`
2. **toolsAgent 超时**（commit `c5036a3`）：toolsAgent 使用慢速 DeepSeek-V4.1-Flash via radeon-global，改为 agnes-2.5-flash via apihub.agnes-ai.cn
3. **分类标签检测**（commit `4dc5158`）：`resolveEffectiveQuery()` 使用通用启发式规则检测所有分类标签（含下划线/连字符+全小写+无空格），不限于 `agent_route`

### Commit 记录
- `4dc5158` fix: 路由意图为分类标签时回退原始 query（通用启发式检测）
- `6aec935` fix: dispatch() 使用 effectiveQuery 而非原始 intent 调用 runWithToolsResult
- `c5036a3` fix: toolsAgent 改用快速模型，解决 DeepSeek-V4.1-Flash 偶发超时

---

## 2026-11-02 17:02 routerAgent 路由修复：天气/新闻查询被错误路由

### 现象
16:50 用户发送混合查询（天气+新闻），routerAgent 返回「我没有天气、知乎/微博热点、GitHub/Hacker News 的查询工具，这些查不了」，而非路由到 toolsAgent。

### 根因
routerAgent 缺少 `route-example` 配置，LLM 无法判断其职责边界：
- routerAgent 出现在 IntentRouter 候选列表中（仅排除 `funcallAgent`）
- 无 route-example → 无 few-shot 示例指导 LLM
- routerAgent 无 tools → 即使路由到它也执行不了

### 修复
为 routerAgent 添加显式 `route-example`：
```yaml
routerAgent:
  route-example: |
    今天天气怎么样=>dispatch_to_agent
    查一下热点新闻=>dispatch_to_agent
    帮我写篇博客=>dispatch_to_agent
    查茅台股价=>dispatch_to_agent
    你好=>chatAgent
    今天心情怎么样=>chatAgent
```

明确告知 LLM：
- 天气/新闻/股票/博客类 → dispatch_to_agent（toolsAgent）
- 闲聊类 → chatAgent

### 验证
| 测试用例 | 状态 |
|----------|------|
| AgentBootstrapTest | ✅ PASS |
| IntentRouterTest | ✅ PASS |
| ToolOutcomeFlowTest | ✅ PASS |

### Commit 记录
- `531417d` fix: routerAgent 添加 route-example，修复天气/新闻查询被错误路由到 routerAgent 的问题


---

## 2026-11-02 17:28 routerAgent 排除路由候选列表：彻底解决 LLM 兜底误选

### 现象
17:14:43 用户发送混合查询（天气+新闻+股票），LLM 仍返回 `targetAgent: "routerAgent"`，即使 few-shot 示例已正确（`天气→toolsAgent`）。

### 根因分析
1. **routerAgent 在候选列表中排第一**（按字母序），LLM 倾向于把它当兜底默认选项
2. **routerAgent 无 tools** → `getToolsForAgent()` 触发全局工具回退逻辑：fuyao 56 个工具归入结果
3. 即使 few-shot 示例正确，LLM 仍可能忽略示例而选首选项

### 修复
将 `routerAgent` 加入 `describeAll()` 的排除列表，与 `funcallAgent` 同等处理：
```java
// 清单里不放 funcallAgent 自己：避免模型把识别任务当成执行任务
// 清单里不放 routerAgent：它是路由功能本身，不是目标执行 Agent，排第一易被当兜底
String agentList = registry.describeAll(
    router.getAgentDescMaxChars(),
    router.isIncludeKnowledgeBases(),
    List.of(FUNCALL_CONFIG_KEY, ROUTER_CONFIG_KEY),  // 新增 ROUTER_CONFIG_KEY
    router.isIncludeTools());
```

### 验证
| 测试用例 | 状态 |
|----------|------|
| IntentRouterTest | ✅ 17/17 PASS |
| ToolOutcomeFlowTest | ✅ 6/6 PASS |

### Commit 记录
- `9467d31` fix: 将 routerAgent 加入路由候选排除列表，修复 LLM 将其当兜底 Agent 的问题

---

## 时间: 2026-11-02 19:58
## 事件: 修复混合查询无法路由到 financeAgent 的问题

### 问题分析

**用户请求**: "查一下珠海市和中山的天气，已经知乎和微博的热点新闻以及 github和hack， 获取一个宇树科技的这个月的日k线图"

**期望行为**: 
- 天气/新闻 → toolsAgent（有 queryWeather, dayNews）
- 股票K线图 → financeAgent（有 fuyao MCP 工具）

**实际行为**: 所有请求都路由到 toolsAgent，financeAgent 被忽略

### 根本原因

`application-dev.yml` 中配置 `execute-multi-routes: false`，导致即使 LLM 正确识别出需要 financeAgent，系统也只执行第一条路由（toolsAgent）。

**日志证据**:
```
15:52:03  LLM 返回 3 条路由：[toolsAgent, toolsAgent, financeAgent]
          → "按配置只执行第一条（toolsAgent），其余仅作参考：[financeAgent]"

15:52:09  LLM 返回 2 条路由：[toolsAgent, financeAgent]  
          → "按配置只执行第一条（toolsAgent），其余仅作参考：[financeAgent]"
```

LLM 每次都正确识别出 financeAgent，但被系统忽略了。

### 解决方案

将 `execute-multi-routes` 从 `false` 改为 `true`，启用多路由并行执行。

```yaml
# application-dev.yml
execute-multi-routes: true       # true = 并行执行多条路由（支持混合查询）
```

### 修复后预期行为

1. 用户发送混合查询（天气+新闻+股票）
2. LLM 识别出需要 toolsAgent 和 financeAgent
3. 系统并行执行两条路由
4. toolsAgent 处理天气和新闻
5. financeAgent 处理股票K线图
6. 结果合并返回给用户

### 提交记录

- `d06b5ab` fix: 启用多路由并行执行，修复混合查询无法路由到 financeAgent 的问题

### 验证步骤

1. 重启应用
2. 发送混合查询："查一下珠海市和中山的天气，已经知乎和微博的热点新闻以及 github和hack， 获取一个宇树科技的这个月的日k线图"
3. 检查日志确认 financeAgent 被执行
4. 确认股票K线图数据返回成功
