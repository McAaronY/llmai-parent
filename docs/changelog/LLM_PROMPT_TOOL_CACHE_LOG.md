# Agent 提示词 / functionCall 缓存 / 日志全量 优化说明

> 2026-09-15 落地，覆盖四件事：意图识别提示词瘦身、大模型 functionCall 结果缓存、
> dev 日志不再截断、技能（Skill）第 1 层提示词 1000 字硬上限。
> 相关模块：`llmai-agent`（全部逻辑）、`app`（yml / logback 配置）。

## 0. 一页看全（配置汇总）

```yaml
llm:
  router:                       # 意图识别提示词（只送 Agent 清单）
    agent-desc-max-chars: 60    # 清单里每个 Agent 描述最多多少字
    include-knowledge-bases: false   # 是否额外列出知识库名字（只列名字，不带说明）
    max-examples: 6             # few-shot 示例总条数上限（以前 2 条，一半 Agent 根本没示例）
    max-examples-per-agent: 1   # 每个 Agent 最多贡献几条示例
    format-retry: true          # 模型回了正文而不是 JSON 时，催一次格式再降级（见事故复盘）
    include-tools: true         # 清单每行带上该 Agent 的工具名：判"谁能干什么"比看描述准
    execute-multi-routes: false # false = 只执行置信度最高的一条路由
    example-query-max-chars: 30
    history-rounds: 3           # 路由历史最多回带几轮（与 memory-max-rounds 无关）
    history-query-max-chars: 40

  tool-cache:                   # 大模型 functionCall 结果缓存
    enabled: true
    ttl-seconds: 300            # 同 (工具 + 参数) 多久内直接复用上次的结果
    max-entries: 200            # 最多缓存多少条，超出按 LRU 淘汰
    max-value-chars: 100000     # 超长结果不缓存
    exclude-tools:              # 不缓存名单，尾部 * 为前缀匹配
      - ProcessSystem
      - skill__*
    exclude-result-prefixes:    # 结果以这些前缀开头也不缓存（错误/拦截结论不能固化 5 分钟）
      - 【请求失败】
      - 【已拦截】
      - 【参数不合法】
      - 【工具未启用】
    # 另外：@AgentTool(cacheable = false) 的工具（如 httpRequest 这类有副作用的写操作）
    # 永远不进缓存，不需要在这里点名

  log:
    max-payload-chars: 0        # 0 = 不截断（dev 必须全量）；prod 建议 2000

  http:                         # 调大模型的 HTTP 客户端超时（原来写死在代码里）
    connect-timeout-seconds: 15
    read-timeout-seconds: 120   # 现场出现过卡满 120s 后把「处理失败：timeout」甩给用户
    write-timeout-seconds: 30

  tool:                         # 工具调用循环（functionCall loop）保护
    max-rounds: 8               # 一次提问里工具调用循环的最大轮次（原来写死在代码里）
    block-duplicate-calls: true # 同工具 + 同参数的重复调用不再执行，只回喂提示
    max-calls-per-tool: 3       # 一次提问里同一个工具最多调几次（含换参数的），0=不限制
    max-result-chars: 6000      # 单条工具结果回喂大模型前的长度闸门，0=不限制
    stop-result-prefixes:       # 结果以此开头 = 成功但本轮必须结束（如让用户回编号选地点）
      - 【需要用户选择】
    no-retry-result-prefixes:   # 结果以此开头 = 失败且不许再试（同参数重发必然同一个错）
      - 【已拦截】
      - 【参数不合法】
      - 【工具未启用】


  skills:
    max-prompt-chars: 1000      # 第 1 层技能目录提示词上限（详见 docs/modules/llmai-skills.md）
    catalog-desc-max-chars: 120

  http-tool:                    # HTTP functionCall 边界（详见 docs/changelog/HTTP_TOOL_AND_BLOG_AGENT.md）
    enabled: true
    max-response-chars: 4000    # 回喂正文上限，必须 <= tool.max-result-chars
    max-response-bytes: 2000000
    allow-private-network: false # 防 SSRF；dev 要调本机接口时才打开
    allow-hosts: []             # 非空 = 只允许这些域名
    deny-hosts: [169.254.169.254, metadata.google.internal]

  agents:
    <agentKey>:
      system-prompt: |          # 完整人设写进配置即可新增 Agent（blogAgent 就是这么加的）
        …
      tools: [httpGet]          # 不写 = 由 @AgentTool(agents={…}) 自动绑定
```

这些默认值都写在代码里（`AgentConfigProperties.Router/Log/Tool`、`ToolCacheProperties`、
`HttpToolProperties`、`SkillProperties`），yml 不配也能跑；公共安全值写在
`app/src/main/resources/application.yml`，环境相关的写在 `application-dev.yml`。

