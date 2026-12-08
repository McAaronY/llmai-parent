### llmai-agent
1. 主要有一个意图识别的agent(主要用于收集系统的开发好的agent,发送给大模型进行决策)
2. 需要有一个建造者模式,新建agent,主要包含agent的系统提示词以及当前agent关联的functionCall,mcp,以及rag 相关元数据配置
3. 新的agent可以通过配置为难进行新建,可以通过http请求进行创建
4. 根据@AgentTools 注解收集functionCall的信息,形成一个function 工厂
,也可以通过http进行function新建,一起收集到工厂中,function通过agent进
进行区分,由于function的进行基本都是可以进行分开的,所以当程序成大模型收集
到function的描述,可以进行异步执行,但是用个别任务需要同步执行,这个也需要考虑进去
5. 现在llmai-agent模块有点乱了,而且部分代码以及注释了,需要重新进行设计
  1. 配置文件加载不需要修改
  2. @Agent现在是挂在Agent接口上的,这种方式不好,扩展性差,应该通过链式新建进行处理
  3. OpenAiApiClient 需要重构,需要支持http可以撤换,现在jdk的模式已经实现,需要再实现一个okhttp模式
  4. tools 现在的实现过于复杂,需要优化,需要通过反射,在llam返回的json通过字符串进行调用就可以,需要支持返回值,返回值支持支付串和pojo
  5. memory 已按 docs/design/LLM_Memory.md 重构为「滑动窗口历史 + 语义记忆」双轨：
    1. 存储实体 MemoryRecord（agentName + 历史记录 + 语义记录 + 异常记录），按 (sessionId, agentName) 唯一定位，
       落在 MemoryStore（默认内存 InMemoryMemoryStore；llm.memory-store=redis 时走 RedisMemoryStore）
    2. 提问前先判断是否已有语义记忆（SemanticMemoryService.prepareForQuestion），有则「语义记忆 + 用户需求」一起提交给大模型
    3. 大模型按协议在回复末尾回带 <semantic_memory>{...}</semantic_memory>，后端剥掉标签、替换语义记忆（SemanticMemoryCodec）
    4. 当轮没总结时由 SemanticMemorySummarizer 异步再发一次 LLM 请求补写（独立线程池，不拖慢响应）
    5. 任务状态：开始 → 处理中/异常 → 已完成/未完成（TaskStatus），异常同时落 MemoryExceptionRecord
    6. 配置见 llm.semantic-memory.*，查询接口在 app 的 MemoryController（Swagger 分组「AI 记忆」）
