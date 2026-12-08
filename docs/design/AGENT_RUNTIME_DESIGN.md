# Agent 运行模型调整（参考 pi agent-core 的设计）

> 时间：2026-09-17～09-18。
> 参考实现：`/Users/yangyunli/vscodeProjects/pi/packages/agent`（`@earendil-works/pi-agent-core`）
> 的 `src/agent-loop.ts`、`src/types.ts`、README 的 Tools / Event Flow / Error Handling 章节。
> 相关代码：`ai/tool/ToolOutcome.java`、`ai/tool/ToolFactory.java`、`ai/client/LlmChatClient.java`、
> `ai/client/ModelText.java`、`ai/agent/IntentRouter.java`、`ai/runtime/AiConversationService.java`。
> 排障背景见 [TROUBLESHOOTING_AGENT_LOOP_ROUTING.md](../troubleshooting/TROUBLESHOOTING_AGENT_LOOP_ROUTING.md)。

## 1. 为什么要参考它

pi 的 agent 循环把三件事做成了**框架契约**，而我们原来是靠提示词"劝"模型：

| 问题 | 我们的旧做法 | pi 的做法 |
|---|---|---|
| 工具失败后模型绕圈 | 在结果文案里写"请不要重试"（现场：一个拼错域名被绕成 9 轮 / 38363 token） | 工具结果带 `isError` + `terminate`；**整批都 terminate 就跳过下一次模型调用** |
| 执行前安全闸门 | 散在各个工具实现里 | `beforeToolCall` 预检：可以 `block + reason + terminate`，框架统一上报成错误结果 |
| 出错时用户体验 | 把 `e.getMessage()` 拼进回答（出现过「处理失败：timeout」「处理失败：null」） | 工具/请求异常一律转成结构化事件，UI 层负责给出可读信息 |
| 输出预算 | 一个 `max_tokens` 混着用（routerAgent 给 512 结果"只剩思考没正文"） | `thinkingLevel` + `thinkingBudgets`：思考预算与正文预算分开 |

## 2. 落地的四条（本次改动）

### 2.1 `ToolOutcome`：content / error / terminate

```java
ToolOutcome.ok(text)        // 成功，可进 functionCall 缓存，模型可继续推理
ToolOutcome.stop(text)      // 成功但本轮到此为止（例：让用户回编号选地点）—— 仍然可缓存
ToolOutcome.error(text)     // 失败，也许再试一次就好（网络抖动、对端 5xx 之后的重试）
ToolOutcome.terminal(text)  // 失败且明确不该再试（域名不存在、被安全策略拦下、入参不合法）
```

* 工厂 `ToolFactory.invokeOutcome/invokeAllOutcomes` 负责归一化：工具可以直接返回 `ToolOutcome`；
  仍返回 `String` 的老工具由 `llm.tool.stop-result-prefixes` / `no-retry-result-prefixes`
  按文案前缀补标记（天气的 `【需要用户选择】` 就是靠这个生效，不用改工具签名）。
* **失败结果一律不进缓存**（`error=true` 直接跳过），不再依赖"前缀名单"这一条独木。
* `ToolFactory.invoke(...)` 仍返回 `String`，老调用方与测试零改动。

### 2.2 批内规则：全 terminate 才掐循环

`LlmChatClient.invokeToolRound` 返回 `ToolRound(results, allTerminal)`；
`allTerminal` 的定义与 pi 的 `shouldTerminateToolBatch` 一致：**本轮所有结果都 terminate** 才算，
混了一个成功结果就继续正常推理。掐循环后走 `wrapUpAfterTerminalTools()`：

1. 再发一次**不带 tools** 的请求（模型物理上不可能再要求调用工具）；
2. 提示它「不要再调工具，把已知情况和用户需要补的信息讲清楚」；
3. 这一步也失败 → `degradeToAnswer()` 的可读降级文案。

被框架拦截的调用同样带语义：超次数拦截、重复调用拦截都标 `terminal`，
所以 09-16 那种「3 次上限后模型还在换站点试」最多再多一轮就强制收尾，而不是烧到 9 轮。

### 2.3 异常一律翻成人话

`AiConversationService.readableFailure(e)`：按异常类型给固定文案，**绝不把 `e.getMessage()` 拼给用户**
（现场出现过 message 里带整个请求 JSON、以及 null）：

| 异常 | 用户看到 |
|---|---|
| 超时 | 「这次大模型迟迟没有回应（请求超时），我没有替你编一个答案。可以稍等几秒再问一次，或把问题拆小一点。」 |
| 连不上 | 「连不上大模型服务（网络或对端问题）…」 |
| 指定的 Agent 不存在 | 「系统里没有找到你指定的那个智能体…」 |
| 其它 | 「这一轮没能完成回答（异常类名）。麻烦把问题再说具体一点…」 |

配套：`llm.http.*` 把 `OkHttpLlmHttpClient` 里写死的 15/120/30 秒超时改成配置；
`LlmChatClient.requestWithFallback()` 在请求失败时按重试序列兜底：先用 `llm.fallback-models`
首选（如 openrouter/free）重试，再回切请求前的原模型，次数由 `llm.retry-max-attempts`
控制（默认 2）。原模型不在 fallback 列表时也能重试——这是旧实现 `nextFallback` 返回 null
导致「主模型超时完全不重试」的根因。

