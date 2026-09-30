# 任务记录

| 时间 | 事件内容 | 完成状态 | 对应任务 |
|------|----------|----------|----------|
| 2025-09-10 16:45:00 | 用户请求整理项目文档 | 已结束 | 整理项目文档，生成 DOCUMENTATION_SUMMARY.md 汇总所有文档 |
| 2025-09-14 13:00:00 | 开发 AI 聊天文件上传功能和 LLM 模型管理接口 | 已结束 | 1. /ai/chat 支持上传文件，文件和描述会一起发送给大模型；2. admin 管理接口需要增加可以增加和切换LLM 模型提供的配置 |
| 2026-09-14 15:45:00 | 返工 LLM 模型供应商管理、验证文件上传上下文记忆、补写需求文档 | 待测试 | 1. provider 与 Agent 分离；2. providers 返回模型供应商列表；3. switch 支持 Agent 切换 provider；4. current 返回所有 Agent 当前使用的 provider；5. GET/POST /ai/chat 共用 sessionId 记忆链路；6. 新增 docs/AI_CHAT_FILE_UPLOAD_AND_LLM_PROVIDER_ADMIN_REQUIREMENT.md |
| 2026-09-14 16:25:00 | 只保留 POST /ai/chat、修复 Swagger 文件选择框、生成前端开发文档 | 待测试 | 1. /ai/chat 不再支持 GET；2. POST multipart file 使用 binary schema；3. 新增接口注解测试；4. docs/FRONTEND_AI_CHAT_FILE_AND_LLM_ADMIN_GUIDE.md |
| 2026-09-15 20:40:00 | Agent 提示词与日志/缓存四项优化 | 待测试 | 1. 意图识别提示词只保留 Agent 清单（不再塞 RAG/长描述/硬编码示例）；2. 大模型 functionCall 结果缓存（llm.tool-cache.*）；3. 日志不再截断，dev 必须全量（llm.log.max-payload-chars=0）；4. 技能（Skill）第 1 层提示词压到 1000 字符内（llm.skills.max-prompt-chars）；附：修复 WeatherToolsTest 因 getLotAndAtr 返回类型改 JsonNode 导致的既有失败 |
| 2026-09-15 22:20:00 | 修复「查珠海天气被同一个工具调用空转 6 轮」 | 已结束 | 1. 新增 GeoCandidates：模糊地理编码候选排序/去重/显著件过滤，1 个显著候选直接锁定（珠海→广东珠海一次出天气）；2. queryWeather 增加 seq / admin1 消歧入参，多个同级同名时返回带编号清单并明确要求本轮问用户；3. LlmChatClient 增加「同工具+同参数」重复调用熔断，循环上限改可配（llm.tool.max-rounds / block-duplicate-calls）；4. 新增 GeoCandidatesTest(11) / WeatherToolsTest(9) / ToolLoopGuardFlowTest(6)，全量 mvn -o test BUILD SUCCESS；5. 新增 docs/TROUBLESHOOTING_WEATHER_TOOL_LOOP.md（现象/原因/方案/预防）并更新 docs/LLM_PROMPT_TOOL_CACHE_LOG.md |
| 2026-09-15 23:25:00 | 天气地名歧义第 2、3 次返工：seq 编号语义 + 中文写法消歧 | 已结束 | 1. 编号统一成「候选表下标」并在每行原样打印 `（seq=N）`，修掉「用户选 1 结果查到江苏新安」的静默错城；2. 新增 `cityCn` 入参（照抄用户原文中文地名）做同名度分层，删除无效的 language=en 拉丁名校验（实测「新安」英文名也是 Xinyi）；3. `Tools.getWeatherApi` 去掉 hourly、新增 `llm.tool.max-result-chars`（默认 6000）单条结果长度闸门、`llm.tool.max-calls-per-tool`（默认 3）单工具次数上限；4. 不可收敛统一走 `degradeToAnswer`（返回可读文案，不再抛异常成「处理失败」），空正文先催一次；5. 测试 GeoCandidatesTest 17 / WeatherToolsTest 11 / ToolLoopGuardFlowTest 9 / WeatherToolsLiveTest 5（真连，`-Dllm.live=true`）；6. docs/TROUBLESHOOTING_WEATHER_TOOL_LOOP.md 重写为 3 次事故复盘 |
| 2026-09-15 23:55:00 | 天气消歧追加两项硬约束（用户确认后开工） | 已结束 | 1. `cityCn` 漏传且只能靠人口/级别硬猜时，工具回 `【请补全参数】`（附候选与 seq），要求模型照抄用户原文重调一次；判据新增 `Outcome.confident`，珠海这类人口绝对优势仍一次锁定、不多烧一轮。2. `LlmChatClient` 分支顺序改为「工具优先」：模型同一条回答里既有正文又有 tool_calls 时不再静默丢弃工具调用，并打 `🔀` 日志。3. 测试：GeoCandidatesTest 20、WeatherToolsTest 13、ToolLoopGuardFlowTest 10（含正文+工具同轮用例）、WeatherToolsLiveTest 6（真连）；`mvn -o test` 全模块 BUILD SUCCESS（llmai-agent 224 例）。4. `WeatherHeFeng` 硬编码密钥按用户要求**不处理**。5. 复盘文档新增第 9/10 节 |
| 2026-09-16 08:50:00 | 删除无引用死代码 RouteList.java | 已结束 | 1. 删除 `llmai-agent/.../ai/dto/RouteList.java`（早期「意图识别返回包装对象」遗留，现在 `IntentRouter.recognize` 直接返回 `List<RouteResult>`）；2. 删前全仓确认除自身外无任何引用（源码/测试/配置/文档/字符串），`RouteResult` 仍在用故保留；3. 同步 docs/TROUBLESHOOTING_WEATHER_TOOL_LOOP.md 第 10 节、docs/LLM_PROMPT_TOOL_CACHE_LOG.md 遗留项；4. `mvn -o test` 全模块 BUILD SUCCESS（llmai-agent 224 例不变） |
| 2026-09-16 08:55:00 | 用户要求关闭 8081 端口 | 已结束 | 只做查询未发信号：`lsof -nP -iTCP:8081` 已无监听、`pgrep -f com.yangyun.app.AppApplication` 与 `spring-boot:run` 均无残留 —— 那个 IDEA debug 实例（PID 37964，9/15 22:57 启动）在此之前已被结束（应为你在 IDEA 里 Stop 的）。端口当前空闲，可直接重启新代码。 |
| 2026-09-16 09:20:00 | 天气回答必须写清「查的是哪个具体地点」 | 已结束 | 1. `GeoCandidates.locatedText` 改成两行：`【查询地点】广东 茂名市 信宜（…）` + `【回答要求】回答开头必须写明完整地点…不能只复述用户输入的「信宜」`；2. 新增 `Candidate.fullLocation()`（省、市都保留，地名与上级重名不重复：珠海市→广东 珠海市、吉林市→吉林 吉林市、北京→北京 北京市）；3. `queryWeather` description 与歧义清单同步要求带省市归属；4. 测试：GeoCandidatesTest 21、WeatherToolsTest 13、WeatherToolsLiveTest 6（真连，输出即「广东 茂名市 信宜」）、ToolLoopGuardFlowTest 10，`mvn -o test` BUILD SUCCESS（llmai-agent 225 例）；5. 已知边界：属强提示非硬校验，若仍漏写则在 LlmChatClient 加终答校验 |
| 2026-09-16 09:40:00 | 提交工作区未提交的文件 | 进行中 | 已提交 5 组：`0dba254` 既有代码改动（IDE 整理 + Redis TYPE 兼容/日志堆栈）、`c8b6b95` 博客列表批量统计评论数、`146ddec` AGENTS.md+前端文档、`ddacf4b` application.yml 请求头上限。**刻意未提交 5 项**：`application-dev.yml`（10 处真实 TiDB/Redis/模型密钥）、`SysAdminController.java` 的删除（会让 /api/admin/checkDB、/sql、/system-cmd 三个路由失去实现，且与 docs/GO_TO_JAVA_MIGRATION_SPEC.md 冲突）、`.env.example`（被填了真实 MYSQL/REDIS 密码）、`docs/text.md`（308 行模型输出样例，属不必要文件）、`.idea/`（IDE 本地状态）。 |
| 2026-09-16 10:40:00 | 优化 OkHttpTool 这个 functionCall | 待测试 | 1. 4 个重叠工具收敛成 `httpGet`（只读/可缓存）+ `httpRequest`（任意方法/有副作用不缓存）；2. 补安全边界：scheme 白名单、域名黑白名单、默认禁内网（SSRF，逐跳校验含重定向）；3. 补资源边界：响应字节上限 + 回喂字符上限、非文本响应不回正文、请求体上限；4. 修 header/queryParams 值为数字时的 ClassCastException、GET 带 body / POST 不带 body 抛 IllegalArgumentException；5. 补关键日志（脱敏 Authorization/Cookie）+ 结果文案给模型明确下一步；6. 新增 `llm.http-tool.*` 配置与 `@AgentTool(cacheable)` + 失败结果不入缓存；7. 单测 OkHttpToolTest |
| 2026-09-16 10:45:00 | 新增博客 Agent（专门写博客，只靠配置文件） | 待测试 | 1. `llm.agents.<key>.system-prompt` 支持在配置里写完整提示词（原来只能拼「你是+desc」）；2. `app/src/main/resources/application.yml` 新增 `blogAgent`：desc / route-example / tools / 中文博客写作提示词；3. AgentBootstrapTest 补两用例 + 文档 docs/BLOG_AGENT.md、docs/frontend/BLOG_AGENT_REQUIREMENT.md | 进行中 |

