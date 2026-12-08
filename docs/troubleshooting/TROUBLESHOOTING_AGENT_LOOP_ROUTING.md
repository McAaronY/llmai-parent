# 排障：Agent「多轮才答上来 / JSON 解析失败 / 选错 Agent」三个问题的根因

> 时间：2026-09-17 排查。数据来源：`logs/app.2026-09-16.log`（20 次提问、68 次大模型请求的完整链路）。
> 结论先说：**三个现象是同一批缺陷的不同表现**，其中 2 个是我 09-16 那两轮修复自己引入/留下的，
> 必须如实记录。
> **状态（2026-09-18）：F1~F13 已全部落地，`mvn -o test` 全绿（llmai-agent 291、app 70）；
> F14（HTML 正文抽取）与 response_format 两项待确认。** 框架层的设计调整见
> [AGENT_RUNTIME_DESIGN.md](../design/AGENT_RUNTIME_DESIGN.md)。

## 0. 量级（先看是不是"感觉很慢"）

| 指标 | 值 |
|---|---|
| 提问数 | 20 |
| 大模型请求总数 | 68 = **意图识别 21（31%）** + 业务 Agent 42 + 语义总结 5 |
| 平均每次提问 | 3.4 次大模型调用 |
| 最坏单次（15:33 `ellogithub.com` 那次） | **9 次请求 / 7 次工具 / 38363 prompt token / 59 秒** |
| 第二坏（15:34 同一问题） | **2 分 23 秒**后直接给用户 `处理失败：timeout` |
| 一次误路由的代价 | 15:51 那条被丢给 `financeAgent`，单请求 prompt **12325 token**（55 个 MCP 工具全量进 prompt）；正常金融提问也要 26610 |
| 拦截/重试触发 | `🚫 重复或超次数` 11 次、`补提示重试一次` 1 次、`工具执行失败` 4 次 |

也就是说：**每一次提问都先白付一次大模型调用**（路由），一旦路由失败还要付两次。

## 1. 现象一：JSON 解析失败

### 1.1 真凶：`routerAgent.max-tokens=512` 撞上"带思考的模型"（我上一轮改出来的）

14:53「用工具查看一下这个网址」的完整链路：

```text
14:53:31 📥 {"finish_reason":"length","content":"","role":"assistant",
             "reasoning_content":"The user wants to check/use a tool to look at a website.
              Looking at the agents: - blogAgent: for writing blogs... - chatAgent: general chat..."}
14:53:31 ⚠️ 意图识别第 1 次没按 JSON 格式回答（模型回了空内容），补一句格式要求重问一次
14:53:39 📥 {"finish_reason":"length","content":"","reasoning_content":"…之前被路由到 financeAgent，
              然而这与查看网址并不匹配…"}
14:53:39 🧭 意图识别没按 JSON 格式回答，降级到默认对话 Agent chatAgent
```

`completion_tokens_details` 里 reasoning 与 text 合并计入 `completion_tokens`：
**512 的额度全部被思考吃掉，正文一个字没写出来** → 被判成"没按格式" → 再问一次还是被吃光 → 降级。
请求里虽然已经带了 `enable_thinking:false`（`LlmRequestExecutor.buildExtraBody`），但该网关不认，照样回 `reasoning_content`。

> 09-16 我为了防止"路由模型自己写整篇博客"把 16384 压到 512 —— **方向对，数值错**：
> 真正的约束应该是"别让它答题"，而不是"给它刚好写不完一篇的额度"，因为思考本身就要几百 token。

### 1.2 帮凶：`extractJson` 用 `indexOf('[')` + `lastIndexOf(']')` 抠 JSON

14:51 那条路由的真实回复：

```json
[{"intent":"agent_route",...,"targetAgent":"financeAgent","toolHint":"fuyao-a-share__get_stock_quote"}]

[{"intent":"query_stock_price",...}]
```

`indexOf`/`lastIndexOf` 会把两个数组**连中间的控制 token 一起**截出来 → 严格解析必挂；
这次只是因为 Jackson 默认只读第一个值才侥幸通过。
同时 `</s>` 这类终止符被当成正文返回（12:16 那条事故正文结尾就是 `</s>`），也没被清洗。

### 1.3 修法