---

## 1. 意图识别提示词：只告诉模型「有哪些 Agent」

### 改造前

`AgentRegistry.describeAll()` 把每个 Agent 的**整段描述 + RAG 元数据（含知识库说明文本）**
拼进清单，模板里还写死了一组业务示例（微博热点 / 广州天气 / 茅台股价 / 当前系统），
few-shot 示例把 `route-example` 的**每一行**都展开，路由历史按 `memory-max-rounds`（默认 10 轮）回带。

dev 日志里实测一次路由请求体 2233 字（且当时被截到 2000 字，完整内容看不到）。
实测同样 4 个 Agent（`llm.agents.*` 现有配置）的能力清单：

| | 清单 | few-shot 示例 | 路由历史 |
|---|---|---|---|
| 改造前 | 588 字 | 7 条（financeAgent 写了 5 行示例全部展开） | 最多 10 轮 |
| 改造后 | 209 字（↓64%） | 2 条（`max-examples`） | 最多 3 轮，问题截到 40 字 |

### 改造后

只送「Agent 名 + 一句话能力」，其它一概不发：

| 内容 | 是否进路由 prompt | 原因 |
|---|---|---|
| `- chatAgent: 通用对话助手，回答日常问题…` | ✅ | 路由只需要这个 |
| 描述里 `| 重要规则：禁止输出其他模型…` | ❌ | 那是业务 Agent 的人设约束，选 Agent 用不到 |
| Agent 的 systemPrompt / model / temperature / max-tokens | ❌ | 与路由无关 |
| RAG 知识库说明文本（"包含金融术语词典、上市公司年报……"） | ❌ | 想带也只是带知识库**名字**，开关 `include-knowledge-bases` |
| `route-example` 的第 2~N 行 | ❌ | 每个 Agent 一行示例足够，多的只是重复 |
| 模板里写死的 4 条业务示例 | ❌ | 换 Agent 就要改代码，且与清单信息重复 |
| 路由历史 | ✅（最多 3 轮，问题截到 40 字） | 只用来判「话题是否延续」 |

另外两处修正：

- Agent 清单与 few-shot 示例都**按名字排序**后再生成（注册表是 `ConcurrentHashMap`，
  不排序会导致同一份配置每次 prompt 字序不同，效果与缓存都不稳定）；
- 降级日志 `log.error("意图识别失败，降级到默认对话 Agent {}", target, e.getMessage())`
  改为传异常对象 `e`，堆栈才进得了日志文件（原来 `e.getMessage()` 被当成多余参数丢掉）。

验证：`IntentRouterTest`（清单内容、知识库开关、23 个 Agent 时 prompt < 1600 字）。

---

## 2. 大模型 functionCall 结果缓存

### 为什么要缓存

同一次提问里大模型经常用**完全相同的参数**重复调同一个工具：意图识别一轮、Agent 推理一轮，
追问时再一轮；天气/新闻/行情/基金这类外部接口既慢又计费（和风天气免费额度只有 1000 次/天）。

### 怎么做的

新增 `com.yangyun.llmai.ai.tool.ToolCallCache`，挂在 `ToolFactory.invoke()` 这个唯一出口上，
所以 **@AgentTool 注解工具、HTTP 动态注册工具、MCP 工具、技能工具**全都自动受益，
不需要改任何工具代码。

```
大模型发起 tool_call
  → key = 工具名 + 归一化参数 JSON（嵌套 map 按 key 排序后重新序列化）
  → 命中 → 直接返回上次结果，不再执行 handler          日志：♻️ [缓存命中] 工具 queryWeather(...)
  → 未命中 → 执行 handler → 结果写缓存                日志：🧰 [缓存写入] 工具 ... 结果 N字 已缓存
```

关键规则（都是踩过的坑）：

| 规则 | 说明 |
|---|---|
| 参数等价判定 | `{"a":1,"b":2}` 与 `{"b":2,"a":1}` 视为同一次调用；参数不同绝不共用 |
| 失败结果不缓存 | `工具执行失败...` / `工具未注册...` 不进缓存，下一轮会真重试 |
| 前端执行工具不缓存 | `executor=FRONTEND` 的结果本来要等前端回喂 |
| 工具重载即失效 | `register()` / `remove()` 会清掉该工具的全部缓存（MCP 重连后不会拿旧结果） |
| 超长结果不缓存 | 超过 `max-value-chars` 直接透传，防止内存被大返回值占掉 |
| 不做 single-flight | 同一时刻并发进来的相同调用可能各执行一次（代价远小于加锁复杂度） |