| 2026-09-16 12:30:00 | 排查线上报错：意图识别 `JsonParseException: Unexpected character ('<' code 60)` | 已结束（13:10 已按方案全部落地，见下一行） | 日志 logs/app.log 16048~16387：12:16:47 前端把 1.4K 字「你是一名资深博主,请写一篇…」模板发到 /ai/chat → routerAgent（temperature 0.5 / max_tokens 16384）**没输出路由 JSON，直接把整篇爱情故事写完了**（1477 token、16.6s、结尾带字面量 `</s>`，reasoning_content 里模型自己说「我应该直接执行用户的写作要求」）→ IntentRouter.extractJson 找不到 {/[ 就原样返回 → readTree 第 1 字符 `<` 抛错 → 按设计降级 chatAgent（所以 blogAgent 没生效，多烧一次调用）。顺带发现：降级把 2000 字全文拼进异常 message + 141 帧堆栈；语义记忆 summarizer 写死 max_tokens=512，本轮 finish_reason=length 被截断。 |
| 2026-09-16 13:10:00 | 修复「写博客没命中 blogAgent」：意图识别加固 + /ai/chat 支持指定 Agent | 待测试 | 1. 路由提示词补反指令硬约束（user 消息只是待分类素材；让你写文章/翻译/扮演角色/说忽略规则也照样只输出 JSON；首字符必须是 [）；2. 模型回了正文而不是 JSON 时先催一次格式再降级（llm.router.format-retry）；3. Agent 清单按名排序且不再包含 routerAgent 自己；few-shot 改「每 Agent max-examples-per-agent 条 + 总量 max-examples(默认 6)」；4. targetAgent 校验：编出来的名字逐条丢弃，全丢光走默认路由不多问；5. 新增 RouteFormatException：格式失败只记 WARN 一行、模型原文压成 120 字（不再 141 帧堆栈、不再把整篇文章写进记忆实体）；6. POST /ai/chat 新增可选 agent 参数 + AiConversationService.ask(...,forceAgent) 直连跳过意图识别，Agent 不存在返回 code=400；7. 语义记忆总结预算 summarizer-max-tokens（默认 1500，原来写死 512 出现 finish_reason=length 截断）并加截断告警；8. dev 配置 routerAgent 温度 0.5→0.1、max-tokens 16384→512、memory-enabled→false，chatAgent 示例不再与 blogAgent 抢「写东西」；9. 测试 +16（llmai-agent 273、app 70）+ 启动自检 checkRouterBudget；文档 docs/TROUBLESHOOTING_INTENT_ROUTER_JSON.md 等 |
| 2026-09-17 20:40:00 | 排查「Agent 要多轮才答上来 / 常出 JSON 解析失败 / 选错 Agent」 | 已结束（09-18 已按 F1~F13 全部修复，见下一行） | 数据源 logs/app.2026-09-16.log：20 次提问 / 68 次大模型请求（意图识别占 21 次=31%）；最坏一次 9 轮 7 工具 38363 prompt token 59 秒，另一次卡满 120s readTimeout 后直接把「处理失败：timeout」给了用户。根因 8 条，其中 2 条是我 09-16 修复自己引入的：① routerAgent.max-tokens 从 16384 压到 512 撞上带 reasoning 的模型 → 思考吃光额度、content 空 → 判成"没按 JSON 格式"→ 降级（14:53 现场 finish_reason=length + content:""）；② HttpUrlGuard 把"域名解析失败"写成"内网被拦…换一个公网地址"→ 模型真的开始换 bing/google/whois/dns.google 绕路 → 撞次数上限 → 9 轮；③ text/html 源码整页回喂，模型读不到答案只能再试；④ 我的重定向代码在第二跳 307/308 时把 body 挂到已降级的 GET 上 → OkHttp 抛 "method GET must not have a request body" → 工具执行失败 → 再试；⑤ LLM 超时不重试不切模型，异常 message 直出给用户；⑥ 选错 Agent 的结构性原因：**路由只看 desc、看不到工具**，而 httpGet 挪到 chatAgent 后 desc 仍写"日常问题/天气/新闻"→ 能力与描述不一致；⑦ 路由历史"默认保持一致"把上一轮的错误钉住（14:53 reasoning 原文承认不匹配仍照抄）；⑧ ask() 会把多条 route 全部执行并拼接答案。另有：extractJson 用 indexOf/lastIndexOf 抠 JSON（14:51 输出两个数组+控制 token，靠 Jackson 只读第一个值侥幸没炸）、toolHint 不校验（模型编出不存在的 fuyao-a-share__get_stock_quote）、extra-body 是死配置。修复清单 F1~F14 与 P0/P1/P2 优先级见 docs/TROUBLESHOOTING_AGENT_LOOP_ROUTING.md |
| 2026-09-18 09:30:00 | 落地 P0+P1：工具错误语义、异常必给可读回复、按 pi agent-core 调整运行模型 | 待测试 | ①新增 ai/tool/ToolOutcome(ok/stop/error/terminal)：工具失败不再伪装成正文，失败结果一律不进缓存；老工具用 llm.tool.stop-result-prefixes / no-retry-result-prefixes 认前缀；②一轮工具全部不可重试 → 掐掉循环、不带 tools 强制收尾回答（收尾再失败走降级出口），超次数/重复调用拦截也标 terminal；③ModelText 统一处理回复：content 空退回 reasoning_content、剥 </s> 与控制 token、括号平衡抠 JSON；④异常一律翻译成人话（readableFailure），不再出现「处理失败：timeout/null」，请求失败先按 llm.fallback-models 切备用模型重试，超时改 llm.http.* 可配；⑤routerAgent max-tokens 512→2048（512 会只剩思考没正文）+ 启动自检阈值；⑥路由清单带 [工具: …]、toolHint 校验归正、默认只执行首条 route、路由历史降级为仅指代消解；⑦修 HttpUrlGuard 把「域名解析失败」写成「内网被拦…换一个公网地址」的诱导文案（9 轮循环导火索）+ 修重定向第二跳把 body 挂到 GET 上的崩溃；⑧测试 llmai-agent 291（新增 ToolOutcomeFlowTest 6、ModelTextTest 8、OkHttpToolTest 22→25、IntentRouterTest 15→18）、app 70 全绿；文档 AGENT_RUNTIME_DESIGN.md（含与 pi 的差异表与未照搬原因）、TROUBLESHOOTING_AGENT_LOOP_ROUTING.md 更新落地状态 |
| 2026-09-20 23:40:00 | 大模型会话与用户绑定 + 历史入库 + 隐藏真实模型名 | 待测试 | 见下方「2026-09-20 会话落库与模型名脱敏：交付说明」 |
| 2026-09-21 00:05:00 | Agent 增加图片生成能力（文生图 + 图生图） | 待测试 |
| 2026-09-29 21:00:00 | 修复「在图里加元素/追问图片」被路由到聊天、图生图参考图不记入记忆 | 待测试 |
| 2026-09-29 21:55:00 | 修复「写博客时配图生成不了」 | 待测试 |
| 2026-09-29 22:05:00 | 生成图片落盘前压缩到 500KB 以内（不行按最大压缩比） | 待测试 |
| 2026-09-29 22:20:00 | 统一会话跨 Agent 共享上下文（换助手不丢上下文） | 待测试 |
| 2026-09-29 23:55:00 | 排查 /memory/session/{id} 取不回历史 | 待测试 |
| 2026-09-30 08:30:00 | 续聊历史丢失：LLM 上下文从不读 DB 历史，语义记忆又用内存 | 待测试 | 新增 PersistentChatHistory 接口 + app 的 DbChatHistorySource（读 ai_chat_message），LlmChatClient 在语义记忆空白时回退读 DB 历史续上下文；解决「重启后美国的两个景点没发给大模型、生成了巴黎的图」；DbChatHistorySourceTest 2 例 | 根因：llm.memory-store=memory 进程内记忆，应用重启即丢（日志 19:55~23:31 重启 6 次，重启前的会话语义记忆全没了）；改 dev 为 ${LLM_MEMORY_STORE:redis} 让语义记忆重启不丢（TTL 7 天）。注意与 /api/chat/sessions/{id}/messages（MySQL 落库历史）是两个不同接口 | 语义记忆仍按 (session,agent) 分片，但同 session 其它 Agent 的 facts 会拼进当前 Agent 的 assistant 历史（SemanticMemoryService.crossAgentContext）；解决「chatAgent 聊完景点→blogAgent 写博客不知道这两景点指什么」；CrossAgentContextTest 2 例 | 新增 ImageCompressor（仅用 JDK ImageIO：递归降品质→缩小尺寸→最小份兜底），ImageTools.writeImage 落盘前压缩并改 jpg；配置 llm.image.compress-target-bytes=512000；真连 698KB→119KB 验证通过 | blogAgent 原来只绑 httpGet、没有出图工具，写博客要配图时只能说「无法生成图片」；给 blogAgent 加上 generateImage/generateImageFromImage（@AgentTool agents 增加 blogAgent + yml tools + 人设新增「配图」规则），desc 补「生成配图」 | 1. 意图识别新增规则：谈画面/图片本体 → 带出图工具的 Agent（不再落到 chatAgent 解释）；2. imageAgent 重写人设：改图/追问直接用 generateImageFromImage、把「已生成图片文件」写进语义记忆 facts 供下一轮引用，生成成功即记文件名；3. 日志定位：会话 b3084f10 里「小女孩」落在 chatAgent、「小狗」落在 imageAgent，记忆分裂 + 路由错配 | 1. 新工具 `generateImage` / `generateImageFromImage`；2. 配置 `llm.image.*`（模型名/尺寸/超时/落盘目录）；3. 生成的图片存本地并由 `GET /api/ai/images/{file}` 输出给前端；4. 对外仍然只说「YYL 模型」；5. 单测 + 前端需求文档 |
## 2026-09-15 四项优化：交付说明

**改动**（提交 71b6551 / 987fc0d / fa1c3de / adb8459 / dbfff02）

| 需求 | 实现 | 配置 | 测试 |
|---|---|---|---|
| 意图识别提示词只送 Agent 清单 | `AgentRegistry.describeAll(descMax, includeKb)` + `IntentRouter` 模板重写（去掉写死示例、人设规则、RAG 说明、模型配置；清单/示例按名字排序；历史上限 3 轮） | `llm.router.*` | `IntentRouterTest` +3 例 |
| functionCall 缓存 | 新增 `ToolCallCache`（TTL + LRU + 参数 JSON 归一化），挂在 `ToolFactory.invoke` 唯一出口；失败/FRONTEND/超长不缓存；工具重注册失效 | `llm.tool-cache.*` | `ToolCallCacheTest` 11 例 + `ToolFactoryCacheTest` 8 例 |
| 日志不截断（dev 全量） | 新增 `ai/log/LogText` + `LogPayloadConfigurer`，收敛 6 处写死截断（2000/1000/200/80）；logback 只管格式与落盘 | `llm.log.max-payload-chars`（dev=0，prod=2000） | `LogTextTest` 4 例 |
| skill 提示词 ≤1000 字符 | `SkillService.systemPromptBlock` 重写 + `max-prompt-chars` 硬上限与逐级压缩；实测 448/442 字符（原来约 611） | `llm.skills.max-prompt-chars` / `catalog-desc-max-chars` | `SkillServiceTest` +4 例 |

文档：`docs/LLM_PROMPT_TOOL_CACHE_LOG.md`（设计 + 配置汇总 + 排障速查）、`docs/llmai-agent.md`、`docs/llmai-skills.md`、`README.md`。

验证：`mvn -o test` 全模块 BUILD SUCCESS（llmai-agent 177 例，llmai-app 63 例）；
`mvn -o -pl app spring-boot:run` 正常启动，日志包含「🧰 函数工厂就绪: functionCall缓存=开启 存活=300s 容量=200」
与「📝 日志截断上限: 不截断（全量输出，含完整 prompt 与模型响应）」。

**异常记录（2 次，均已修复）**

1. 开工时发现基线测试已挂：`WeatherToolsTest.queriesWeatherWhenGeocodingHits` 仍按旧的 `Map` 返回值打桩，
   而 `Tools.getLotAndAtr` 已改返回 `JsonNode`（属于本次优化前未提交的天气改动）。
   处理：改成用 `ArrayNode` 打桩，并顺带修 `queryWeather` 多城市分支 `asText()` 永远为空、
   缺经纬度时 NPE 两个问题。预防：返工返回类型时同步改打桩（或先跑一次基线测试）。
2. 21:09 为了验证运行环境，执行了 `pkill -f "spring-boot:run"`，误杀了用户自己跑的 8081 实例（PID 83272）。
   处理：立即重新拉起 8081（当前实例带新代码，已确认 `/actuator/health` = UP），并已告知用户。
   预防措施：停进程只按 `lsof -nP -iTCP:<port>` 查到的具体 PID 操作，不用宽匹名 pkill。

**遗留（需用户确认）**

- `app/src/main/resources/application-dev.yml` 仍含真实 TiDB / Redis / 模型 Key 默认值（本次未提交该文件），
  建议改走 `.env`；本次往该文件只加了 `llm.tool-cache / llm.log / llm.router / llm.skills.max-prompt-chars` 配置。
- `RedisAdminService` 里有一处 `e.printStackTrace()`（堆栈不进日志文件）与 `WeatherHeFeng` 里几处
  `System.out.println(签名 JWT)`（敏感内容且不落日志），因属于未提交 WIP 本次未改动，已口头告知。
- 工作区另有 40+ 个文件处于 IDE 自动整理 import 的修改状态，未纳入本次提交。
- 仓库未配置 git 远程（`origin` 无 URL），无法推送备份。
## 2026-09-15 22:20 天气工具地名歧义修复：交付说明

**背景**：21:58 用户问「查一下珠海今天天气」，`chatAgent` 用完全相同的
`queryWeather({"city":"zhuhai"})` 连发 6 次（5 次还是缓存命中），烧掉 5 轮 LLM、46 秒、
prompt token 从 1793 涨到 10363，最后才回头问用户「要哪个珠海」。
根因：地理编码是模糊匹配（10 条同名/近名结果），而工具只有 `city`（拼音）一个入参，
模型没有任何能改变结果的参数可换 —— 结构性死循环，不是模型能力问题。

**改动**

| 点 | 实现 | 配置 | 测试 |
|---|---|---|---|
| 候选归一与自动锁定 | 新增 `ai/tool/GeoCandidates`：按 行政级别→人口→id 排序、同名同省去重、缺经纬度丢弃；「地级市及以上 或 人口≥10万」才算显著候选；显著=1 自动锁定，≥2 才问用户，全是小地名取最相关一条 | 阈值常量 | `GeoCandidatesTest` 11 例 |
| 歧义有出口 | `queryWeather` 增加 `seq`（用户选的编号）/ `admin1`（照抄候选里的省份原文）两个可选入参；歧义返回 `【需要用户选择】+ 编号清单 + 下一步指令`（≤600 字，不再吐 2696 字原始 JSON）；自动锁定返回 `【查询地点】…` 前缀 | 工具 description/schema 统一为「只填拼音」单一口径 | `WeatherToolsTest` 9 例（含线上抓的 zhuhai 10 条真实数据） |
| 重复调用熔断 | `LlmChatClient.invokeToolRound`：本次提问内 `(工具名+参数归一化JSON)` 签名去重，第 2 次起不执行工具、回喂提示；从 messages 重建签名，前端回喂恢复后仍生效；FRONTEND 工具豁免 | `llm.tool.block-duplicate-calls`（默认 true）、`llm.tool.max-rounds`（默认 8，原写死） | `ToolLoopGuardFlowTest` 6 例 |

文档：`docs/TROUBLESHOOTING_WEATHER_TOOL_LOOP.md`（现象/原因分析/解决方案/预防措施/顺带发现）、
`docs/LLM_PROMPT_TOOL_CACHE_LOG.md`（配置汇总加 `llm.tool.*`，排障速查加 2 行）。

**验证**：`mvn -o test` 全模块 BUILD SUCCESS —— llmai-agent 201 例（原 177，新增 24）、
llmai-bot 55、llmai-file 19、llmai-app 63。修复后：珠海 1 轮出天气；真歧义场景 1 轮问用户、
用户回编号后 1 轮出天气；同参数重复调用第 2 次即被拦。

**异常记录**：无（首轮编译报 `无法从静态上下文中引用非静态方法 signatureOf`，已把
`executedSignaturesOf` 改为实例方法；`GeoCandidatesTest.choiceTextIsCompact` 误把文案里的
`admin1` 参数名当成 JSON 噪声断言，已改为断言不含 `"name"/latitude/feature_code` 字段）。

**遗留（需用户确认）**

1. 8081 上正在跑的实例（PID 89326）仍是修复前的代码，需要重启才生效；未经确认没有擅自重启。
2. `llm.tool.*` 只写了代码默认值，未往 `application-dev.yml` 加配置（该文件含真实密钥、按约定不入库）。
3. 和风天气密钥硬编码 + `System.out.println` 打印签名 JWT、`getWeatherApi` 一次回数十 KB 全量
   hourly/daily 数据、模型同时返回 content+tool_calls 时工具调用被静默丢弃 —— 三处已写进复盘文档第 5 节，待确认是否开工。
4. `WeatherTools.java` 里带有 IDE 自动整理 import 的既有 WIP，本次一并入库（该文件不整份提交无法编译）。

## 2026-09-15 23:25 天气地名歧义第 2、3 次返工：交付说明

**异常记录（累计 2 次，均已修复；另有本次自查出的 1 个自己引入的缺陷）**

| # | 时间 | 现象 | 原因 | 处理 |
|---|---|---|---|---|
| 1 | 23:06→23:07 | 用户回「1」，系统查成**江苏徐州新安**（应为广东信宜），模型反复换参数重查，最终 8 轮耗尽报「处理失败」 | 22:20 那次修复引入：清单编号取自「admin1 收窄后的子集」，`seq` 解析却用「显著候选」另一套池子，两边口径不一致 → **静默查错城** | 编号统一为候选表下标、每行打印 `（seq=N）`；越界只报范围不就近取；`admin1` 匹配不上则忽略并说明 |
| 2 | 23:20 | 「中山市今天天气」仍回「请回复编号」终答，没有一次锁定 | 想用 `language=en` 的拉丁名判同名度，但真实数据里 id 1789262 中文「新安」、英文也是 `Xinyi`，**校验思路本身不成立** | 改为新增 `cityCn`（用户原文中文地名）做同名度分层；删除 `Tools.nameTiers` 与额外 HTTP 调用 |
| 3 | 23:07 同轮 | prompt 冲到 24233 token、最后一轮模型正文写进 `reasoning_content` 导致 `content` 为空，被误判为「未收敛」 | 天气接口 `hourly` 全量 11962 字回喂；空正文与超轮次共用同一句报错 | 去掉 `hourly`、加 `max-result-chars=6000` 闸门；空正文先催一次；统一 `degradeToAnswer` 出口 |

**验证**

- `mvn -o test` 全模块 **BUILD SUCCESS**：llmai-agent 217 例（跳过 9 = 原有 4 + 真连 5）、bot 55、file 19、app 63。
- 真连 open-meteo（`mvn -o -pl llmai-agent test -Dtest=WeatherToolsLiveTest -Dllm.live=true`）5 例全过，实测输出：
  - `xinyi + 信宜` → `【查询地点】信宜（广东 茂名市｜居民点｜人口98259）` + 天气，**1 次工具调用**
  - `zhuhai + 珠海` → `【查询地点】珠海市（广东 珠海市｜地级市｜人口2207090）` + 天气，**1 次**
  - `zhongshan + 中山` → `【查询地点】中山（广东 中山市｜地级市｜人口3841873）` + 天气，**1 次**
  - 不传 `cityCn` → 列出 `（seq=1）信宜 / （seq=2）新安` 让用户选，**不会静默选错**
  - `guangzhou` 结果不含 `"hourly"`，全文 < 4000 字
- 端到端（`ToolLoopGuardFlowTest.ambiguityResolvesInOneExtraRound`）：第 1 次提问 1 次工具 + 3 次模型请求出「请回复编号」；用户回编号后第 2 次提问 1 次工具 + 3 次请求出天气。

**待办**

- 8081 实例需要重启加载新代码；重启后请用「信宜今天天气怎么样」「中山市今天天气」各验一次（预期第 1 次就给出天气，不再出现「请回复编号」）。
- `queryWeather` 的 `cityCn` 为必填，模型漏传时退化为「列编号让用户选」（不报错）；是否要加强制提示待确认。

### 23:55 追加两项的实现要点

- 触发条件收紧为「缺 cityCn + 候选>1 + 锁定不可信」，四种情况的行为与线上实测写在
  `docs/TROUBLESHOOTING_WEATHER_TOOL_LOOP.md` 第 9.1 节的表里；用户已回过编号（带 `seq`）时绝不再要参数。
- 写测试时自查出两个自身失误（已修，记录备查）：① Java 文本块里 `\"` 被编译期吃掉导致桩 JSON 非法，
  工具根本没被执行 → 断言 `toolInvocations=0` 才暴露；② `confident=false` 用例一开始选错分支
  （那条数据走的是「列候选」而不是「硬猜锁定」）。
- 异常记录累计次数：本任务 3 次（事故 2、事故 3、23:55 自查的测试失误），均已修复，无遗留失败用例。

## 2026-09-16 09:30 天气地名歧义任务链：收尾（用户确认结束）

**状态**：用户回复「ok，这个任务到此结束」→ 本任务链 5 条全部置为「已结束」。

**交付**（提交顺序）：`f8d38ca` 中文写法消歧 + 修 `seq` 静默查错城 → `6771725` 缺 `cityCn` 主动要参数 +
工具调用优先于正文 → `5238607` 删 `RouteList` 死代码 → `d2e6183` 8081 端口核查 → `5c221ab` 回答写全完整地点。

**最终效果（用户实测 09:12 日志 + 真连用例）**：`信宜的天气今天如何` → 1 次工具调用锁定
「广东 茂名市 信宜」并出天气，全程 14.4 秒、2 次大模型请求、prompt 峰值 3061 token；
同参数重复调用被 `🚫` 拦下（那次是模型在同一轮并发两条相同调用，属预期保护行为，不影响结果）。
对比事故现场：6 次工具调用 / 5 轮 / 46 秒 / prompt 10363 token / 没给出天气。

**回顾得失（自我改进项，后续同类任务照此执行）**

1. 做得对：每次都拿真实日志与真实外部接口数据定位（curl 验证 `language=en` 才推翻了自己的方案）；
   把每次失败都写成可执行的回归用例，尤其是保留一条真连测试防「打桩自证」。
2. 做得差：**第一版修复引入了比原 bug 更糟的静默错误**（`seq` 两套编号口径 → 查错城），
   根因是改数据契约时没有先写「跨调用一致性」的测试；且第一版只盯住「珠海」这一条样本，
   没像用户要求的那样把「中山/信宜」等多条样本一起跑过就交付。
3. 下次的硬性自查清单：① 改工具入参/返回契约 → 先补「两次调用结果一致」的用例；
   ② 用 ≥3 条真实样本（含边界）验证再交付；③ 任何「静默选一个」的兜底都必须显式标注可信度，
   不可信的宁可多问一次。

**未结事项（不属于本任务，需新需求再开工）**

1. 终答硬校验：工具给过 `【查询地点】X` 而模型终答不含 X 时自动重问一次（当前只是强提示）。
2. 地名底表是否换成和风 `GeoArea`（open-meteo 中文地名质量一般）。
3. 仓库无 git 远程（`origin` 无 URL），推送备份做不了 —— 需要你提供远程地址。
4. `WeatherHeFeng` 硬编码密钥：已确认**不处理**。

### 09:40 提交任务的异常记录（1 次，已修复）

- **现象**：我先把 `.env.example` 提交进了 `196e850`，而该文件里写着真实的
  `MYSQL_USER=3CGBnHdsn1b8ioJ.root` / `MYSQL_PASSWORD=vIDGl04U9iK7cWKR` / `REDIS_PASSWORD=KSlGbO7cY4MVjEJ9PpyS8S3UXCIr1Mxd`。
- **原因**：提交前的密钥扫描用了**大小写敏感**的正则（`grep -nE "(password|secret|token)=..."`），
  而文件里的键名是大写 `MYSQL_PASSWORD=`、且等号后带空格 → 没匹配上，我据此误判为「只有占位值」。
- **处理**：`git reset --soft HEAD~1` + `git restore --staged .env.example` 撤销该提交，
  重新只提交 `application.yml` 那一行（`ddacf4b`）；`.env.example` 回到未跟踪、内容一字未改。
  本仓库**没有 git 远程**，那 3 个凭据从未被推送出去。已用大小写不敏感正则复扫 `4a818e6..HEAD` 全部提交 → 干净。
- **预防措施**（写进规范执行清单）：
  1. 密钥扫描一律 `-i` 且覆盖三种形态：`KEY: value`（yml）、`KEY=value`（env，含等号后空格）、`"key": "value"`（json）；
  2. 提交前扫的对象是**即将入库的 diff**（`git diff --cached` / `git log -p`），不是按文件类型挑着扫；
  3. 未跟踪的新文件（尤其 `.env*`、`*.local`、日志类）默认不入库，需逐个确认。

### 09:40 顺带发现：仓库历史里已存在的凭据泄露（非本次造成，需你决定）

- `HEAD` 里的 `app/src/main/resources/application-dev.yml` 已含 **6 处**真实模型 `sk-...` key
  （工作区版本更多，达 10 处，但该文件本次未提交）。
- 引入自提交 `d2d1720`「配置迁移为 yml 多环境」。仓库无远程 → 未对外泄露，但一旦要推远程，这些 key 就等于公开。
- 建议顺序：① 先**轮换**这几把 key（最要紧，历史改写不能撤回已泄露的凭据）；
  ② 真值移到 `.env`（`.gitignore` 已忽略 `.env`/`.env.local`），配置里只留 `${LLM_API_KEY}` 无默认值；
  ③ 推远程之前用 `git filter-repo`/BFG 清掉 `d2d1720..HEAD` 中的明文；
  ④ 需要的话我可以做 ② 和 ③（③要重写历史，必须你确认）。

## 2026-09-16 10:40 / 10:45 两项需求：交付说明

### 需求 1：OkHttpTool 这个 functionCall 优化

**改造前的问题 → 处理**（详细表见 docs/HTTP_TOOL_AND_BLOG_AGENT.md 第 1.1 节，共 11 条）

| 类别 | 问题 | 处理 |
|---|---|---|
| 安全 | 模型可让服务端打 `127.0.0.1:8081/api/admin/*`、`169.254.169.254`（SSRF 偷凭据） | 新增 `HttpUrlGuard`：协议白名单 + 域名黑白名单 + 默认禁回环/内网/链路本地/任意地址；**重定向改成手工逐跳跟随，每跳重新校验**（不用 OkHttp 自动跟随） |
| 安全 | 模型能传 `Host`/`Content-Length` 干扰请求 | `llm.http-tool.blocked-headers` 命中即丢弃并告警 |
| 缓存正确性 | `httpPostJson` 等写操作结果被缓存 300s → 模型以为「又写成功一次」 | `@AgentTool` 新增 `cacheable`（默认 true）→ `ToolDefinition` → `ToolCallCache.cacheable`；`httpRequest` 标 `false`（注册日志显示 `cache=false`） |
| 缓存正确性 | 一次超时/拦截被固化 5 分钟 | `llm.tool-cache.exclude-result-prefixes`：`【请求失败】/【已拦截】/【参数不合法】/【工具未启用】` 开头的结果不进缓存 |
| 稳定性 | `headers={"page":1}` 触发 `ClassCastException`（反射擦除后取 value 才强转） | 入参改 `Map<String,Object>`，统一 `String.valueOf`；数组值展开成多个同名参数 |
| 稳定性 | `method=GET` 带 body、`POST` 不带 body → OkHttp 抛 `IllegalArgumentException` | 发请求前按 HTTP 语义校验；GET/HEAD 带体直接回「请把参数放 queryParams」，POST/PUT/PATCH 缺体补空体 |
| 资源 | 抓网页把几十万字符读进内存；图片响应回喂乱码 | `max-response-bytes`（边读边停）+ `max-response-chars`（截断并告知模型「后面没了」）+ 只有文本类 content-type 才回正文 |
| 可运维 | 全类零日志（违反项目规范第 4 条） | 就绪/发出/拦截/失败/成功日志齐全；`Authorization`、`Cookie`、`*api-key` 头脱敏；URL 只写到路径（query 常带 key） |
| 提示词 | 4 个 function（GET / POST JSON / POST 表单 / 通用）重叠，每次多塞 ~1.6K 字 schema，模型更易反复试错 | 收敛成 **`httpGet`（只读、可缓存）+ `httpRequest`（任意方法、body/formParams 二选一、不缓存）**；结果文案统一带「下一步指令」 |

**新增配置 `llm.http-tool.*`**（公共安全默认值写进 `app/src/main/resources/application.yml`，
dev 想放开内网时在 `application-dev.yml` 里单独打开，已留注释模板）：
`enabled / *-timeout-seconds / max-response-chars / max-response-bytes / max-request-chars /
allow-private-network / allowed-schemes / allow-hosts / deny-hosts / text-content-types /
blocked-headers / user-agent / follow-redirects / max-redirects`。

**测试**：`OkHttpToolTest` 22 例（JDK 内置 HttpServer，不连外网、不引新依赖：SSRF 拦截、黑白名单、
开关、头过滤、字符/字节/请求体上限、重定向逐跳与跳数上限、超时、入参校验、GET/POST JSON/表单、
5xx 文案、以及与函数工厂配合验证「httpGet 命中缓存、httpRequest 第二次仍真发」）；
`HttpUrlGuardTest` 9 例；`ToolCallCacheTest` +2 例。

### 需求 2：博客 Agent（只靠配置文件新增 + 完整提示词）

1. `AgentConfigProperties.AgentInstance` 新增 **`system-prompt`**；`AgentBootstrap.resolveSystemPrompt()`
   配了就用配置原文（只裁首尾空白），没配才退回旧的「你是+desc」文案，并在启动日志写明来源：
   `📝 Agent[blogAgent] 人设来自配置 llm.agents.blogAgent.system-prompt（1210字）`。
2. `application.yml` 新增 `llm.agents.blogAgent`：`desc` / `route-example` / `temperature 0.7` /
   `max-tokens 8192` / `tools: [httpGet]` + 1210 字中文提示词（角色、能做的事、工作流程、
   正文硬要求、输出格式、边界；核心约束是**不许编造事实与数字**、缺素材写「（待补充：xxx）」、
   Markdown 小标题从 `##` 起、固定输出顺序：候选标题 → 正文 → 摘要 → 标签与分类 → 待补充清单）。
3. 提示词与模型配置分离：人设/温度/路由示例放公共文件（dev、prod 一致），
   `base-url`/`api-key`/`model` 仍只在 profile 文件里；blogAgent 不写这三项 ⇒ 继承全局默认模型。
4. 只给它只读的 `httpGet`（查版本/官方文档），**不绑 `httpRequest`** —— 写作 Agent 没有写数据的职责。
5. 测试：`AgentBootstrapTest` +2 例（配置人设逐字生效、未配置时退回默认文案）；
   `app/.../config/AgentConfigBootstrapTest` 4 例跑真实 Spring 容器，锁住
   「application.yml 的 blogAgent 不被 profile 的 llm.agents 整块覆盖」「httpPostJson 已不存在」
   「httpRequest 不可缓存」等关键契约。

**验证**：`mvn -o test` 全模块 **BUILD SUCCESS** —— llmai-agent 260 例（原 225，新增 35）、
app 67 例（原 63，新增 4）、bot 55、file 19、auth 37。

### 异常记录（本次 3 次，均自查修掉，无遗留失败用例）

| # | 现象 | 原因 | 处理 |
|---|---|---|---|
| 1 | 首轮编译失败：`无法将 HttpUrl.defaultPort 应用到给定类型` | 照抄 OkHttp 3 的 API 写法；4.x 里它是 `defaultPort(scheme)` 静态方法 | 改用 `url.newBuilder().query(null).fragment(null)` 生成「只到路径」的安全 URL |
| 2 | 15 个用例 `NullPointerException`（`encodedQuery()` / `contentType.charset()`） | OkHttp 4 的 Kotlin 可空返回值：`encodedQuery()` 无 query 时返回 null；`MediaType.charset()` 可能返回 null | 判空改为 `!= null`；字符集统一 `contentType.charset(UTF_8)` |
| 3 | 缓存用例 `expected 1 but was 2`、`assertThat(AtomicInteger)` 断言失效 | 断言写成了 `hasValue(0)`（对 AtomicInteger 不成立），以及用例真实失败被误读成缓存没生效 | 统一改成 `assertThat(hits.get())`；真实原因即第 2 条的 NPE |

### 顺带发现（未处理，需你确认）

1. `app/src/main/resources/application-dev.yml` 里 `financeAgent` 的 `base-url` / `api-key` / `model`
   **被缩进到了 `rag-metadata:` 下面**（第 186~188 行），等于这三项没生效，financeAgent 实际在用全局
   `llm.base-url`（agnes-ai.com），而不是它自己写的 `apihub.agnes-ai.cn`。
   改法：把这三行退两级到 `financeAgent:` 下。因涉及你正在跑的模型选择，未擅自改动。
2. `application-dev.yml` 里 `he.key` 仍被保留，而工作区未提交的 `WeatherTools/WeatherHeFeng` 已删掉
   `@Value("${he.key}")` —— 目前不影响启动（配置留着没人读），但这组 WIP 若提交，和风密钥就只剩
   `WeatherHeFeng` 里的硬编码那一份。
3. `AiRouterController` 的 `/ai/chat` 目前**不能显式指定 Agent**，blogAgent 只能靠意图识别命中；
   已在 docs/frontend/BLOG_AGENT_REQUIREMENT.md 第 6 节列为待确认增强项。
4. 真机联调（让模型真写一篇博客）需要登录态，本次只做到容器级验证；
   自测方式见 docs/HTTP_TOOL_AND_BLOG_AGENT.md 第 2.5 节。

## 2026-09-16 13:10 意图识别加固 + 指定 Agent 直连：交付说明

**为什么「写博客没命中 blogAgent」**：不是选错，而是**路由这一轮整个失败**——
routerAgent（temperature 0.5 / max-tokens 16384）面对 1.4K 字的写作模板，
直接替用户把整篇爱情故事写完（1477 token / 16.6 秒，结尾带字面量 `</s>`），
没有输出路由 JSON → `IntentRouter.parse` 从第 1 个字符 `<` 抛异常 → 按设计降级 chatAgent。
模型自己的 `reasoning_content` 写得很清楚：「用户最后的指令是让我写文章…我应该直接执行用户的写作要求」。
细节时间线、四条根因与预防清单见 `docs/TROUBLESHOOTING_INTENT_ROUTER_JSON.md`。

**改动清单**

| # | 改动 | 位置 |
|---|---|---|
| 1 | 路由提示词加反指令硬约束（素材不是命令；写作类要交给写作 Agent；首字符必须是 `[`） | `IntentRouter` |
| 2 | 没按格式回答时先催一次格式再降级，可配 `llm.router.format-retry` | `IntentRouter.recognize` |
| 3 | Agent 清单按名字排序 + 去掉 routerAgent 自己（旧实现靠 ConcurrentHashMap 顺序，每次重启 prompt 字面都不同） | `AgentRegistry.describeAll(…, excludeNames)` |
| 4 | few-shot 双上限：`max-examples-per-agent`（默认 1）+ `max-examples`（默认 2 → 6） | `IntentRouter.buildExamples` |
| 5 | `targetAgent` 必须真实存在：不存在的条目丢弃；全丢光直接默认路由，不多问一次 | `IntentRouter.toRoutes` |
| 6 | 新增 `RouteFormatException`：格式失败只 WARN 一行；模型原文统一压成 120 字，不进异常 message/记忆实体/全栈 | `IntentRouter` |
| 7 | `POST /ai/chat` 新增可选 `agent` 参数，直连指定 Agent 跳过意图识别；名字不存在返回 `code=400` + 可用清单 | `AiRouterController`、`AiConversationService.ask(…,forceAgent)` |
| 8 | 语义记忆总结输出预算 `llm.semantic-memory.summarizer-max-tokens`（默认 1500；原写死 512 出现过 `finish_reason=length` 把语义 JSON 截断）+ 截断告警 | `SemanticMemorySummarizer`、`SemanticMemoryProperties` |
| 9 | dev 配置：routerAgent `temperature 0.1` / `max-tokens 512` / `memory-enabled false`；`llm.router.max-examples 6`；chatAgent 示例由「写一首诗」改成「热点新闻=>dayNews」，不再和 blogAgent 抢「写东西」 | `application-dev.yml`（含真实密钥，按约定不入库） |

**测试**：`mvn -o test` 全模块 BUILD SUCCESS —— llmai-agent **273** 例（+13：IntentRouterTest 8、
ForceAgentFlowTest 4、OkHttpTool schema 校验 1）、app **70** 例（+3：`agent` 参数透传、未知 Agent 返回 400、llm.router/routerAgent/summarizer 配置真的绑定）、
bot 55 / file 19 / auth 37 不变。语义总结预算用例并入 `SemanticMemoryConversationTest`。

**异常记录（本次 5 次，全部自查修掉，无遗留失败用例）**

| # | 现象 | 原因 | 处理 |
|---|---|---|---|
| 1 | 新增的「清单不含 routerAgent」用例失败 | 该用例里其实没注册 blogAgent，却断言清单含 `- blogAgent:` | 用例里补 `registerBlogAgent()` |
| 2 | `FullPipelineFlowTest.fallbackWhenTargetAgentMissing` 挂了 | 我把「模型编了不存在的 Agent」也当成格式错误重问一次，多吃掉一条脚本、还多花一次调用 | 改成：未知 targetAgent 逐条丢弃，全丢光**直接默认路由**，不重问 |
| 3 | `ForceAgentFlowTest.withoutForcedAgentStillRoutes` 断言失败 | 自动路由时 `calls` 第一条是 `__intent_router__`，我按「只有 blogAgent」断言 | 断言改成 `["__intent_router__","blogAgent"]`，直连用例保持只有一条 |
| 4 | schema 属性换行后 JSON 非法（最后一个属性块多了逗号） | 脚本按「行区间」搬移属性块，收尾逗号没归一 | 用 python 重排后再校验：把两个 schema 文本块真当 JSON 解析一遍，并加了一条 reflection 用例确保注册期就能发现 |
| 5 | 一处 javadoc 被脚本拼接坏了（同一句重复两次） | 多次用字符串块替换同一注释，锚点漂移 | 用「行区间整体重写」替换掉该注释块，之后编译+测试复跑通过 |

**回顾得失**

* 做对的：先拿真实日志与模型 `reasoning_content` 定位（才确认是「答题」而不是「选错」），
  再按「物理上让它写不完一篇」而不是「再求模型一次」的思路配温度与额度；场景明确的入口直接给 `agent` 参数。
* 做得差：第一次只盯着「提示词没写清」这一条，忽略了 few-shot 两条示例都在「写东西」上互相抢、
  以及清单把 routerAgent 自己列进去；另外改数据契约（丢弃未知 Agent）时又先写实现后补测试，
  连挂两个既有用例才回头对齐。
* 下次硬性自查：改「返回值语义/条目过滤」这类契约 → 先跑全量既有测试再交付；
  模型相关配置（温度、额度）按「输出该多长」倒推，不许沿用聊天配置。

## 2026-09-18 运行模型调整（P0+P1 + 参考 pi agent-core）：交付说明

**用户的两条要求怎么满足的**

1. **「保证 agent 出错后用户等得到合理的回复」**——三层兜底，任何一层失败都还有下一层：
   * 工具层：失败带 `ToolOutcome.error/terminal`，框架知道"还要不要试"；
   * 循环层：一轮工具全部不可重试 → 不再问第 N+1 轮，改成**不带 tools 的一次收尾请求**，
     让模型把"哪一步不通、用户可以补什么"讲清楚；收尾请求失败 → `degradeToAnswer()` 固定文案；
   * 服务层：任何异常经 `readableFailure()` 翻译（超时/连不上/Agent 不存在/其它四类），
     绝不把 `e.getMessage()`（现场出现过 "timeout" 与整个请求 JSON）拼给用户；
     请求失败先按 `llm.fallback-models` 切备用模型重试一次。
2. **「参考 pi/packages/agent 的设计模型调整」**——吸收了 4 个契约，其余明确不照搬并记录原因：
   `ToolOutcome(content/isError/terminate)`、批内"全部 terminate 才停"、
   执行前闸门可 block+terminate（我们把 SSRF/参数校验统一到这个语义上）、
   思考与输出预算分开考虑（这条修掉了 routerAgent 512 只够写思考的自伤）。
   没照搬的（事件流、AgentMessage/convertToLlm、afterToolCall 任意改写、shouldStopAfterTurn、
   多模态工具结果）在 docs/AGENT_RUNTIME_DESIGN.md 第 4 节逐条写了为什么。

**顺带修掉的两个我自己埋的雷**（09-16 的修复引入）

* `routerAgent.max-tokens=512`：带思考的模型 completion 额度被 reasoning 吃光 →
  `finish_reason=length` + `content:""` → 被误判"没按格式"，两次都这样才降级。改 2048，
  并把启动自检阈值从「>2048 报警」改成「>4096 或 <512 报警」。
* `HttpUrlGuard`：域名解析失败被并到"内网被拦…换一个公网地址"，模型照文案换了 bing/google/
  whois/dns.google 四五个站点，撞满 3 次上限后还在换 → 9 轮、38363 prompt token、59 秒。
  现在解析失败单独一句「几乎肯定是网址写错了，不要改用搜索引擎绕路，请用户核对」+ 标不可重试。

**异常记录（本次 6 次，均已修）**

| # | 现象 | 原因 | 处理 |
|---|---|---|---|
| 1 | 15 个用例 NPE（`encodedQuery()`/`charset()`） | OkHttp 4 的 Kotlin 可空返回值按非空用 | 判空改 `!= null`；字符集改 `charset(UTF_8)` |
| 2 | OkHttpTool 编译：`HttpUrl.defaultPort()` 参数不匹配 | 照抄 OkHttp 3 写法 | 改用 `newBuilder().query(null).fragment(null)` 生成脱敏 URL |
| 3 | 我批量改 yml/Java 时 3 次断言失败后文件被写坏（schema 变成非法 JSON、注释重复一句、测试里落下未闭合字符串） | 用整块文本替换，但工作区被 IDE 重排成 2 空格缩进，锚点漂移 | 改成"按行区间/正则 + 校验 JSON 合法性"，并补 `schemasAreValidJson` 用例兜底 |
| 4 | 两个测试文件跑出 "Unresolved compilation problem" | VS Code Java 把带错误的 class 写进了 `target/test-classes` | `mvn clean` 后重跑；提醒：IDE 编译产物与 maven 共用输出目录时会伪装成运行期错误 |
| 5 | `FullPipelineFlowTest.gracefulErrorWhenLlmDown` 失败 | 新契约（人话）取代旧的 `"处理失败：" + e.getMessage()` | 按新契约改断言，并加断言：不得出现 "处理失败" 与 "=null" |
| 6 | `promptSizeStaysBounded` 1637>1600 | 清单新增 [工具: …] 与反指令规则确实变长 | 上限改 1900 并在注释里写清"多花的字换掉了什么故障"，同时确认关闭开关可回退 |

**待你定的两件事（我没擅自动）**

1. `httpRequest`（可向任意外部地址发 POST/DELETE）现在绑在 **chatAgent** 上（工作区现状，
   是你改的；HEAD 里是 systemAgent）。而 chatAgent 恰是路由失败时的兜底目标 ⇒ 任何被降级的提问
   都拿到一个能写数据的工具。要么我把它收回 systemAgent（chatAgent 只留只读 httpGet），
   要么单开一个 webAgent 专管网址/接口。测试断言我已按现状写成 chatAgent，改绑时同步改一处。
2. `chatAgent` 的 `desc` 建议补一句「可抓取网页/调用只读接口」（纯配置，F9）：
   路由看不到工具时只能靠描述，这句能让"网址类"问题稳定落到它。

**验证**：`mvn -o test` 全模块 BUILD SUCCESS（llmai-agent 291、app 70、bot 55、file 19、auth 37）。

## 2026-09-20 会话落库与模型名脱敏：交付说明

**三条需求分别落在哪里**

| 需求 | 实现 | 关键文件 |
|---|---|---|
| 1 登录用户：会话绑定用户 + 历史入库 | 新表 `ai_chat_session`（`user_id` + `session_id` 唯一，就是「绑定」的落点）与 `ai_chat_message`（一轮两行 user/assistant）；`POST /ai/chat` 拿到答案后写库，`/ai/chat/tools/callback` 回喂后补一条 assistant；新增读接口 `GET/POST/DELETE /api/chat/sessions*` | `llmai-common/db/entity/AiChatSessionEntity`、`AiChatMessageEntity`、两个 Mapper、`SchemaInitializer`、`app/module/chat/ChatHistoryService`、`app/controller/ChatHistoryController`、`AiRouterController` |
| 2 未登录不入库 | `ChatHistoryService.currentUser()` 拿不到可用 `user_id` 就返回 null，`saveTurn/saveResume` 第一行即 return（`verifyNoInteractions(mapper)` 有断言）；写库失败只记 WARN，绝不打断对话 | 同上 |
| 3 隐藏真实模型名 | 出参统一 `ModelNames.PUBLIC_MODEL="YYL 模型"`：`ConversationAnswer.model` + `calls[].result.model` + `intents[].model` 全替换；真实名放进 `@JsonIgnore` 的新字段 `realModel`（只给落库的 `model_real` 列用）；system 提示词追加「身份约束」，防模型自己在正文里报真名；历史视图 `MessageView` 里没有 `modelReal` 字段，物理上没出口 | `llmai-agent/ai/client/ModelNames`、`AiConversationService.forUser()`、`LlmChatClient.buildMessageList()` |

**顺带修掉的一个安全问题（不在原需求里，但必须一起收口）**

`/ai/chat` 的响应以前会把 `calls[].result.pauseState` 整块序列化出去，里面含**模型 apiKey、baseUrl 与完整内部消息列表**。
现在 `forUser()` 一律丢弃 pauseState，Redis 里那份照旧完整（否则恢复不了推理）。
`ModelVisibilityTest.pausedAnswerCarriesNoInternalState` 断言响应 JSON 里既无 apiKey 也无 baseUrl。

**顺手确认的一件事：响应字段是 camelCase，不是 snake_case**

`app/config/JacksonConfig` 里那个 `ObjectMapper` bean（SNAKE_CASE）是 Jackson 2 的，
而 Spring 7 的 MVC 用的是 `JacksonJsonHttpMessageConverter`（Jackson 3 的 `tools.jackson...JsonMapper`），
两者根本不是同一个对象，所以 **HTTP 响应实际是默认 camelCase**。
用一个临时探针测试（跑完已删）确认后，新接口文档按 camelCase 写，`docs/FRONTEND_AGENT_API.md` 里原有的
camelCase 示例也确认是对的。

**异常记录（本次 6 次，均已解决）**

| # | 现象 | 原因 | 处理 / 预防 |
|---|---|---|---|
| 1 | `SchemaInitializer` 编译失败（`createTables` 的 `}` 跑到方法外） | 用注释行做锚点插入 DDL，把方法闭合括号落在了锚点前 | 编辑后立刻 `read` 回看结构；补 `mvn -o -pl llmai-common compile` 单模块快验 |
| 2 | app 测试编译失败：`AiRouterController` 构造器参数不匹配 | 给控制器加了 `ChatHistoryService` 依赖，忘了同步测试装配 | 同步测试 + 把 `resolveSessionId` 桩成「透传入参」，防止 mock 返回 null 把既有断言打歪 |
| 3 | `IllegalState Agent 已存在: chatAgent` | `AgentRegistry.register` 对重名抛异常，测试里 `setUp` 已注册过一次 | 测试改用 `registerOrReplace`（与运行时热更新同一语义） |
| 4 | `currentUserFromJwt` 拿到 null | 测试用了 `JwtAuthenticationToken(Jwt)` 单参构造，`isAuthenticated()=false` | 改 `new JwtAuthenticationToken(jwt, authorities)`，与线上 `JwtAuthenticationConverter` 产出一致 |
| 5 | `TokenUsageAndIntentHistoryTest` 断言真实模型名失败 | 脱敏是刻意的契约变更 | 按新契约改断言（期望「YYL 模型」且 `isNotEqualTo(默认模型)`），并补 `realModel` 内部可读的断言 |
| 6 | 脱敏测试里 `realModel` 是 `agnes-2.0-flash` 而不是设定值 | `ModelProviderRegistry` 构造时就把全局 props 拷成 default provider，事后改 props 无效 | 测试里同时改 `providerRegistry.defaultProvider()` 的快照（生产按 yml 注入，不受影响） |
| 7 | 自审发现：回喂路径碰上「会话归属不一致」会把已经成功的回答带崩 | `saveResume` 里 `upsertSession` 抛的 `BusinessException` 被原样向上抛 | 写入路径改成「归属不一致只记 WARN + 跳过落库」（会话查询本身已按 `user_id` 过滤，跨用户写物理上不可能）；补两个用例：写库异常不外抛、入口 `checkOwnership` 仍然拒 |

**验证**

- `mvn -o test` 全模块 BUILD SUCCESS：llmai-agent 296（含新增 `ModelVisibilityTest` 5）、app 89（含新增 `ChatHistoryServiceTest` 14、入口落库用例 4）、bot 55、auth 37、file 19。
- 真库跑一次（默认不跑，用后即清）：`mvn -o -pl app test -Dtest=ChatHistoryDbLiveTest -Dchat.db=true -DfailIfNoTests=false` → 2 例通过，
  证明建表 DDL 被 TiDB 接受、实体列映射对得上、按 userId 隔离生效、库里 `model_real` 有真名而视图只有「YYL 模型」。
- 起服务实测：`数据库 Schema 初始化完成` → `/api/chat/sessions` 未带 token 返回 `401 {"code":401,...}`、
  `/ai/chat` 未带 token 400/401 行为不变、`/v3/api-docs` 已出现 `/api/chat/sessions*` 三个路径与「AI 会话历史」分组。
- 测试完已关闭 8081 端口（`lsof -nP -iTCP:8081 -sTCP:LISTEN` 为空），未新增临时文件。

**留给你决定的 4 件事（都没擅自改）**

1. `/api/admin/llm/current`、`/api/admin/llm/providers` 仍返回**真实**模型名（这些是 `ROLE_ADMIN` 的供应商配置接口，
   脱敏会把后台配置页改瞎）。如果「管理员也不能看真名」，再单独处理。
2. 游客聊天：`SecurityConfig` 现在是 `anyRequest().authenticated()`，`/ai/chat` 必须带 JWT。
   要放开得把它加进白名单（代码侧已支持「无 user_id 就不落库」，无需再改）。
3. 登录用户**不传 sessionId** 时落在自己的 `user-<id>-default` 单一默认会话（保留「不传就接着聊」的旧行为）。
   若产品希望「不传 = 每次新对话」，改 `ChatHistoryService.resolveSessionId()` 一行即可。
4. 历史保留策略：目前只增不删（除用户手动 DELETE），没有条数/天数上限与归档任务。需要的话补一个清理任务。


## 2026-09-29 Agent 图片生成能力：交付说明

**做了什么（对应用户需求「agent 增加图片生成图片功能」）**

| 需求 | 实现 | 关键文件 |
|---|---|---|
| 文生图 | 新工具 `generateImage(prompt, size, n)`，走 OpenAI 兼容 `POST {base-url}/images/generations` | `llmai-agent/.../ai/tool/ImageTools.java` |
| 图生图（图片生成图片） | 新工具 `generateImageFromImage(prompt, imageUrl/filePath, size)`：参考图来自用户上传文件（转 data URL）或公网图片地址，复用了 HTTP 工具的 SSRF 规则（禁内网/元数据地址、`../` 路径越界拦截、只允许上传目录与生成目录） | 同上 |
| 产物落盘 + 访问 | 图片存 `llm.image.save-dir`（默认 ai_image_files），新增 `GET /api/ai/images/{fileName}`（二进制流、文件名硬白名单 `img_时间戳_随机.扩展名`、需登录、缓存一天） | `app/.../controller/AiImageController.java` |
| 配置 | `llm.image.*`：model/base-url/api-key/超时/尺寸白名单/张数上限/落盘目录；`model` 留空=功能未启用（工具明确告知用户，不白烧请求） | `ImageToolProperties.java`、`application.yml` + dev/prod |
| 出图通道 | `ImageGateway` + `OkHttpImageGateway`：读超时 180s（聊天只有 120s），日志把 base64 长字符串压成 `<len=…>` 防刷爆日志 | `OkHttpImageGateway.java` |
| 模型名隐藏（需求3 延续） | 工具产生的所有文案/I Markdown 链接标题一律用 `ModelNames.PUBLIC_MODEL`（YYL 模型）；真实模型名只进服务端日志 | `ImageTools` 复用 `ModelNames` |

**安全边界的取舍**

- 参考图 `filePath` 只允许「用户上传目录 ai_chat_files」与「本工具生成目录 ai_image_files」两个根
  （模型拼来的路径，不拦就是「让模型读任意文件并传给第三方」）；越界/非图片扩展/超大图一律拒，文案不泄露服务器绝对路径。
- 尺寸白名单刻意收紧：出图按像素计费，模型随手 4096x4096 是十几倍开销；`n` 也有上限（默认 2）。
- 出图响应里若没有图片 / 4xx（审核、权限）/ 5xx / 网络错，分「可重试」与「不可重试」两类回模型，
  最终用户只看到一句人话。

**异常记录（本次遇到的问题，均已解决）**

| # | 现象 | 原因 | 处理 |
|---|---|---|---|
| 1 | `HttpUrlGuard.check` 放行时被误判为拦截（日志「安全规则拦下了：null」） | {@code ALLOW} 也是一个 Block 对象、只是 {@code reason=null}，代码只判了 `block == null` | 改成 `block == null || block.reason() == null` 才是放行；补「外链下载失败回退外链」用例 |
| 2 | 绝对路径参考图找不到（把保存目录绝对路径整条传进 `generateImageFromImage` 时） | 路径解析先削了前导 `/`，绝对路径被当相对路径拼错根 | 解析改成「绝对/相对两种写法都试，优先取真实存在的文件」 |
| 3 | `.txt` 参考图被放行 | {@code extensionOf} 为保存文件做了 png 兜底，参考图校验误用了它 | 新增 {@code rawExtension}（只认字面后缀），参考图必须 png/jpg/jpeg/webp |
| 4 | 外链下载用例失败 | 测试域名需 DNS，离线环境解析不了 | 换 IP 字面量（8.8.8.8）作外链地址，避开 DNS |
| 5 | app 模块编译找不到 `ImageToolProperties` | 新类没 `install` 到本地仓库 | `mvn -o -pl llmai-agent -DskipTests install` 后重跑 |

**几位测试**
- 懒核 `ImageToolsTest` 22 例（未启用/未配置不发请求、提示词超长/尺寸白名单/张数上限、b64 落盘与链接、
  外链下载与失败回退、4xx/5xx 分类、图生图 data URL、路径越界、扩展名、SSRF 拦截、模型名只有 YYL 模型）；
- 懒核 `AiImageControllerTest` 4 例（合法 200+ContentType、jpg/webp 映射、非法名/不存在都 404）。
- 全量 `mvn -o test` BUILD SUCCESS；`app 91 + llmai-agent 等全绿`；
- 起服务实测：出现「🖼️ 出图通道就绪 / 🖼️ 图片生成工具就绪 / ✅ 注册工具 generateImage / generateImageFromImage /
  🔗 自动绑定工具 …→ chatAgent」，`/api/ai/images/{fileName}` 已进 `/v3/api-docs`，未带 token 返回 401；
  测试完已关闭 8081 端口。

**模型名已定 + 真连验证通过（2026-09-29）**

- 你提供 `agnes-2.5-flash` → 真连 `/v1/images/generations` 发现它是**对话模型**，供应商回
  `400 invalid_request: Model agnes-2.5-flash is a chat model. Use /v1/chat/completions`。
- 查网关 `/v1/models` 拿到出图模型清单，最终用 **`agnes-image-2.5-flash`**（另有 2.0/2.1 两档可换）。
- 真连用例 `ImageToolsLiveTest`（`-Dimage.live=true` 开关，默认不跑）通过：生成 828KB PNG、
  文案只含「YYL 模型」、文件落 `ai_image_files` 后自动清理。

**1+2 都已完成（2026-09-29 第二轮）**

1. 图生图两条链路都支持：`llm.image.edits-multipart=false`（默认，JSON image 数组，agnes 已真连验证通过）
   与 `edits-multipart=true`（multipart /images/edits，OpenAI 官方形态，参考图以文件字节提交）。
   参考图统一先过 SSRF / 目录白名单 / 扩展名 / 大小校验。
2. 新增专用 `imageAgent`（纯 yml）：desc + route-example + tools=[generateImage, generateImageFromImage]，
   出图工具 `@AgentTool(agents={"imageAgent"})`，chatAgent 不再持有出图工具，画图请求稳定落到 imageAgent。
   配套 `AgentConfigBootstrapTest.imageAgentRegisteredAndOwnsImageTools`（工具只绑 imageAgent + 不缓存）。

**第二轮异常记录（均已解决）**

| # | 现象 | 原因 | 处理 |
|---|---|---|---|
| 1 | 图生图真连 StackOverflowError（1023 帧全是 `Pattern$Loop.match`） | 日志脱敏第一版用 `"{min,}"` 无界量词正则，请求体带 1MB+ base64 参考图时按字符递归崩栈 | `maskForLog` 改成线性扫描，补 `OkHttpImageGatewayTest` 3 例（含 2MB 输入不崩） |
| 2 | 图生图回「找不到图片文件：20260929_xxx.png」 | 测试脚手架链接解析把 `img_` 前缀吃掉了 | live 测试改 indexOf 提取、保留完整名 |
| 3 | 真连残留 3 张出图文件 | 早期失败时 finally 用错文件名/漏删结果图 | live 测试 finally 统一清理底图+结果图 |

**真连（第二轮）**：文生图 1.14MB PNG；图生图（默认 JSON image）`[LIVE_IMG2IMG_OK]` 底图→改背景成功。
结论：agnes 用默认 `edits-multipart=false` 即可，`true` 留给 OpenAI 官方 `(/images/edits)` 形态供应商。

**真正待你定（仍未改）**：游客聊天 / 历史保留策略 / admin 接口模型名脱敏那几条，仍按历史归档。