| # | 改动 | 位置 |
|---|---|---|
| F1 | `routerAgent.max-tokens` 512 → **2048**，温度仍 0.1；`AgentConfig.checkRouterBudget()` 阈值同步改成「温度 ≤0.1 且 512 ≤ max-tokens ≤ 4096」 | `application.yml`、`application-dev.yml`、`AgentConfig` |
| F2 | **`content` 空但 `reasoning_content` 有 JSON 时，从 reasoning 里抠**：`ChatMessage` 加 `reasoning_content` 字段，`LlmRequestExecutor.content()` 做兜底。这一条同时能修 09-15 事故 3「正文写进思考里被判未收敛」 | `ChatMessage`、`LlmRequestExecutor` |
| F3 | `extractJson` 改**括号平衡扫描**取第一个完整数组/对象；统一清洗 `</s>`、`<think*>`/`</think*>`、`<\|im_end\|>` 等特殊 token | `LlmRequestExecutor` |
| F4 | 路由请求带 `response_format={"type":"json_object"}`（`AgentInstance.extra-body` 字段目前**根本没被消费**，顺手接通） | `ResolvedConfig`、`LlmRequestExecutor` |

## 2. 现象二：经常要好几轮才答上来

### 2.1 根因 A：失败文案**诱导模型重试**（我的 bug）

15:33 用户把域名写成 `ellogithub.com`（少个 h），模型看到的结果是：

```text
【已拦截】主机 ellogithub.com 解析到内网/回环地址 ellogithub.com（域名解析失败：…），
本工具禁止访问（防 SSRF）。… 本次未发出请求，请把原因转告用户或换一个公网地址。
```

「解析失败」被并进了「内网被拦 + 换一个公网地址」→ 模型老老实实开始换地址绕：
`https://www.bing.com/search?q=ellogithub.com` → `/.git` → `dns.google/resolve` → `whois.domaintools` → `google.com/search`
→ 每个都算一次 `httpGet` → 撞 `max-calls-per-tool=3` → 🚫 6 次 → 模型还在换 → 9 轮 / 59 秒。

**修法 F5**：`HttpUrlGuard` 把「域名解析失败」从内网拦截里拆出来，文案改成不可重试的方向：
`【地址打不通】域名 ellogithub.com 解析不了，很可能是网址拼错了。请停止重试，直接请用户核对网址（不要改用搜索引擎/whois/DNS 站点绕路）。`

### 2.2 根因 B：把 HTML 源码当正文回喂

```text
【HTTP 200】GET https://cn.bing.com/search…（经过 1 次重定向）
content-type: text/html; charset=utf-8｜用时 603ms
—— 响应正文 ——
<!DOCTYPE html><html dir="ltr" …><script type="text/javascript" nonce="PvIMlEPPi…
```

`text-content-types` 里有 `text/` 前缀 → 整页 HTML（4000 字里全是标签、nonce、meta）进去，
模型拿不到答案 → 只能再试别的站点 → 又一层循环。

**修法 F6**：`text/html`/`text/xml` 走轻量正文抽取（剥 `<script>/<style>/<noscript>` 与标签、折叠空白、优先取 `<title>` 与 `og:description`），并在结果里注明「已抽取正文」；JSON 接口不受影响。

### 2.3 根因 C：重定向把 body 挂到 GET 上（我的 bug）

```text
15:35:10 🔧 [httpRequest] POST https://www.bing.com/search
15:35:10 🔧 [httpRequest] GET  https://cn.bing.com/search
15:35:10 ❌ 工具执行异常: httpRequest
15:35:10 🔧 工具 httpRequest({"method":"POST","body":{…}}) => 工具执行失败: method GET must not have a request body.
```

第二跳是 307/308 时 `keepBody=true`，但此时方法已经在第一跳被降级成 GET → 构造 `GET + body` → OkHttp 直接抛
→ 回喂成"工具执行失败" → 模型再试 → 又一轮。

**修法 F7**：`keepBody` 必须再与「下一跳方法允许带 body」取交集；`requestBodyOf` 对 GET/HEAD 无条件忽略 body（双保险）；`IllegalArgumentException` 在工具内部转成 `【参数不合法】`，不打 ERROR 全栈。

### 2.4 根因 D：LLM 卡住就直接把异常丢给用户

