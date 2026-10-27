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
| 应用重启并端到端测试 | 待进行 | 需重启加载所有配置和代码变更 | P1 |
| 验证 "你好"/"你是谁" <3s 响应 | 待测试 | 预期: IntentRouter ~1s + 单次 LLM ~2s (修复上述 3 项后) | P1 |
| 验证 K 线图生成 (generateEcharts → fe_Echarts) | 待测试 | financeAgent 调用 generateEcharts(chartType=kline) | P1 |
| 验证 MCP 服务器连接 (4 个 fuyao server) | 待测试 | 检查日志 "🔌 开始连接 MCP servers" + 55 个工具注册 | P1 |
| 监控异步线程前缀 | 待测试 | 观察 "async-memory-" 和 "async-io-" 线程 | P1 |
| 评估 LLM 端点延迟优化 | 待评估 | p50 3.8s/p90 6.6s，考虑连接池/本地缓存/备用端点 | P2 |
| 模型 429 限流处理 (指数退避重试 + 熔断降级) | 待开始 | 解决模型端点 429 Too Many Requests 导致 500 | **P0 (最高)** |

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