启动日志：`🧰 函数工厂就绪: 工具线程池=8 functionCall缓存=开启 存活=300s 容量=200`；
每个工具注册时打印 `cache=true/false`，运维一眼能看出哪些工具走了缓存。
统计口径（命中率、条目数、淘汰数）在 `factory.toolCache().stats()`。

手工装配（`new ToolFactory(objectMapper)`，例如单元测试）默认**不开**缓存，保持旧行为；
Spring 容器里走 `ToolFactory(objectMapper, ToolCacheProperties)`，缓存默认开启。

验证：`ToolCallCacheTest`（11 例：归一化、TTL、LRU、排除名单、失败不缓存…）、
`ToolFactoryCacheTest`（8 例：端到端 invoke/invokeAll、覆盖注册失效、开关关闭退回原行为）。

> 注意：数据时效敏感的工具（比如查实时行情的 `fuyao-*`）请把 TTL 调小或加进 `exclude-tools`。
> 现网若发现"结果像旧的"，第一排查点就是 `llm.tool-cache.ttl-seconds`。

---

## 3. 日志：dev 必须全量，不再各处写死截断

### 问题

代码里散落着 6 处写死的日志截断（2000 / 1000 / 200 / 80 字），恰好把排障最需要看的
完整 prompt 与模型响应切掉了；一天的 dev 日志里出现过 121 次「截断」标记。
另外 Redis 管理接口里还有一处 `e.printStackTrace()`，堆栈只进 stdout、不进日志文件。

### 方案

收敛成一个开关：`llm.log.max-payload-chars`（实现 `com.yangyun.llmai.ai.log.LogText`）。

| 取值 | 行为 | 用法 |
|---|---|---|
| `0`（默认，dev 已显式写 0） | 完全不截断，日志里就是发给模型的原文与模型回带原文 | 本地排障 |
| `>0`（prod 建议 2000） | 所有调用点统一按该上限截断，并附「原文 N 字符」 | 线上控盘 |
| `-1` | 退回各调用点自己的默认上限 | 需要精细控制时 |

改走的调用点：jdk / okhttp 两个 LLM HTTP 客户端的请求体与响应体、工具结果与工具参数日志、
记忆追加内容与异常记录日志、语义记忆补写原文日志。
`logback-spring.xml` 只负责格式与落盘（`%d{...HH:mm:ss.SSS} [%thread] %-5level %logger{36} - %msg%n`，
控制台 + `logs/app.log` 双写），不再参与内容裁剪。

**仍然保留的截断（有意为之，别当 bug 找）**：这些是给大模型的上下文预算，不是日志。

| 配置 | 控制什么 |
|---|---|
| `llm.semantic-memory.max-*` | 提交给模型的历史语义长度 |
| `llm.skills.max-body-chars` / `max-resource-chars` | SKILL.md 正文、附件单次返回长度 |
| `llm.skills.max-prompt-chars` | 第 1 层技能目录提示词长度（见第 4 节） |
| `MemoryExceptionRecord` 500 字 | 存进记忆实体的异常摘要长度（不是日志） |
| `llmai-bot` 的 `Tokens.tail(...,120)` | Telegram 用户消息预览（完整正文在 AI 链路日志里） |

dev 全量后日志体积会明显上涨（一次带 MCP 工具列表的请求就是几十 KB），
`logs/` 已在 `.gitignore` 里；磁盘敏感时把 prod 配成 2000、dev 临时调 0 即可，**不用改代码**。

验证：`LogTextTest`（4 例），以及启动日志 `📝 日志截断上限: 不截断（全量输出，含完整 prompt 与模型响应）`。

---

## 4. 技能提示词：第 1 层硬上限 1000 字

`SkillService.systemPromptBlock()` 重写：

- 固定文案从「开头说明 + 使用规则 1/2/3/4」压成一段话；
- 目录条目不再输出 `<version>`（路由用不到），技能与示例都按名字排序保证 prompt 稳定；
- 超出 `max-prompt-chars`（默认 1000 字）时按「去 `<location>` → 压描述 → 少列技能（并告诉模型
  还有 N 个可以直接 `load_skill`）」逐级压缩，每级都有日志；
- `auto-load` 的技能正文属于第 2 层，不计入该预算，但整块仍超预算时会 WARN 提醒改成按需加载。

实测（`app/src/main/resources/skills` 真实两个技能）：chatAgent 448 字 / financeAgent 442 字
（改造前同场景约 611 字），且技能再多也不会再超过 1000 字。