```text
15:35:18 📤 [LLM请求] …（之后 2 分钟无响应）
15:37:18 ERROR AiConversationService - Agent[chatAgent] 处理失败
15:37:18 ❌ 异常记录: 原因=SocketTimeoutException: timeout
15:37:18 ========== 输出用户: 处理失败：timeout ==========
```

`OkHttpLlmHttpClient` 的 `readTimeout=120s` 写死；超时后既不重试、也不切 `llm.fallback-models`，
`dispatch()` 直接返回 `"处理失败：" + e.getMessage()` → 用户看到 `处理失败：timeout`（`model=null`）。

**修法 F8**：LLM 请求失败/超时时按重试序列兜底（2026-12-08 补全）：先用 `llm.fallback-models`
首选重试，再回切请求前的原模型，次数由 `llm.retry-max-attempts` 控制（默认 2）。
旧实现只调用 `ModelRouter.nextFallback`，而它要求当前模型在 fallback 列表中才有下一个——
主模型（如 MiniCPM-V-4.7-35B-A3B）不在列表时返回 null，导致现场 `SocketTimeoutException: timeout`
直接冒泡成「子 Agent 执行失败」，完全不重试；现已改为 `LlmChatClient.buildRetryConfigs` 编排，
主模型超时也能兜底。最终兜底走 `LlmChatClient.degradeToAnswer()` 那种可读文案；`readTimeout` 提到配置项。

### 2.5 根因 E：每问必过一次大模型路由（31% 的调用量）

21/68 次请求是意图识别。**修法**：场景明确的入口传 `agent=blogAgent` 直连（09-16 已实现，前端还没用）；
再进一步可以对「同一 session 内、上一轮已确定 Agent 且本轮是追问」做短路（用现有路由历史判断，不必每次问模型）。

## 3. 现象三：选错 Agent

### 3.1 现场

| 时间 | 输入 | 路由结果 | 应该 |
|---|---|---|---|
| 14:51 | `https://hellogithub.com/ 这个网址是做什么的呢` | **financeAgent**，confidence 0.95，toolHint `fuyao-a-share__get_stock_quote`（**不存在的工具名**） | chatAgent（它有 httpGet） |
| 14:53 | `用工具查看一下这个网址` | 路由两次空正文 → 降级 chatAgent | chatAgent |
| 14:55+ | `用http 获取一下这个网址的内容` | 降级 chatAgent | chatAgent |

14:51 的 reasoning 第一句就是理解偏了：「用户现在想知道**GitHub 里有哪些适合 AI 开发者的开源项目**」，
而清单里唯一"能查东西"的是 financeAgent → 于是选中它，还顺手编了个股票行情工具名。

### 3.2 四条结构性原因

1. **路由只看 `desc`，完全看不到 Agent 有哪些工具**。清单长这样（就是当时的实际 prompt）：
   ```text
   - financeAgent: 金融数据分析师，专门查询 A 股个股行情…
   - systemAgent: 系统命令执行助手，可执行系统命令…
   - chatAgent: 通用对话助手，回答日常问题、天气查询、热点新闻等.
   - blogAgent: 博客写作助手，专门写博客/技术文章/公众号推文…
   ```
   没有一行告诉模型"谁能打开网址"。你把 `httpGet/httpRequest` 改绑到 chatAgent（工作区现状
   `agents={"chatAgent","blogAgent"}` / `{"chatAgent"}`）之后，**chatAgent 的 desc 仍然只写"日常问题/天气/新闻"**
   —— 能力与描述不一致，路由永远选不到它。这是"选错 Agent"的第一位原因，且**不是模型的问题**。
2. **路由历史把错误钉住**。14:53 的 reasoning：「根据之前的路由参考，用户曾问过 hellogithub.com…并被路由到了
   financeAgent。然而这与查看网址并不匹配。**不过，之前的参考显示**…」——
   现在的提示词写的是「同一用户的连续问题默认保持路由一致，除非明显换话题」，模型把"一致"当成了强约束。
3. **`toolHint` 不校验**：模型能编出不存在的工具名（说明它并没有理解清单），而现在照原样透出给前端。
4. **多条 route 会被全部执行**：`AiConversationService.ask()` 里 `for (RouteResult route : routes) dispatch(...)`
   并把每个 Agent 的回答**拼接**成一段。模型只要回两条，就同时烧两次调用、出现"对的答案 + 错的答案"混排。

