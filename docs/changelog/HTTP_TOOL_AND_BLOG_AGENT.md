# HTTP 工具（functionCall）优化 与 博客 Agent（纯配置新增）

> 时间：2026-09-16
> 影响模块：`llmai-annotation`（`@AgentTool` 新增 `cacheable`）、`llmai-agent`（HTTP 工具、函数缓存、Agent 引导）、`app`（`application.yml`）
> 相关代码：`ai/tool/OkHttpTool.java`、`ai/tool/HttpUrlGuard.java`、`ai/config/HttpToolProperties.java`、
> `ai/config/AgentBootstrap.java`、`ai/tool/ToolCallCache.java`

---

## 1. 需求一：优化 OkHttpTool 这个 functionCall

### 1.1 改造前的问题（逐条对应现成风险）

| # | 现象 / 隐患 | 原因 | 处理 |
|---|---|---|---|
| 1 | 模型可以让服务端请求 `http://127.0.0.1:8081/api/admin/sql`、`http://169.254.169.254/`（云主机凭据）—— **SSRF** | 只校验了 url 非空，没有任何地址边界 | 新增 `HttpUrlGuard`：协议白名单 + 域名黑白名单 + 默认禁回环/内网/链路本地/任意地址；重定向逐跳再查一遍 |
| 2 | 一次提问里 `httpPostJson` 的结果被复用 → 模型以为「又写成功了一次」 | functionCall 结果缓存按 (工具名+参数) 无差别缓存 | `@AgentTool` 新增 `cacheable`（默认 true），`httpRequest` 标 `false`；缓存侧统一判定 |
| 3 | 超时/被拦的结果缓存 5 分钟，服务恢复了模型还在说「打不通」 | 缓存只认 `工具执行失败` 前缀，工具自己返回的错误文案不在名单里 | `llm.tool-cache.exclude-result-prefixes`（默认含 `【请求失败】/【已拦截】/【参数不合法】/【工具未启用】`） |
| 4 | `headers={"page":1}` 或 `queryParams={"page":1}` 直接 500：`ClassCastException` | 反射只按类型擦除塞进 `Map<String,String>`，取 value 时才强转 | 入参改成 `Map<String,Object>`，值统一 `String.valueOf`；数组值展开成多个同名参数（有回归用例） |
| 5 | `httpRequest(method=GET, body=…)` / `method=POST` 不带 body → OkHttp 抛 `IllegalArgumentException`，模型只看到「工具执行失败」 | 没按 HTTP 语义校验方法/请求体 | 先校验再发：GET/HEAD 带体直接回「请把参数放 queryParams」；POST/PUT/PATCH 缺体补空体 |
| 6 | 抓一个网页就把几十万字符读进内存（再被 `llm.tool.max-result-chars` 截断，但内存已经花掉了） | 直接 `body.string()` | `max-response-bytes` 边读边停 + `max-response-chars` 截断，并告诉模型「后面没了」 |
| 7 | 图片/文件响应被当字符串读出乱码回喂 | 不看 content-type | 只有 `text-content-types` 前缀命中才回正文，其余只回类型与字节数 |
| 8 | 跟随重定向可能从公网跳进内网 | `followRedirects(true)` 由 OkHttp 内部完成，无从校验 | 关掉自动跟随，自己逐跳处理：每跳重新过闸门、受 `max-redirects` 限制、301/302/303 的 POST 降级成 GET |
| 9 | 模型能传 `Host:`、`Content-Length:` 等头干扰请求 | 头不筛选 | `blocked-headers` 黑名单直接丢弃并告警 |
| 10 | 日志里看不到工具到底发了什么、耗时多久 | 全类零日志（违反项目规范第 4 条） | 就绪 / 发出 / 拦截 / 失败 / 成功都有日志；`Authorization`、`Cookie`、`*-api-key` 头脱敏；URL 只写到路径（query 常带 key） |
| 11 | 四个 function（GET / POST JSON / POST 表单 / 通用）描述与 schema 高度重叠 | 重复注册 | 收敛成 **两个**：`httpGet`（只读、可缓存）+ `httpRequest`（任意方法、不缓存）。`httpPostJson`/`httpPostForm` 的入参变成 `httpRequest` 的 `body` / `formParams` |