### 2.4 输出预算与"答案写在思考里"

* `ModelText.content(resp)`：`content` 为空时退回 `reasoning_content`（带思考的供应商就这个形状），
  顺带统一剥掉 `</s>`、`<|...|>`、`<thinking>` 这类被当正文吐回来的控制 token。
* `ModelText.extractJson`：改成**括号平衡扫描**取第一个完整结构（旧实现 `indexOf('[')` + `lastIndexOf(']')`
  会把"解释 + 数组A + 控制 token + 数组B"整段圈进来 → 必挂）。
* `finish_reason=length` 现在会明确 WARN（`LlmRequestExecutor.content`）：
  这正是 routerAgent 之前 512 额度下的真实故障形状——"模型在思考，但没正文"。
* `routerAgent` 预算：`temperature 0.1` + `max-tokens 2048`（512 会"只剩思考没正文"，16384 会允许它答题），
  并由 `AgentConfig.checkRouterBudget()` 在启动时自检，配歪了直接 WARN。

## 3. 路由（选错 Agent）一并调整的三点

1. **能力清单带上工具名**：`- chatAgent: 通用对话助手… [工具: httpGet,dayNews,queryWeather]`。
   模型看描述判断不出"谁能打开网址"，看工具名能。开关 `llm.router.include-tools`（默认 true）。
2. **路由历史降级为"只做指代消解"**：旧文案「连续问题默认保持路由一致」会被模型当强约束，
   把上一轮的误判一直钉着（09-16 现场它的思考里明确写了"与查看网址不匹配，不过之前的参考显示…"）。
3. **`toolHint` 校验 + 只执行首条 route**：编出来的工具名归成 `none`；
   `llm.router.execute-multi-routes=false`（默认）时只执行置信度最高的一条，
   不再把多个 Agent 的回答拼成一段。

## 4. 没照搬的部分（差异与原因）

| pi | 我们 | 原因 |
|---|---|---|
| 事件流（`tool_execution_start/end`、`message_update`） | 日志 + `pendingToolCalls` | 我们是服务端一次性返回，没有前端事件通道 |
| `AgentMessage` / `convertToLlm` / `transformContext` | 语义记忆 + 滑动窗口（`docs/design/LLM_Memory.md`） | 上下文压缩我们已经在记忆层做了 |
| `afterToolCall` 任意改写结果 | 只做截断与缓存判定 | 暂不需要业务级后处理钩子，先不加可配置面 |
| `shouldStopAfterTurn`（每轮前决定是否压缩） | 固定 `max-rounds` + 全部 terminate 时收尾 | 语义记忆已在每轮后累计，不需要额外压缩钩子 |
| tool 结果多模态分块 `content[]` | 纯文本 | OpenAI 兼容链路里 `tool` 消息我们只放文本 |

**下一步（未做，等确认）**
1. `response_format={"type":"json_object"}`：需要把 `llm.agents.<key>.extra-body`（现在是死配置）
   接进 `ResolvedConfig` 与 `LlmRequestExecutor`，路由请求就能强制 JSON。
2. HTML 正文抽取（现在把整页源码回喂，模型读不到重点就会反复换站点重试）。
3. 把 `SystemTool` / `WeatherTools` 改成直接返回 `ToolOutcome`（现在靠前缀映射，能用但绕）。
4. 多轮 `steering`（用户在模型跑工具循环时插话）—— pi 有 `steeringMode`/`followUpMode`，我们只有
   FRONTEND 工具暂停/回喂这一种中断方式。

## 5. 验证

```bash
mvn -o test        # 全模块 BUILD SUCCESS：llmai-agent 291 例、app 70 例
```

新增/改动的关键用例：

* `ToolOutcomeFlowTest`（新 6 例）：全部 terminate → 掐循环 + 收尾请求不带 tools + 用户拿到可读回答；
  混合批次不掐；超时 → 切备用模型重试；多条 route 默认只执行首条（可开回）；
  老工具的前缀映射成 stop/terminal；`stop` 与 `terminal` 的 error 标记区别。
* `ModelTextTest`（新 8 例）：reasoning 兜底、控制 token 清洗、解释+JSON、两个数组、围栏与串内括号、
  字符串里的 `]` 不骗过平衡扫描。
* `OkHttpToolTest`（25 例）：新增「解析失败必须不可重试且文案不许绕路」「5xx 标不可重试」
  「POST→GET 降级后第二跳不得再带 body」（回归 `method GET must not have a request body`）
  「超时是可重试失败（不掐循环）」。
* `IntentRouterTest`（18 例）：清单带工具名与开关、toolHint 归正、未知 targetAgent 不多问、
  反指令规则进 prompt、答题后催一次格式恢复命中 blogAgent。
* `FullPipelineFlowTest.gracefulErrorWhenLlmDown`：改成断言新契约（人话、不含「处理失败」/「=null」）。