验证：`SkillServiceTest`（新增 4 例：30 个长描述技能仍 ≤1000 字、先丢 location、
技能少时不压缩、预算设 0 时不限制）。

---

## 5. 排障速查

| 现象 | 先看哪里 |
|---|---|
| 想确认模型到底收到什么 | `logs/app.log` 搜 `📤 [LLM请求` （dev 已是全量） |
| 路由选错 Agent | 搜 `🎯 意图:`；确认该 Agent 的 `desc` 第一句是否说清了能力（清单只取第一句、截到 60 字） |
| 说"结果是旧的" | 搜 `♻️ [缓存命中]`；把 `llm.tool-cache.ttl-seconds` 调小或把工具加进 `exclude-tools` |
| 日志太大 | prod `llm.log.max-payload-chars: 2000`，或临时把 MCP 工具很多的 Agent 降级日志级别 |
| 技能没被用上 | 搜 `🧰 Agent[...] 注入技能工具`，再看是否被压缩掉了（`技能提示词...已压缩到`） |
| 一个提问里同一个工具被调了好几次、还没结果 | 搜 `♻️ [缓存命中]` 与 `🚫 ... 重复调用工具`；说明工具返回了歧义但没给消歧参数，见 `docs/troubleshooting/TROUBLESHOOTING_WEATHER_TOOL_LOOP.md` |
| 天气工具让用户选编号 | 搜 `🌏 天气查询[拼音\|中文]有 N 个...`；清单每行都带 `（seq=N）`，模型应原样转述并带 `seq` 再调一次 |
| 天气查出来是别的城市 | 搜 `🌏 天气查询[...]锁定地点`；多半是模型没把用户原文写进 `cityCn`，看 `📤 [LLM请求` 里的 `arguments` |
| 模型漏传 cityCn | 搜 `🌏 天气查询[...]缺 cityCn`；工具会回 `【请补全参数】` 让它照抄用户原文重调一次（见复盘文档 9.1） |
| 天气回答没说是哪个城市 | 工具结果第二行 `【回答要求】` 要求模型在回答开头写全「省 市 + 地名」（见复盘文档 9.3），搜 `📥 [LLM响应` 里的正文核对 |
| 模型只说「我先查一下…」就没下文 | 搜 `🔀 ... 同时返回了正文与工具调用`；现在按工具优先执行，不再静默丢弃工具调用 |
| 工具结果被截断 | 搜 `✂️ 工具结果 N字 超过上限`；需要更多数据就调大 `llm.tool.max-result-chars`（或改工具只返回必要字段） |
| 用户看到「这次没能查出确定结果」 | 搜 `🛑 ... 走统一降级出口` 与 `❌ 异常记录`；这是唯一的不可收敛出口，原因写在括号里 |
| HTTP 工具说「访问不通」但手动 curl 正常 | 搜 `🚫 httpGet 被安全策略拦下`：多半是内网/黑名单，见 `llm.http-tool.*`（docs/changelog/HTTP_TOOL_AND_BLOG_AGENT.md） |
| 写类工具（httpRequest）结果像旧的 | 确认注解上有 `cacheable=false`；日志 `✅ 注册工具: httpRequest (... cache=false)` |
| Agent 回答不像配置里写的人设 | 搜 `📝 Agent[x] 人设来自配置`；显示「使用默认文案」就是 `system-prompt` 这个 key 没写对 |
| 写博客/写文章没命中 blogAgent | 搜 `🧭 意图识别没按 JSON 格式回答` 与 `🎯 意图:`；先看 `📥 [LLM响应` 里路由模型是不是把文章自己写了（docs/troubleshooting/TROUBLESHOOTING_INTENT_ROUTER_JSON.md）；调用方明确场景时直接给 `/ai/chat` 传 `agent=blogAgent` |
| 路由模型答题而不是分类 | routerAgent 的 `temperature` 必须 ≤0.1、`max_tokens` 给几百就够；确认 `llm.router.format-retry=true` |

---

## 6. 本次已知遗留

1. `application-dev.yml` 里目前写着真实的 TiDB / Redis / 模型 API Key 默认值（属于改造前既有内容），
   建议挪到 `.env`（`.gitignore` 已排除 `.env`），代码里用 `${LLM_API_KEY}` 之类占位符读取。
2. `app/src/main/resources/application-dev.yml`、`Tools.java` 等仍是未提交的本地改动，
   本次只提交了 Agent 提示词 / 缓存 / 日志 / 技能预算相关文件，避免把无关 WIP 与密钥带进仓库。
3. ~~`llmai-agent/.../ai/dto/RouteList.java` 已是无引用死代码~~ —— 已于 2026-09-16 删除。