### 1.2 收敛后的两个 function

| 工具 | 入参 | 绑定 Agent | 缓存 | 语义 |
|---|---|---|---|---|
| `httpGet` | `url`、`queryParams?`、`headers?` | `systemAgent`、`blogAgent` | 可缓存 | 只读，任何情况下不改变服务端状态 |
| `httpRequest` | `url`、`method`、`body?` \| `formParams?`、`queryParams?`、`headers?` | 仅 `systemAgent` | **不缓存** | 有真实副作用，描述里要求「调用前先跟用户确认、失败不要换参数硬试」 |

> 为什么让 `blogAgent` 也拿 `httpGet`：写技术博客要查版本/官方文档；但绝不把 `httpRequest`
> 给写作 Agent —— 它没有写数据的职责。

### 1.3 回喂给大模型的文案（模型只看这段，必须自带下一步）

```text
【HTTP 200】GET https://api.example.com/v1/articles…（参数已省略）（经过 1 次重定向）
content-type: application/json; charset=utf-8｜用时 132ms
—— 响应正文 ——
{"ok":true,...}
```

失败/拦截统一以固定前缀开头（这些前缀同时也是「不进缓存」的判据）：

* `【参数不合法】…` —— 缺 url、方法不支持、GET 带体、body/formParams 同时给、请求体超限；
* `【已拦截】…` —— 协议/黑白名单/内网地址，或重定向下一跳命中规则；
* `【请求失败】网络超时…（用时 Nms）。请不要再用同样的参数重试…`；
* `【工具未启用】…` —— `llm.http-tool.enabled=false`。

### 1.4 配置项 `llm.http-tool.*`

| 键 | 默认 | 作用 |
|---|---|---|
| `enabled` | true | 关掉后两个工具仍在（不省 prompt），但拒绝发任何请求 |
| `connect-timeout-seconds` / `read-timeout-seconds` / `write-timeout-seconds` / `call-timeout-seconds` | 10 / 15 / 15 / 30 | 单次连接、读、写与整体超时（0=不限） |
| `max-response-chars` | 4000 | 回喂给模型的正文上限，**必须 ≤ `llm.tool.max-result-chars`（6000）** |
| `max-response-bytes` | 2000000 | 最多读多少字节，超出立即停止读取 |
| `max-request-chars` | 8000 | 请求体上限，防模型吐超长 body |
| `allow-private-network` | false | 回环/内网/链路本地地址是否放行；只有 dev 明确要调本机接口时才开 |
| `allowed-schemes` | http, https | 协议白名单（顺带挡掉 `file://` 等） |
| `allow-hosts` / `deny-hosts` | [] / [169.254.169.254, metadata.google.internal] | 域名黑/白名单；`example.com` 同时命中其子域名，也支持尾部 `*` |
| `text-content-types` | text/, application/json, application/xml, application/javascript, … | 只有这些前缀的 content-type 才回正文 |
| `blocked-headers` | host, content-length, connection, transfer-encoding, upgrade, … | 模型传了也直接丢弃 |
| `user-agent` | llmai-agent-http-tool/1.0 | 默认 UA，方便对端排查 |
| `follow-redirects` / `max-redirects` | true / 5 | 是否逐跳跟随、最多几跳 |

配置位置：公共安全默认值在 `app/src/main/resources/application.yml`；dev 想放开内网时在
`application-dev.yml` 里单独写 `llm.http-tool.allow-private-network: true`（已留注释模板）。

### 1.5 已知边界（不是缺陷，是取舍）