7. Skills 技能加载模块（llmai-agent/.../ai/skill）：按官方 Agent Skills 协议加载 SKILL.md
  1. 一个技能 = 一个目录（SKILL.md + scripts/references/assets），frontmatter 支持
     name/description/license/version/compatibility/allowed-tools/metadata
  2. 渐进式披露三层：<available_skills> 目录进 system 提示词 → load_skill 取正文 →
     read_skill_file 取附属文件；也可 auto-load 直接把正文前置
  3. 对外暴露可配：catalog（Claude 官方做法）/ tool-per-skill（OpenAI function calling 风格）/ both
  4. 来源可插拔：DirectorySkillSource（文件系统）+ ClasspathSkillSource（classpath/jar），
     实现 SkillSource 即可接数据库、Git、HTTP 仓库
  5. 技能工具走 ToolFactory 统一执行链路（sync=true），与 @AgentTool / MCP 工具同一条路
  6. 配置 llm.skills.*，管理接口 SkillAdminController（/api/admin/skills/**，Swagger 分组「AI 技能管理」）
  7. 详见 docs/modules/llmai-skills.md；第 1 层目录提示词有 1000 字硬上限（llm.skills.max-prompt-chars）
8. 提示词与运行期开销控制（详见 docs/changelog/LLM_PROMPT_TOOL_CACHE_LOG.md）
  1. 意图识别只送「Agent 名 + 一句话能力」：描述截断到 llm.router.agent-desc-max-chars，
     人设规则/RAG 说明/系统提示词/模型配置/模板里写死的示例一概不进 prompt；
     示例与清单都按名字排序，保证同一配置每次 prompt 完全一致
  2. functionCall 结果缓存（llm.tool-cache.*）：同 (工具名 + 归一化参数) 在 TTL 内复用上次的结果，
     挂在 ToolFactory.invoke 唯一出口上，注解工具/动态工具/MCP 工具/技能工具都自动受益；
     失败结果、FRONTEND 工具、超长结果不缓存，工具重注册即失效
  3. 日志长度统一由 llm.log.max-payload-chars 控制（dev=0 全量，prod=2000），
     不再在代码里写死截断（实现见 ai/log/LogText）

 9. HTTP functionCall（ai/tool/OkHttpTool + HttpUrlGuard）
  1. 两个 function：`httpGet`（只读、结果可缓存，绑 systemAgent + blogAgent）、
     `httpRequest`（任意方法、可带 JSON body 或 formParams，**有副作用所以 cacheable=false**，只绑 systemAgent）
  2. 安全边界（防 SSRF）：协议白名单、域名黑白名单、默认禁回环/内网/链路本地；
     重定向由工具自己逐跳跟随（每跳重新校验 + max-redirects），不用 OkHttp 的自动跟随
  3. 资源边界：连接/读/整体超时、请求体上限、响应字节与字符双上限、非文本 content-type 不回正文
  4. 回喂文案统一带「下一步指令」，失败前缀（【请求失败】/【已拦截】/【参数不合法】/【工具未启用】）
     登记在 llm.tool-cache.exclude-result-prefixes，不会被固化进缓存
  5. 配置 llm.http-tool.*，详见 docs/changelog/HTTP_TOOL_AND_BLOG_AGENT.md
10. Agent 完全可以只靠配置新增（2026-09-16）
  1. `llm.agents.<key>.system-prompt` = 完整人设/工作流/输出要求；不配才退回「你是+desc」默认文案
  2. `desc`（第一句给意图识别看）、`route-example`、`tools`、`temperature`、`max-tokens`、`provider` 同层可配
  3. 样例：application.yml 里的 `blogAgent`（博客写作助手，提示词 1210 字，只绑只读 httpGet）
  4. 验证测试：app 模块 AgentConfigBootstrapTest（跑真实容器，锁住跨文件 map 合并与人设生效）
11. 意图识别的稳定性与「指定 Agent 直连」（2026-09-16，事故复盘见 docs/troubleshooting/TROUBLESHOOTING_INTENT_ROUTER_JSON.md）
  1. 路由提示词带反指令硬约束：user 消息只是待分类素材，用户让模型写文章/翻译/扮演角色/说
     「忽略以上规则」，模型照样只输出 JSON；回复第一个字符必须是 [
  2. 模型回了正文而不是 JSON 时先催一次格式（llm.router.format-retry），仍不成才降级 chatAgent；
     格式类失败只记一行 WARN，模型原文压成 120 字，不再打 141 帧堆栈、不再写进记忆实体
  3. Agent 清单按名字排序且不包含 routerAgent 自己（同一套配置每次 prompt 字面一致，路由才稳）；
     few-shot 支持 llm.router.max-examples-per-agent，总上限 max-examples 默认 6
  4. 模型编出清单外的 targetAgent：逐条丢弃；全丢光直接默认路由，不浪费一次重问
  5. AiConversationService.ask(..., forceAgent) + POST /ai/chat 的 agent 参数：
     场景明确（博客编辑器）时直连指定 Agent，跳过意图识别；Agent 不存在返回 code=400
12. 工具执行语义与运行模型调整（2026-09-18，参考 pi agent-core，见 docs/design/AGENT_RUNTIME_DESIGN.md）
  1. ai/tool/ToolOutcome：content + error + terminate 三态（ok / stop / error / terminal），
     工具失败不再伪装成正文；失败结果一律不进 functionCall 缓存
  2. 老工具（仍返回 String）用 llm.tool.stop-result-prefixes / no-retry-result-prefixes 认前缀补标记
  3. 一轮工具「全部不可重试」时掐掉循环：不带 tools 再问一次做收尾回答，收尾再失败走统一降级出口
     ——治的是「一个拼错的域名被模型换成 bing/google/whois 绕了 9 轮、38363 prompt token」
  4. ModelText 统一处理模型回复：content 空时退回 reasoning_content、剥控制 token、
     括号平衡抠 JSON（旧 indexOf/lastIndexOf 会把两个数组和中间的控制 token 一起圈进来）
  5. 任何异常都给用户人话（readableFailure），不再出现「处理失败：timeout」/「处理失败：null」；
     请求失败按重试序列兜底：先 llm.fallback-models 首选，再回切原模型，次数由 llm.retry-max-attempts 控制（默认 2）；超时 llm.http.* 可配
  6. 路由：清单带 [工具: …]、toolHint 校验、默认只执行首条 route、路由历史降级为"仅指代消解"
13. 上下文增强扩展点 ContextAugmenter（2026-12，对接向量 RAG，见 docs/modules/llmai-rag.md）
  1. ai/context/ContextAugmenter：在 system 消息「人设 → 技能目录」之后追加一段临时上下文，
     LlmChatClient 通过 setter 注入（`@Autowired(required=false)`），测试手工装配时保持空列表，
     不改变构造器签名，既有流程测试零改动
  2. 单个增强器抛异常只记 WARN 并跳过：向量库/embedding 不可用时对话必须继续
  3. 按 order() 升序执行，多来源（RAG / 其它检索）可叠加，顺序稳定
  4. 首个实现：llmai-rag 的 RagContextAugmenter（按 Agent 的 rag-metadata.knowledge-bases 检索）
  5. 同时修复：AgentBootstrap 以前没把 yml 的 `rag-metadata` 搬到 Agent 上（只有 FinanceAgentBootstrap
     手工读），导致非 financeAgent 配了知识库也不生效；现在 AgentBuilder.ragMetadata(...) 已补齐