### 3.3 修法

| # | 改动 | 位置 |
|---|---|---|
| F9 | **`desc` 与真实工具对齐**（纯配置）：chatAgent 补成「…还能打开网址/抓取网页内容(httpGet)、调用接口(httpRequest)」；或者单开一个 `webAgent`（只配 yml 即可，09-16 的 `system-prompt` 能力已支持） | `application-dev.yml` |
| F10 | **能力清单带上工具名**：`describeAll` 每行追加 `tools=[httpGet,queryWeather]`（新增 `llm.router.include-tools`，默认 true）。给模型"谁能干什么"的硬依据，比描述文字可靠得多 | `AgentRegistry`、`IntentRouter` |
| F11 | 路由历史文案改成：**「话题变了必须换 Agent；历史只用于消解『它/刚刚那个地址』这类指代，不得用来决定 Agent」** | `IntentRouter` |
| F12 | 校验 `toolHint`：不在该 Agent 的工具集合内 → 归一成 `none` + WARN | `IntentRouter` |
| F13 | 默认**只执行置信度最高的那条 route**（`llm.router.execute-multi-routes=false`），其余仅作为 `intents` 返回给前端参考 | `AiConversationService` |

## 4. 落地情况（2026-09-18）

| 级别 | 内容 | 状态 |
|---|---|---|
| P0 | F1 额度 512→2048 + 启动自检；F2 `content` 空时用 `reasoning_content` 兜底；F5 解析失败拆成独立文案且禁止绕路；F7 重定向不再给 GET 挂 body | 已完成 |
| P1 | F3 括号平衡抠 JSON + 控制 token 清洗；F10 清单带 `[工具: …]`；F13 默认只执行首条 route；F11 历史只做指代消解；F12 toolHint 校验；F8 超时切 `fallback-models` 重试 + 异常翻译成人话 + `llm.http.*` 超时配置化 | 已完成 |
| 结构性新增 | `ToolOutcome(content/error/terminate)` + 批内全 terminate 就掐循环并强制收尾（对齐 pi agent-core，见 docs/design/AGENT_RUNTIME_DESIGN.md） | 已完成 |
| 待确认 | F9 chatAgent 的 `desc` 与工具对齐（纯配置，需你确认措辞）；F4 `extra-body`→`response_format`；F6 HTML 正文抽取 | 未做 |

> F9 说明：路由误判的根因之一是「清单看不出谁能打开网址」。代码侧已经用 F10（带工具名）补上了，
> 但 `chatAgent` 的 desc 里最好也写一句「可抓取网页/调用只读接口」，这句要改 `application-dev.yml`
> 里你自己维护的 Agent 描述，所以留给你定。

## 5. 需要顺带纠正的两处现状（不改代码，需要你定）

1. **HTTP 工具绑定被挪到 chatAgent 了**（工作区相对 `HEAD` 的改动：`agents={"chatAgent","blogAgent"}`、`{"chatAgent"}`）。
   这样"抓网页"人人可用、路径最短，但副作用是**任何路由失败的提问都会落到一个手里有 `httpRequest`（可 POST 任意外部地址）的通用 Agent**。
   建议二选一：① 保持现在这样，但 `httpRequest` 收回 `systemAgent`，chatAgent 只留只读 `httpGet`；② 新建 `webAgent` 专管网址/接口，chatAgent 回到纯对话。
2. **`llm.agents.<key>.extra-body`（含 provider 专属字段）目前是死配置**：`ResolvedConfig` 没带这个字段，`LlmRequestExecutor` 只硬编码 `enable_thinking:false`。要发 `response_format` 得先把它接通（F4）。

## 6. 验证方式（修完后照这个跑）

```bash
mvn -o test                       # 全模块必须绿
# 真机三条必测样本（就是这次的现场）
1) 用工具查看一下这个网址：https://hellogithub.com/     → 期望 1 次路由 + 1 次 httpGet，2 轮内出答案
2) 打开一个不存在的域名 https://ellogithub.com/        → 期望 1 次 httpGet 后立刻回「请核对网址」，不换站点重试
3) https://hellogithub.com/ 这个网址是做什么的呢        → 期望 targetAgent=chatAgent（不是 financeAgent）
```