1. **DNS rebinding**：闸门先解析校验、OkHttp 再解析连接，两者之间存在理论时间窗。
   需要更强隔离时用 `allow-hosts` 白名单只放行可信域名，或把出网收敛到网关侧。
2. `enabled=false` 不回收 schema（工具仍占少量 prompt）——换来的是「开关只影响行为，不影响注册链路」。
3. 不做 gzip 之外的内容抽取：抓 HTML 会带标签回喂，需要干净正文请在 URL 侧用返回 JSON 的接口。
4. 大文件下载类响应只回类型与字节数，不落盘、不给前端（需要下载请走 `llmai-file`）。

---

## 2. 需求二：新增博客 Agent（只改配置文件）

### 2.1 之前为什么「只配不行」

`AgentBootstrap` 对配置创建的 Agent 写死了人设：

```java
.systemPrompt("你是" + desc + "，请简洁准确地回答用户问题")
```

`desc` 里塞规则会带来两个老问题：路由提示词被污染（已经在 9-15 那轮修掉），
以及写作类 Agent 需要的工作流/输出格式根本没地方写。

### 2.2 现在怎么做

1. `AgentConfigProperties.AgentInstance` 新增 `system-prompt`；
2. `AgentBootstrap.resolveSystemPrompt()`：**配了就用配置原文**（只裁首尾空白），
   没配才退回旧文案，日志里会写明来源：

```text
📝 Agent[blogAgent] 人设来自配置 llm.agents.blogAgent.system-prompt（1210字）
```

3. `application.yml` 里新增 `llm.agents.blogAgent`：`desc` / `route-example` /
   `temperature` / `max-tokens` / `memory-enabled` / `tools` / `system-prompt`（完整中文提示词）。
   **没写一行 Java 代码新增 Agent**，换风格只改这一段提示词即可。

### 2.3 提示词写了什么（结构）

| 小节 | 约束要点 |
|---|---|
| 角色 | 只负责把想法/素材变成能直接发布的博客文章 |
| 你能做的事 | 选题与候选标题、大纲、正文（技术/经验/复盘/教程/观点）、改写润色、摘要+标签+栏目 |
| 工作流程 | 信息够就开工；不够时一次问完（≤3 个问题）并给默认假设（读者/平台/字数默认 1500~2500）；需要版本/数据先用 `httpGet` 查一手资料 |
| 正文硬要求 | Markdown、小标题从 `##` 开始、开头 2~3 句直说「讲什么/能拿走什么」、禁「在当今…时代」、单段 ≤5 行、每 300~500 字一个小标题、代码块必须标语言、事实与数字只能来自素材或工具结果、缺料写「（待补充：xxx）」并在文末汇总、结尾「小结+下一步」、全文中文、不出现「作为一个 AI」 |
| 输出格式 | 不用 ```markdown 包裹整篇；固定顺序：候选标题 → 正文 → 摘要 → 标签与分类 → 待补充清单；最后一行给字数与引导语 |
| 边界 | 只要标题/大纲时不顺手扩写；不写侵权/隐私/未公开信息；工具报错就说没查到，不编造 |

### 2.4 为什么这些配置写在 `application.yml` 而不是 profile 文件

* 提示词、路由示例、温度这类内容与环境无关，dev / prod 应当完全一致；
* `base-url` / `api-key` / `model` 仍然只在 profile 文件里（不入库、不重复）；
  blogAgent 没写这三项 ⇒ 自动继承全局 `llm.base-url` / `llm.api-key` / `llm.default-model`
  （见 `DefaultModelRouter.selectFromLegacyAgent`）。想给博客单独换模型，
  在 profile 文件里加 `llm.agents.blogAgent.model: xxx` 即可，Spring 会按 key 与公共配置合并。
* 注意 yml 是**跨文件按 key 合并 map**：`application.yml` 里的 `blogAgent` 不会覆盖
  profile 文件里的 `chatAgent / systemAgent / routerAgent / financeAgent`（`AgentConfigBootstrapTest`
  专门锁住这条，防止有人误以为「profile 会整块覆盖」）。

### 2.5 怎么验证

```bash
mvn -o -pl llmai-agent -am test -Dtest='OkHttpToolTest,HttpUrlGuardTest,ToolCallCacheTest,AgentBootstrapTest' -Dsurefire.failIfNoSpecifiedTests=false
mvn -o -pl app -am test -Dtest=AgentConfigBootstrapTest -Dsurefire.failIfNoSpecifiedTests=false
mvn -o test          # 全量：llmai-agent 260 例 / app 67 例，BUILD SUCCESS
```

启动日志自检（缺任何一行就是配置没生效）：

```text
🌐 HTTP 工具就绪: 开关=true 超时=10s/15s/30s 正文上限=4000字/2000000B 私网=禁止 …
✅ 注册工具: httpGet (sync=false, executor=BACKEND, cache=true)
✅ 注册工具: httpRequest (sync=false, executor=BACKEND, cache=false)
📝 Agent[blogAgent] 人设来自配置 llm.agents.blogAgent.system-prompt（1210字）
✅ 注册 Agent: Agent{name='blogAgent', …, tools=[httpGet]}
```

端到端（自动路由）：`POST /ai/chat`，`description=帮我写一篇讲清 Spring Boot 3 配置迁移的博客，读者是初级 Java 开发`
→ 日志里应出现 `🎯 意图: … → 目标Agent: blogAgent`，回答是 Markdown 成稿（含候选标题/摘要/标签）。

端到端（推荐，直连）：`POST /ai/chat` 再加一个表单字段 `agent=blogAgent`
→ 日志 `📌 指定 Agent 直连: blogAgent（跳过意图识别）`，本轮只花一次大模型调用。
意图识别这条路在 2026-09-16 出过一次「路由模型自己把博客写了、整轮降级到 chatAgent」的事故，
复盘与加固见 [TROUBLESHOOTING_INTENT_ROUTER_JSON.md](../troubleshooting/TROUBLESHOOTING_INTENT_ROUTER_JSON.md)。

## 3. 排障速查（新增行）

| 现象 | 先查什么 |
|---|---|
| 模型说「访问不通」但你手动 curl 正常 | 搜 `🚫` —— 命中内网/黑名单；本机地址要在 dev 显式开 `llm.http-tool.allow-private-network` |
| 写接口「调用了但没生效」 | 确认调的是 `httpRequest` 且工具日志没有 `🚫/【参数不合法】`；若看到 `♻️ [缓存命中]` 说明该工具没标 `cacheable=false` |
| 正文像旧的 | `llm.tool-cache.ttl-seconds`，或把工具名加进 `exclude-tools` |
| 抓网页后回答变差 | 正文被 `max-response-chars` 截断（日志 `✂️`）；优先改用返回 JSON 的接口 |
| Agent 回答不像配置里写的人设 | 看启动日志 `📝 Agent[x] 人设来自配置…`；出现「使用默认文案」说明 key 写错（yml 是 `system-prompt`） |
| 新配的 Agent 路由不到 | `desc` 第一句必须是「能做什么」（`|` 之后的规则不进路由 prompt），并给一条 `route-example` |

## 4. 预防措施（写进后续自查清单）

1. **新增任何「会打外部世界」的工具时**，必须先回答三问：能不能缓存？能访问哪些地址？
   返回体最大多少？—— 分别对应 `cacheable`、`HttpUrlGuard`、`max-response-chars`。
2. 工具返回文本必须自带「下一步指令」，否则模型只能猜（天气空转 6 轮的根因就是没出口）。
3. 改 `@AgentTool` 属性时同步改 `AgentToolAnnotationProcessor` + `ToolDefinition` + 一条注册链路测试。
4. 配置化能力（`system-prompt` 这种）必须有一个「跑真实 Spring 容器」的测试锁住，
   单测里 `new AgentConfigProperties()` 证明不了 yml 能读出来。
