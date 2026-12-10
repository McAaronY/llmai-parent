package com.yangyun.llmai.ai.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.client.router.ModelRouter;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.context.ContextAugmenter;
import com.yangyun.llmai.ai.context.ContextCompactService;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.goal.GoalJudge;
import com.yangyun.llmai.ai.goal.GoalJudgement;
import com.yangyun.llmai.ai.goal.GoalProperties;
import com.yangyun.llmai.ai.hook.HookContext;
import com.yangyun.llmai.ai.hook.HookRegistry;
import com.yangyun.llmai.ai.log.LogText;
import com.yangyun.llmai.ai.memory.AgentMemoryService;
import com.yangyun.llmai.ai.memory.MemoryEntry;
import com.yangyun.llmai.ai.memory.PersistentChatHistory;
import com.yangyun.llmai.ai.memory.SemanticMemory;
import com.yangyun.llmai.ai.memory.SemanticMemoryService;
import com.yangyun.llmai.ai.permission.PermissionDecision;
import com.yangyun.llmai.ai.permission.PermissionService;
import com.yangyun.llmai.ai.permission.PermissionVerdict;
import com.yangyun.llmai.ai.skill.SkillService;
import com.yangyun.llmai.ai.todo.TodoItem;
import com.yangyun.llmai.ai.todo.TodoManager;
import com.yangyun.llmai.ai.tool.ToolCall;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.ai.tool.ToolMeta;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * LLM 对话客户端：
 *
 * <ul>
 *   <li>底层 HTTP 可撤换（jdk / okhttp），由 {@link LlmHttpClient} 抽象；请求体拼装交给 {@link LlmRequestExecutor}
 *   <li>支持普通对话、结构化返回（POJO）、function calling 工具调用循环
 *   <li>每次调用都返回 {@link LlmResult}：text + 命中的 model + 累计 token usage
 * </ul>
 *
 * <p><b>记忆链路（见 docs/design/LLM_Memory.md）</b>：
 *
 * <ol>
 *   <li>提问前：{@link SemanticMemoryService#prepareForQuestion} 判断是否已有语义记忆， 每轮只提交三条消息：system（人设 + 技能 +
 *       协议指令）、 assistant（整场对话的累计语义总结）、user（本轮提问）
 *   <li>回答后：解析大模型回带的本轮语义并<b>累加</b>到会话记忆（剥掉协议标签，正文才给用户）
 *   <li>大模型当轮没总结：先按原文累加本轮要点，再交给 {@link SemanticMemoryService#summarizeLater} 异步提炼
 *   <li>失败/超轮次/等前端回喂：写异常记录或把状态推到「处理中」
 * </ol>
 */
@Component
//  (临时禁用 Lombok，手动声明 log)
public class LlmChatClient {

  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(LlmChatClient.class);

  /** 工具调用循环最大轮次的内置默认值（{@code llm.tool.max-rounds} 可覆盖） */
  private static final int DEFAULT_MAX_TOOL_ROUNDS = 8;

  /** 模型回了空正文时最多再催几次（催完还不行就走降级出口） */
  private static final int BLANK_ANSWER_RETRIES = 1;

  private final LlmRequestExecutor requestExecutor;
  private final ModelRouter modelRouter;
  private final AgentMemoryService memoryService;
  private final SemanticMemoryService semanticMemoryService;
  private final ToolFactory toolFactory;
  private final SkillService skillService;
  private final PermissionService permissionService;
  private final HookRegistry hookRegistry;
  private final TodoManager todoManager;
  private final ContextCompactService contextCompactService;
  private final GoalJudge goalJudge;
  private final GoalProperties goalProperties;
  private final ObjectMapper objectMapper;
  private final AgentConfigProperties props;

  /** 持久化会话历史（落 DB 的），语义记忆拿不到历史时用它兜底；模块的 tests 可能传 null */
  private final ObjectProvider<PersistentChatHistory> persistentChatHistory;

  private final Executor asyncExecutor;

  /**
   * 上下文增强扩展点（RAG 等）：Spring 容器里由 setter 注入，测试手工装配时保持空列表。
   *
   * <p>刻意不改构造器：LlmChatClient 在测试夹具里被手工 new，加构造参数会把所有流程测试一起改掉。
   */
  private List<ContextAugmenter> contextAugmenters = List.of();

  public LlmChatClient(
      LlmRequestExecutor requestExecutor,
      ModelRouter modelRouter,
      AgentMemoryService memoryService,
      SemanticMemoryService semanticMemoryService,
      ToolFactory toolFactory,
      SkillService skillService,
      PermissionService permissionService,
      HookRegistry hookRegistry,
      TodoManager todoManager,
      ContextCompactService contextCompactService,
      GoalJudge goalJudge,
      GoalProperties goalProperties,
      ObjectMapper objectMapper,
      AgentConfigProperties props,
      ObjectProvider<PersistentChatHistory> persistentChatHistory) {
    this.requestExecutor = requestExecutor;
    this.modelRouter = modelRouter;
    this.memoryService = memoryService;
    this.semanticMemoryService = semanticMemoryService;
    this.toolFactory = toolFactory;
    this.skillService = skillService;
    this.permissionService = permissionService;
    this.hookRegistry = hookRegistry;
    this.todoManager = todoManager;
    this.contextCompactService = contextCompactService;
    this.goalJudge = goalJudge;
    this.goalProperties = goalProperties;
    this.objectMapper = objectMapper;
    this.props = props;
    this.persistentChatHistory = persistentChatHistory;
    // 异步执行器：用于后台处理记忆落库、语义记忆提炼等非关键路径操作
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(4);
    executor.setMaxPoolSize(16);
    executor.setQueueCapacity(500);
    executor.setThreadNamePrefix("async-memory-");
    executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
    executor.initialize();
    this.asyncExecutor = executor;
  }

  /**
   * 注入上下文增强实现（如 RAG 检索）。没有实现时保持空列表，行为与引入该扩展点之前完全一致。
   *
   * <p>Spring 4.x 起 {@code @Autowired(required = false)} 修饰方法：容器里没有任何实现时不会报错。
   */
  @Autowired(required = false)
  public void setContextAugmenters(List<ContextAugmenter> augmenters) {
    this.contextAugmenters =
        augmenters == null
            ? List.of()
            : augmenters.stream()
                .filter(java.util.Objects::nonNull)
                .sorted(java.util.Comparator.comparingInt(ContextAugmenter::order))
                .toList();
    log.info("🧩 已装配上下文增强器: {}", this.contextAugmenters.size());
  }

  // ==================== 普通对话 ====================

  /** 不带工具的简单对话（意图识别等内部场景使用，不写记忆） */
  public String simpleChat(String agentKey, String systemPrompt, String userPrompt)
      throws Exception {
    return simpleChatResult(agentKey, systemPrompt, userPrompt).text();
  }

  /** 同 {@link #simpleChat}，但返回完整结果（包含 model + token usage） */
  public LlmResult simpleChatResult(String agentKey, String systemPrompt, String userPrompt)
      throws Exception {
    ResolvedConfig config = modelRouter.select(agentKey);
    List<ChatMessage> messages = new ArrayList<>();
    messages.add(new ChatMessage("system", systemPrompt));
    if (userPrompt != null && !userPrompt.isBlank()) {
      messages.add(new ChatMessage("user", userPrompt));
    }
    ChatResponse resp = requestExecutor.chat(config, messages);
    return LlmResult.of(
        requestExecutor.content(resp), config.model(), LlmRequestExecutor.toUsage(resp.usage()));
  }

  /** 带记忆上下文的对话（仅返回文本，默认会话） */
  public String chat(Agent agent, String userPrompt) throws Exception {
    return runWithTools(agent, userPrompt);
  }

  /** 带记忆上下文的对话（指定 sessionId） */
  public String chat(Agent agent, String userPrompt, String sessionId) throws Exception {
    return runWithTools(agent, userPrompt, sessionId);
  }

  /** 同 {@link #chat}，但返回完整结果 */
  public LlmResult chatResult(Agent agent, String userPrompt) throws Exception {
    return runWithToolsResult(agent, userPrompt);
  }

  /** 同 {@link #chatResult}，但指定 sessionId（语义记忆按会话追踪） */
  public LlmResult chatResult(Agent agent, String userPrompt, String sessionId) throws Exception {
    return runWithToolsResult(agent, userPrompt, sessionId);
  }

  // ==================== 工具调用循环 ====================

  /**
   * 核心流程：Agent 调用 + 工具调用循环。
   *
   * <pre>
   * 用户提问 → [LLM] → 需要工具? → 执行工具(异步/同步) → 结果回传 → [LLM] → ... → 最终回答
   *                                                                     ↘ 同时产出/更新语义记忆
   * </pre>
   */
  public String runWithTools(Agent agent, String userPrompt) throws Exception {
    return runWithToolsResult(agent, userPrompt, AgentMemoryService.DEFAULT_SESSION_ID).text();
  }

  /** 同 {@link #runWithTools}，但指定 sessionId */
  public String runWithTools(Agent agent, String userPrompt, String sessionId) throws Exception {
    return runWithToolsResult(agent, userPrompt, sessionId).text();
  }

  /** 同 {@link #runWithTools}，但返回完整结果（model 取最后一轮实际命中的模型，usage 跨轮累加）。 */
  public LlmResult runWithToolsResult(Agent agent, String userPrompt) throws Exception {
    return runWithToolsResult(agent, userPrompt, AgentMemoryService.DEFAULT_SESSION_ID);
  }

  /**
   * 完整一轮对话（含工具循环），记忆按 {@code sessionId} 归档。
   *
   * @param sessionId 会话 ID；为空时落到 {@link AgentMemoryService#DEFAULT_SESSION_ID}
   */
  public LlmResult runWithToolsResult(Agent agent, String userPrompt, String sessionId)
      throws Exception {
    return runWithToolsResult(agent, userPrompt, List.of(), sessionId);
  }

  /**
   * 完整一轮对话（含工具循环和文件附件），记忆按 {@code sessionId} 归档。
   *
   * <p>附件会拼进本轮 user 多模态消息；语义记忆只记录文字摘要，避免图片 base64 等内容长期占用历史。
   */
  public LlmResult runWithToolsResult(
      Agent agent, String userPrompt, List<ContentPart> attachments, String sessionId)
      throws Exception {
    return runWithToolsResult(agent, userPrompt, attachments, sessionId, null);
  }

  /**
   * 完整一轮对话，且「历史读谁的」与「记忆写谁的」可以分开。
   *
   * <p>并行派发子 Agent 时用这个重载：子 Agent 写自己的子会话（{@code sessionId}）， 但读主会话在本轮开始前的历史快照（{@code
   * contextSessionId}）。 这样既保留了跨轮指代的上下文（“它的 K 线”里“它”是谁）， 又不会把同轮其它子 Agent 的工具结果当成本轮依据。
   *
   * @param contextSessionId 只读取历史时用的 session；null/blank 表示与 {@code sessionId} 相同
   */
  public LlmResult runWithToolsResult(
      Agent agent,
      String userPrompt,
      List<ContentPart> attachments,
      String sessionId,
      String contextSessionId)
      throws Exception {
    String agentKey = agent.getConfigKey();
    ResolvedConfig config = modelRouter.select(agentKey);
    boolean useMemory = agent.isMemoryEnabled() && config.memoryEnabled();
    Turn turn =
        new Turn(
            sessionId == null ? AgentMemoryService.DEFAULT_SESSION_ID : sessionId,
            contextSessionId,
            userPrompt,
            attachments == null ? List.of() : attachments,
            /*firstTurn*/ true);
    // 构建上下文
    List<ChatMessage> messages = buildMessageList(agent, turn, useMemory, config);

    var metas = toolFactory.getToolsForAgent(agent.getName(), namesOf(agent.getTools()));
    List<Map<String, Object>> llmTools = new ArrayList<>(toolFactory.convertToLlmTools(metas));
    // 技能工具按 Agent 精确装配：Agent 显式声明了 tools 列表时也能拿到技能
    skillService.enrichAgentTools(agent.getName(), llmTools);
    List<String> usedTools = metas.stream().map(ToolMeta::funcName).toList();
    log.info(
        "Agent[{}] 可用工具: {} (session={} 记忆={} 语义记忆={})",
        agent.getName(),
        metas.stream().map(ToolMeta::funcName).toList(),
        turn.sessionId(),
        useMemory,
        semanticMemoryService.isEnabled());

    // P0 Harness: 触发 Agent 启动钩子
    HookContext startCtx = new HookContext(agent, turn.sessionId(), 0);
    hookRegistry.fireOnAgentStart(startCtx);

    try {
      // P2 Goal Loop: 目标驱动自动续轮
      int goalContinueCount = 0;
      // Fix D：连轮的空转保护
      // - loopStartMillis：墙钟预算起点（次数限不住单次慢、重试加超时）
      // - stagnantRounds：连续多少轮「内容 + 工具签名」没变
      // - loopStartFingerprint：上一轮的进展指纹
      long loopStartMillis = System.currentTimeMillis();
      int stagnantRounds = 0;
      String loopStartFingerprint = null;
      LlmResult result;
      List<ChatMessage> currentMessages = messages;

      do {
        result =
            runToolLoop(
                agent,
                turn,
                config,
                currentMessages,
                llmTools,
                new ArrayList<>(usedTools),
                TokenUsage.EMPTY,
                config.model(),
                0,
                useMemory,
                false);
        currentMessages =
            result.pauseState() != null ? result.pauseState().messages() : result.finalMessages();

        // 检查是否暂停等待前端：暂停是终态，必须立刻返回，不能进入 Goal Judge 续轮
        if (result.pauseState() != null) {
          return result;
        }

        // 关键修复：pauseState 非空的分支上面已经 return，走到这里说明本轮是正常终答。
        // 原来的 `hasToolCalls = result.pauseState() != null` 恒为 false，导致
        // onlyOnToolUse=true 时 Goal Judge 永远不运行；而 onlyOnToolUse=false 时又会对
        // 每个正常终答都判一次「未达成」并无限续轮（max-auto-continues=10 → 10 倍 LLM 请求）。
        // 现在改为依据本轮历史里是否真的出现过工具调用。
        boolean hasToolCalls = executedToolCountsOf(currentMessages).size() > 0;
        boolean hasAnswer = result.text() != null && !result.text().isBlank();

        // 已经拿到正文终答 → 不再续轮，直接返回。
        // Goal Loop 只在「空回答」这种异常情况下兜底，否则就是纯粹的空转。
        if (hasAnswer || !hasToolCalls) {
          log.debug(
              "Agent[{}] 本轮已得到终答(有工具调用={}, 有正文={})，结束 Goal Loop (续轮={})",
              agent.getName(),
              hasToolCalls,
              hasAnswer,
              goalContinueCount);
          return result;
        }

        // Fix D：续轮前先确认真的在前进。
        // 只看「空回答 + 有工具调用」不够：模型可能每轮都重复同一句空话、
        // 或反复调同一个工具，这种情况轮次在涨但事情没动，属于空转。
        String fingerprint = GoalJudge.progressFingerprint(result.text(), currentMessages);
        if (fingerprint.equals(loopStartFingerprint)) {
          stagnantRounds++;
          log.warn(
              "⚠️ Agent[{}] 第 {} 次续轮无进展（内容与工具签名均未变），累计停滞 {} 轮",
              agent.getName(),
              goalContinueCount + 1,
              stagnantRounds);
          if (stagnantRounds >= goalProperties.getMaxNoProgressRounds()) {
            log.warn(
                "🛑 Agent[{}] 连续 {} 轮无进展，停止续轮（max-no-progress-rounds={}）",
                agent.getName(),
                stagnantRounds,
                goalProperties.getMaxNoProgressRounds());
            return result;
          }
        } else {
          if (stagnantRounds > 0) {
            log.info("✅ Agent[{}] 续轮出现新进展，停滞计数清零", agent.getName());
          }
          stagnantRounds = 0;
          loopStartFingerprint = fingerprint;
        }

        // Fix D：时间预算。次数兜不住「单次调用很慢」，用户感受到的是墙钟时间
        long elapsedMillis = System.currentTimeMillis() - loopStartMillis;
        if (elapsedMillis >= goalProperties.getMaxAutoContinueMillis()) {
          log.warn(
              "⏱️ Agent[{}] Goal Loop 已耗时 {}ms，超过预算 {}ms，停止续轮",
              agent.getName(),
              elapsedMillis,
              goalProperties.getMaxAutoContinueMillis());
          return result;
        }

        if (goalProperties.isEnabled()) {
          String status = summarizeStatus(currentMessages);
          GoalJudgement judgement =
              goalJudge.judge(
                  turn.userQuery(),
                  currentMessages,
                  status,
                  goalContinueCount,
                  agent.getName(),
                  agent.getDescription());

          if (judgement.goalAchieved()) {
            log.info("🎯 Agent[{}] 目标已达成 (轮次={})", agent.getName(), goalContinueCount);
            return result;
          }
          if (judgement.goalImpossible()) {
            log.info("⚠️ Agent[{}] 目标不可能达成，停止自动续轮", agent.getName());
            return result;
          }
          if (!judgement.shouldContinue()) {
            log.info(
                "🎯 Agent[{}] 目标判断：不应继续 ({}), 原因: {}",
                agent.getName(),
                judgement.reason(),
                judgement.nextActionHint());
            return result;
          }

          goalContinueCount++;
          log.info(
              "🔄 Agent[{}] 自动续轮 ({}/{}) - {}",
              agent.getName(),
              goalContinueCount,
              goalProperties.getMaxAutoContinues(),
              judgement.reason());

          // 追加用户提示继续
          if (judgement.nextActionHint() != null && !judgement.nextActionHint().isBlank()) {
            currentMessages.add(new ChatMessage("user", "[系统提示] " + judgement.nextActionHint()));
          }
        } else {
          // 纯文本回答且无工具调用：Goal Judge 不运行，直接结束循环，避免无限续轮
          break;
        }
      } while (goalContinueCount < goalProperties.getMaxAutoContinues());

      return result;
    } catch (Exception e) {
      // P0 Harness: 触发错误钩子
      HookContext errCtx = new HookContext(agent, turn.sessionId(), 0);
      hookRegistry.fireOnError(errCtx, e);
      throw e;
    } finally {
      // P0 Harness: 触发 Agent 结束钩子
      HookContext endCtx = new HookContext(agent, turn.sessionId(), 0);
      hookRegistry.fireOnAgentEnd(endCtx);
    }
  }

  /**
   * 仅执行工具循环，不做最终总结。 用于 toolsAgent 等执行型 Agent：跑完工具后直接返回工具结果， 由上层（如 AiConversationService）交给
   * chatAgent 做最终总结。
   *
   * @return LlmResult.text() 包含工具执行结果摘要
   */
  public LlmResult runToolsOnly(Agent agent, String userPrompt, String sessionId) throws Exception {
    return runToolsOnly(agent, userPrompt, List.of(), sessionId);
  }

  /** {@link #runToolsOnly} 的带附件版本。 */
  public LlmResult runToolsOnly(
      Agent agent, String userPrompt, List<ContentPart> attachments, String sessionId)
      throws Exception {
    String agentKey = agent.getConfigKey();
    ResolvedConfig config = modelRouter.select(agentKey);
    boolean useMemory = agent.isMemoryEnabled() && config.memoryEnabled();
    Turn turn =
        new Turn(
            sessionId == null ? AgentMemoryService.DEFAULT_SESSION_ID : sessionId,
            null,
            userPrompt,
            attachments == null ? List.of() : attachments, /*firstTurn*/
            true);

    List<ChatMessage> messages = buildMessageList(agent, turn, useMemory, config);

    var metas = toolFactory.getToolsForAgent(agent.getName(), namesOf(agent.getTools()));
    List<Map<String, Object>> llmTools = new ArrayList<>(toolFactory.convertToLlmTools(metas));
    skillService.enrichAgentTools(agent.getName(), llmTools);
    List<String> usedTools = metas.stream().map(ToolMeta::funcName).toList();
    log.info(
        "Agent[{}] 仅执行工具模式: {} (session={}) ",
        agent.getName(),
        metas.stream().map(ToolMeta::funcName).toList(),
        turn.sessionId());

    HookContext startCtx = new HookContext(agent, turn.sessionId(), 0);
    hookRegistry.fireOnAgentStart(startCtx);

    try {
      // 复用 runToolLoop，但传入标记：工具执行完直接返回，不做总结
      LlmResult result =
          runToolLoop(
              agent,
              turn,
              config,
              messages,
              llmTools,
              new ArrayList<>(usedTools),
              TokenUsage.EMPTY,
              config.model(),
              0,
              useMemory,
              true);
      return result;
    } catch (Exception e) {
      HookContext errCtx = new HookContext(agent, turn.sessionId(), 0);
      hookRegistry.fireOnError(errCtx, e);
      throw e;
    } finally {
      HookContext endCtx = new HookContext(agent, turn.sessionId(), 0);
      hookRegistry.fireOnAgentEnd(endCtx);
    }
  }

  /** 从「已恢复的会话中间态」继续 LLM 推理（默认会话）。 */
  public LlmResult continueToolLoop(
      Agent agent,
      ResolvedConfig config,
      List<ChatMessage> messages,
      List<Map<String, Object>> llmTools,
      TokenUsage carriedUsage,
      String lastModel,
      int startRound)
      throws Exception {
    return continueToolLoop(
        agent,
        config,
        messages,
        llmTools,
        carriedUsage,
        lastModel,
        startRound,
        AgentMemoryService.DEFAULT_SESSION_ID,
        null);
  }

  /**
   * 从「已恢复的会话中间态」继续 LLM 推理。
   *
   * <p>与首轮不同：历史流水在首轮已经写过，这里不再重复写 user 消息； 但语义记忆仍然要跟着这一轮的结论更新（需求3/4）。
   *
   * @param memorySessionId 语义记忆所属会话
   * @param originalQuery 用户最初的提问，作为语义记忆的「用户语义」
   */
  public LlmResult continueToolLoop(
      Agent agent,
      ResolvedConfig config,
      List<ChatMessage> messages,
      List<Map<String, Object>> llmTools,
      TokenUsage carriedUsage,
      String lastModel,
      int startRound,
      String memorySessionId,
      String originalQuery)
      throws Exception {
    boolean useMemory = agent.isMemoryEnabled() && config.memoryEnabled();
    // 恢复时 usedTools 从 agent 当前的 tools 重新计算（避免 AgentRegistry 变动后不一致）
    var metas = toolFactory.getToolsForAgent(agent.getName(), namesOf(agent.getTools()));
    List<String> usedTools = metas.stream().map(ToolMeta::funcName).toList();
    // 会话里缓存的 llmTools 可能是技能重载前的快照，按当前配置刷新一遍
    List<Map<String, Object>> resumeTools = new ArrayList<>(llmTools);
    skillService.enrichAgentTools(agent.getName(), resumeTools);
    Turn turn =
        new Turn(
            memorySessionId == null ? AgentMemoryService.DEFAULT_SESSION_ID : memorySessionId,
            null,
            originalQuery,
            List.of(), /*firstTurn*/
            false);
    return runToolLoop(
        agent,
        turn,
        config,
        messages,
        resumeTools,
        usedTools,
        carriedUsage,
        lastModel,
        startRound,
        useMemory,
        false);
  }

  /**
   * 工具调用循环：可被 {@link #runWithToolsResult} 首次启动，也可被 {@link #continueToolLoop} 恢复重入。
   *
   * <p>遇到任一 FRONTEND 工具时立即返回，把当前中间态（messages / config / llmTools / usage / round） 交给上层存入
   * Redis，待前端回喂后再由 {@link #continueToolLoop} 接入。
   */
  /**
   * Plan-and-Execute 模式： 1. 一次性让模型规划所有工具调用（不生成回答） 2. 执行所有工具 3. 把工具结果 + 原始意图喂给总结 Agent，生成最终回答
   *
   * <p>适用于配置了 handoff-to 的 Agent：专业 Agent 只跑工具，总结 Agent 生成回答
   */
  public LlmResult runToolsAndSummarize(
      Agent planningAgent,
      Agent summaryAgent,
      String intent,
      List<ContentPart> attachments,
      String memorySessionId)
      throws Exception {
    // 1. 构建规划上下文
    String planningPrompt = buildPlanningPrompt(intent);
    Turn turn =
        new Turn(
            memorySessionId, null, intent, attachments == null ? List.of() : attachments, true);
    ResolvedConfig config = modelRouter.select(planningAgent.getConfigKey());
    boolean useMemory = planningAgent.isMemoryEnabled() && config.memoryEnabled();
    List<ChatMessage> messages = buildMessageList(planningAgent, turn, useMemory, config);

    var metas =
        toolFactory.getToolsForAgent(planningAgent.getName(), namesOf(planningAgent.getTools()));
    List<Map<String, Object>> llmTools = new ArrayList<>(toolFactory.convertToLlmTools(metas));
    skillService.enrichAgentTools(planningAgent.getName(), llmTools);
    List<String> usedTools = metas.stream().map(ToolMeta::funcName).toList();

    // 2. 第一次 LLM 调用：获取工具调用计划（不带工具执行，只拿 plan）
    // 这里直接用 requestExecutor 拿到原始响应，解析 tool_calls
    ChatResponse planResp = requestExecutor.chat(config, messages, llmTools);
    TokenUsage totalUsage = LlmRequestExecutor.toUsage(planResp.usage());
    String model = config.model();

    // 提取工具调用
    ChatMessage assistantMsg = planResp.choices().getFirst().message();
    if (assistantMsg.toolCalls() == null || assistantMsg.toolCalls().isEmpty()) {
      // 模型没给工具调用，直接用总结 Agent 生成回答
      String summaryPrompt = buildSummaryPrompt(intent, List.of("模型未识别出需要调用的工具"));
      LlmResult finalResult =
          simpleChatResult(
              summaryAgent.getConfigKey(), buildSummarySystemPrompt(summaryAgent), summaryPrompt);
      totalUsage = totalUsage.add(finalResult.usage());
      return LlmResult.of(finalResult.text(), finalResult.model(), totalUsage, List.of());
    }

    // 3. 执行所有工具调用
    ToolRound toolRound =
        invokeToolRoundInternal(
            planningAgent,
            assistantMsg.toolCalls(),
            new HashSet<>(),
            new HashMap<>(),
            new ArrayList<>(),
            memorySessionId,
            0);
    List<String> toolResults = toolRound.results();

    // 检查是否有 FRONTEND 工具需要暂停
    if (!toolResults.isEmpty()) {
      // 简化：如果有工具结果，继续总结；实际 FRONTEND 由 ReAct 循环处理
    }

    // 4. 总结 Agent 生成最终回答
    String summaryPrompt = buildSummaryPrompt(intent, toolResults);
    LlmResult finalResult =
        simpleChatResult(
            summaryAgent.getConfigKey(), buildSummarySystemPrompt(summaryAgent), summaryPrompt);
    totalUsage = totalUsage.add(finalResult.usage());
    return LlmResult.of(finalResult.text(), finalResult.model(), totalUsage, List.of());
  }

  private String buildPlanningPrompt(String intent) {
    return "用户意图：" + intent + "\n\n" + "请分析需要调用哪些工具，直接输出工具调用。不要生成任何正文回答。" + "如果不需要工具，直接返回空工具列表。";
  }

  private String buildSummaryPrompt(String intent, List<String> toolResults) {
    StringBuilder sb = new StringBuilder();
    sb.append("用户意图：").append(intent).append("\n\n");
    sb.append("工具执行结果：\n");
    for (int i = 0; i < toolResults.size(); i++) {
      sb.append("工具 ").append(i + 1).append(":\n").append(toolResults.get(i)).append("\n\n");
    }
    sb.append("请根据以上工具执行结果，生成给用户看的最终回答。要求：\n")
        .append("1. 直接回答用户问题，不要说\"根据工具结果\"\n")
        .append("2. 数据不全/报错时说明原因并给建议\n")
        .append("3. 简洁专业\n");
    return sb.toString();
  }

  private String buildSummarySystemPrompt(Agent summaryAgent) {
    String custom = summaryAgent.getSystemPrompt();
    if (custom != null && !custom.isBlank()) {
      return custom.strip();
    }
    return "你是"
        + summaryAgent.getDescription()
        + "，负责根据工具执行结果生成最终回答。\n"
        + "核心原则：直接回答用户问题，数据不全时说明原因并给建议。\n"
        + "禁止输出模型身份介绍。\n"
        + "现在请根据提供的工具执行结果，生成给用户看的最终回答。";
  }

  // ========== 单次执行：一次 LLM 调用 + 工具执行 + 回到自身继续，直到拿到终答 ==========
  private LlmResult runToolLoop(
      Agent agent,
      Turn turn,
      ResolvedConfig config,
      List<ChatMessage> messages,
      List<Map<String, Object>> llmTools,
      List<String> usedTools,
      TokenUsage carriedUsage,
      String startModel,
      int startRound,
      boolean useMemory,
      boolean toolsOnly)
      throws Exception {
    TokenUsage totalUsage = carriedUsage;
    String lastModel = startModel;
    List<PendingToolCall> pending = new ArrayList<>();
    int maxRounds = maxToolRounds();
    // 本次提问内已经真正执行过的工具调用签名，用来拦住「同参数反复调同一个工具」的空转
    Set<String> executedCalls = executedSignaturesOf(messages);
    // 每个工具本次提问内被调了几次（含换了参数的），挡住「换个参数但本质同一次查询」的循环
    Map<String, Integer> callsPerTool = executedToolCountsOf(messages);
    int blankRetries = 0;
    int round = startRound;

    // 状态驱动：在单次 runToolLoop 调用内完成「LLM→工具→LLM→…→终答」的闭环
    while (round < maxRounds) {
      // P0 Harness: 触发 PRE_LLM_CALL
      HookContext preLlmCtx = new HookContext(agent, turn.sessionId(), round);
      preLlmCtx.setMessages(messages);
      preLlmCtx.setLlmConfig(config);
      preLlmCtx.setLlmTools(llmTools);
      hookRegistry.firePreLlmCall(preLlmCtx);
      messages = preLlmCtx.getMessages();
      llmTools = preLlmCtx.getLlmTools();

      // P0 Harness: 上下文压缩（在发送前检查）
      messages = contextCompactService.compactIfNeeded(messages, config);

      // P0 Harness: 附加 Todo 状态到 user 消息（如果有待办）
      messages = appendTodoContext(messages, turn.sessionId());
      // 发起LLM Tools 工具调用请求
      ChatAttempt attempt = requestWithFallback(agent, config, messages, llmTools, round, false);
      config = attempt.config();
      ChatResponse resp = attempt.response();
      lastModel = config.model();
      totalUsage = totalUsage.add(LlmRequestExecutor.toUsage(resp.usage()));
      ChatMessage assistantMsg = resp.choices().getFirst().message();
      String finishReason = resp.choices().getFirst().finishReason();

      boolean hasText =
          assistantMsg.content() != null && !assistantMsg.content().toString().isBlank();
      boolean hasToolCalls =
          assistantMsg.toolCalls() != null && !assistantMsg.toolCalls().isEmpty();

      // P0 Harness: 触发 POST_LLM_CALL
      HookContext postLlmCtx = new HookContext(agent, turn.sessionId(), round);
      postLlmCtx.setLlmResponse(resp);
      hookRegistry.firePostLlmCall(postLlmCtx);

      // 情况1：要求调用工具 → 执行工具，然后把结果写进 messages，继续下一轮问模型
      if (hasToolCalls) {
        if (hasText) {
          log.info(
              "🔀 Agent[{}] 第 {} 轮同时返回了正文与工具调用，按工具优先处理（正文长度 {} 字）",
              agent.getName(),
              round,
              assistantMsg.content().toString().trim().length());
        }
        messages.add(assistantMsg);
        ToolRound toolRound =
            invokeToolRound(
                agent,
                assistantMsg.toolCalls(),
                executedCalls,
                callsPerTool,
                pending,
                turn.sessionId());
        List<String> results = toolRound.results();

        // 如果本轮有需前端执行的工具调用，暂停推理等待前端回喂
        if (!pending.isEmpty()) {
          List<String> frontendTools = pending.stream().map(PendingToolCall::name).toList();
          log.info(
              "⏸️ Agent[{}] 本轮包含 {} 个前端工具调用，暂停推理等待前端回喂 (round={}, session={})",
              agent.getName(),
              pending.size(),
              round,
              turn.sessionId());
          if (useMemory) {
            semanticMemoryService.markProcessing(
                turn.sessionId(), agent.getName(), "等待前端执行工具: " + String.join(", ", frontendTools));
          }
          LlmResult.PauseState pauseState =
              new LlmResult.PauseState(
                  config,
                  List.copyOf(messages),
                  List.copyOf(llmTools),
                  usedTools == null ? List.of() : List.copyOf(usedTools),
                  totalUsage,
                  lastModel,
                  round + 1,
                  turn.userQuery());
          return LlmResult.ofPaused("", lastModel, totalUsage, pending, pauseState, messages);
        }

        List<ToolCall> calls = assistantMsg.toolCalls();
        for (int i = 0; i < calls.size(); i++) {
          log.info(
              "🔧 工具 {}({}) => {}",
              calls.get(i).function().name(),
              calls.get(i).function().arguments(),
              abbreviate(results.get(i)));
          // P0 Harness: 触发 POST_TOOL_USE
          HookContext postToolCtx = new HookContext(agent, turn.sessionId(), round);
          postToolCtx.setToolCall(calls.get(i));
          postToolCtx.setToolOutcome(ToolOutcome.ok(results.get(i)));
          hookRegistry.firePostToolUse(postToolCtx);
          messages.add(new ChatMessage("tool", results.get(i), calls.get(i).id()));
        }

        // 本轮工具全部是「不可重试」的失败，强制收尾问模型给最终回答
        if (toolRound.allTerminal()) {
          return wrapUpAfterTerminalTools(
              agent, turn, config, useMemory, lastModel, totalUsage, pending, messages);
        }
        // toolsOnly 模式：工具执行完直接返回，不做总结
        if (toolsOnly) {
          log.info("🛑 toolsOnly 模式：工具执行完毕，直接返回工具结果，不做最终总结 (session={})", turn.sessionId());
          StringBuilder toolSummary = new StringBuilder();
          for (String result : results) {
            toolSummary.append(result).append("\n");
          }
          return LlmResult.of(toolSummary.toString(), lastModel, totalUsage, pending, messages);
        }
        // 工具执行成功，把结果写进 messages，继续下一轮问模型（round++ 由 while 控制）
        round++;
        continue;
      }

      // 情况2：只有正文 → 终答，写记忆并返回
      if (hasText) {
        String content = assistantMsg.content().toString().trim();
        if (useMemory) {
          content = saveMemory(agent, turn, config, content);
        }
        return LlmResult.of(content, lastModel, totalUsage, pending, messages);
      }

      // 情况3：既无正文也无工具调用。部分供应商会把内容全写进 reasoning_content、正文交空，
      // 先催一次；还是不回正文就走统一降级出口（以前这里直接抛「达到最大轮次」，文案误导人）
      if (blankRetries < BLANK_ANSWER_RETRIES) {
        blankRetries++;
        log.warn(
            "⚠️ Agent[{}] 第 {} 轮既没返回正文也没发起工具调用（finish_reason={}），补提示重试一次",
            agent.getName(),
            round,
            finishReason);
        messages.add(new ChatMessage("user", "（系统提示）上一条回答正文为空。请直接把要给用户看的中文正文写出来，不要写进思考里。"));
        round++;
        continue;
      }
      return degradeToAnswer(
          agent,
          turn,
          config,
          useMemory,
          lastModel,
          totalUsage,
          pending,
          messages,
          "模型连续 " + (BLANK_ANSWER_RETRIES + 1) + " 次没有返回正文");
    }
    // 兜底：极少数情况撞上上限（正常流程不会走到这里）
    return degradeToAnswer(
        agent,
        turn,
        config,
        useMemory,
        lastModel,
        totalUsage,
        pending,
        messages,
        "工具调用达到最大轮次(" + maxRounds + ")仍未得到最终回答");
  }

  /** 一次模型请求（可能已经切到了备用模型） */
  private record ChatAttempt(ResolvedConfig config, ChatResponse response) {}

  /**
   * 发一次模型请求；失败时按重试序列兜底。
   *
   * <p>重试序列：先 {@code llm.fallback-models} 首选（如 openrouter/free），再回切请求前记录的 原模型。次数由 {@code
   * llm.retry-max-attempts} 控制（默认 2）。以前备用模型配置形同虚设： 主模型不在 fallback 列表里时 {@code nextFallback} 返回
   * null，一次超时就把「处理失败」甩给用户。
   *
   * @param noTools true = 不带 tools 发请求（收尾用，模型不可能再要求调用工具）
   */
  private ChatAttempt requestWithFallback(
      Agent agent,
      ResolvedConfig config,
      List<ChatMessage> messages,
      List<Map<String, Object>> tools,
      int round,
      boolean noTools)
      throws Exception {
    Exception lastError = null;
    try {
      ChatResponse resp = callModel(config, messages, tools, noTools);
      return new ChatAttempt(config, resp);
    } catch (Exception e) {
      lastError = e;
    }

    // 请求前把原模型记入重试序列（回切用），备用模型失败后再用原模型请求一次。
    List<ResolvedConfig> retries =
        buildRetryConfigs(
            config,
            props.getFallbackModels(),
            props.getRetryMaxAttempts(),
            resolveFallbackConfig(config));
    for (int i = 0; i < retries.size(); i++) {
      ResolvedConfig retryConfig = retries.get(i);
      log.warn(
          "⚠️ Agent[{}] 第 {} 轮 model={} 请求失败（{}），第 {}/{} 次重试切 model={}",
          agent.getName(),
          round,
          config.model(),
          briefError(lastError),
          i + 1,
          retries.size(),
          retryConfig.model());
      try {
        ChatResponse resp = callModel(retryConfig, messages, tools, noTools);
        return new ChatAttempt(retryConfig, resp);
      } catch (Exception e) {
        lastError = e;
      }
    }
    throw lastError;
  }

  /** 发一次模型请求（带或不带工具）。 */
  private ChatResponse callModel(
      ResolvedConfig config,
      List<ChatMessage> messages,
      List<Map<String, Object>> tools,
      boolean noTools)
      throws Exception {
    return noTools
        ? requestExecutor.chat(config, messages)
        : requestExecutor.chat(config, messages, tools);
  }

  /** 根据 llm.fallback.* 构造跨供应商备用配置；未配置 model 时返回 null（退回同网关换名）。 */
  private ResolvedConfig resolveFallbackConfig(ResolvedConfig original) {
    AgentConfigProperties.Fallback fb = props.getFallback();
    if (fb == null || fb.getModel() == null || fb.getModel().isBlank()) {
      return null;
    }
    String baseUrl = notBlank(fb.getBaseUrl()) ? fb.getBaseUrl() : original.baseUrl();
    String apiKey = notBlank(fb.getApiKey()) ? fb.getApiKey() : original.apiKey();
    return new ResolvedConfig(
        baseUrl,
        apiKey,
        fb.getModel(),
        original.temperature(),
        original.maxTokens(),
        original.memoryEnabled(),
        original.contextWindow());
  }

  private static boolean notBlank(String value) {
    return value != null && !value.isBlank();
  }

  /**
   * 构造重试模型序列（不含原模型本身的首请求）：备用模型 + 回切原模型。 次数受 {@code llm.retry-max-attempts} 限制；优先用跨供应商 fallback
   * 配置，否则退回同网关换模型名。
   */
  static List<ResolvedConfig> buildRetryConfigs(
      ResolvedConfig original,
      List<String> fallbacks,
      int retryMaxAttempts,
      ResolvedConfig fallbackConfig) {
    int maxAttempts = Math.max(0, retryMaxAttempts);
    List<ResolvedConfig> retries = new ArrayList<>(maxAttempts);
    if (fallbackConfig != null && !fallbackConfig.model().equals(original.model())) {
      retries.add(fallbackConfig);
    } else if (fallbackConfig == null && fallbacks != null) {
      for (String model : fallbacks) {
        if (model != null && !model.isBlank() && !model.equals(original.model())) {
          retries.add(copyWithModel(original, model));
          break;
        }
      }
    }
    // 回切原模型：排在备用模型之后，保证「备用失败 → 原模型再试一次」。
    if (retries.size() < maxAttempts && !retries.contains(original)) {
      retries.add(original);
    }
    if (retries.size() > maxAttempts) {
      return new ArrayList<>(retries.subList(0, maxAttempts));
    }
    return retries;
  }

  /**
   * 复用原请求的连接与参数，仅替换模型名（同网关换名回退，供 llm.fallback.model 未配置时使用）。 约束：fallback-models 配的模型必须在此 baseUrl
   * 上真实可用；跨供应商回退走 resolveFallbackConfig。
   */
  private static ResolvedConfig copyWithModel(ResolvedConfig config, String model) {
    return new ResolvedConfig(
        config.baseUrl(),
        config.apiKey(),
        model,
        config.temperature(),
        config.maxTokens(),
        config.memoryEnabled(),
        config.contextWindow());
  }

  /**
   * 本轮工具全部「不可重试」时的收尾：不带工具再问一次（模型没法再要求调工具）， 让它把已知情况讲清楚；这一步也失败就走 {@link #degradeToAnswer}，绝不把异常甩给用户。
   */
  private LlmResult wrapUpAfterTerminalTools(
      Agent agent,
      Turn turn,
      ResolvedConfig config,
      boolean useMemory,
      String lastModel,
      TokenUsage totalUsage,
      List<PendingToolCall> pending,
      List<ChatMessage> messages)
      throws Exception {
    log.warn(
        "🛑 Agent[{}] 本轮工具全部不可重试，停止工具循环，强制收尾给用户可读回答 (session={})",
        agent.getName(),
        turn.sessionId());
    messages.add(
        new ChatMessage(
            "user",
            "（系统提示）上面这些工具结果都明确表示「再试也不会有新信息」。"
                + "现在不要再要求调用任何工具，直接用已经拿到的信息回答用户："
                + "讲清楚哪一步没成功、原因是什么、用户可以提供什么信息或换个什么做法。用中文，简洁。"));
    try {
      ChatAttempt attempt =
          requestWithFallback(agent, config, messages, List.of(), maxToolRounds(), true);
      totalUsage = totalUsage.add(LlmRequestExecutor.toUsage(attempt.response().usage()));
      String content = ModelText.content(attempt.response());
      if (content.isBlank()) {
        return degradeToAnswer(
            agent,
            turn,
            attempt.config(),
            useMemory,
            attempt.config().model(),
            totalUsage,
            pending,
            messages,
            "工具全部不可重试，且收尾请求没回正文");
      }
      if (useMemory) {
        content = saveMemory(agent, turn, attempt.config(), content);
      }
      return LlmResult.of(content, attempt.config().model(), totalUsage, pending, messages);
    } catch (Exception e) {
      log.error("❌ Agent[{}] 收尾请求也失败了: {}", agent.getName(), briefError(e), e);
      return degradeToAnswer(
          agent,
          turn,
          config,
          useMemory,
          lastModel,
          totalUsage,
          pending,
          messages,
          "工具不可重试，收尾请求也失败了（" + briefError(e) + "）");
    }
  }

  /** 异常摘要：压成一行、最多 120 字，供日志与降级文案使用 */
  private static String briefError(Exception e) {
    String msg = e.getMessage();
    String oneLine = msg == null ? "" : msg.replace('\r', ' ').replace('\n', ' ').trim();
    return e.getClass().getSimpleName() + (oneLine.isEmpty() ? "" : ": " + preview(oneLine, 120));
  }

  /**
   * 唯一的不可收敛出口：一律给用户一段可读的话 + 已有信息，而不是抛异常让上层报「处理失败」。
   *
   * <p>不管原因是超轮次、工具预算耗尽还是模型不回正文，行为完全一致： 记异常日志与异常记录 → 把这段回答写进记忆（下一轮模型能看到自己卡在哪）→ 返回。
   */
  private LlmResult degradeToAnswer(
      Agent agent,
      Turn turn,
      ResolvedConfig config,
      boolean useMemory,
      String lastModel,
      TokenUsage totalUsage,
      List<PendingToolCall> pending,
      List<ChatMessage> messages,
      String reason)
      throws Exception {
    log.warn(
        "🛑 Agent[{}] 本次提问不可收敛，走统一降级出口: session={} 原因={}",
        agent.getName(),
        turn.sessionId(),
        reason);
    if (useMemory) {
      semanticMemoryService.markException(turn.sessionId(), agent.getName(), "工具调用循环", reason);
    }
    String answer = "这次没能查出确定结果（" + reason + "）。";
    String lastToolResult = lastToolResultOf(messages);
    if (lastToolResult != null) {
      answer = answer + "\n最后一次工具查到的信息：\n" + preview(lastToolResult, 300);
    }
    answer = answer + "\n请补充一下具体信息（比如城市全名），或换个说法再问一次。";
    if (useMemory) {
      saveMemory(agent, turn, config, answer);
    }
    return LlmResult.of(answer, lastModel, totalUsage, pending, messages);
  }

  /** 取最后一条 tool 消息的内容（降级时把已有信息回给用户的价值最大的那一段） */
  private static String lastToolResultOf(List<ChatMessage> messages) {
    for (int i = messages.size() - 1; i >= 0; i--) {
      ChatMessage msg = messages.get(i);
      if ("tool".equals(msg.role()) && msg.content() != null) {
        return String.valueOf(msg.content());
      }
    }
    return null;
  }

  /**
   * 生成当前状态摘要，供 GoalJudge 判断目标进度。
   *
   * <p>取最近 3 条 assistant 消息的文本部分，最多 500 字。
   */
  private static String summarizeStatus(List<ChatMessage> messages) {
    StringBuilder sb = new StringBuilder();
    int count = 0;
    for (int i = messages.size() - 1; i >= 0 && count < 3; i--) {
      ChatMessage msg = messages.get(i);
      if ("assistant".equals(msg.role()) && msg.content() != null) {
        String c = String.valueOf(msg.content());
        if (!c.isBlank()) {
          if (sb.length() > 0) sb.append("\n");
          sb.append(c);
          count++;
        }
      }
    }
    return sb.length() > 500 ? sb.substring(0, 500) + "..." : sb.toString();
  }

  /** 工具调用循环上限（配了正数就用配置值，否则用内置默认） */
  private int maxToolRounds() {
    int configured = props.getTool() == null ? 0 : props.getTool().getMaxRounds();
    return configured > 0 ? configured : DEFAULT_MAX_TOOL_ROUNDS;
  }

  /** 是否拦截重复工具调用（默认开启） */
  private boolean duplicateCallBlocked() {
    return props.getTool() == null || props.getTool().isBlockDuplicateCalls();
  }

  /**
   * 执行一轮里的工具调用，并挡住重复调用。
   *
   * <p>大模型遇到「工具让它选一个」这类结果时，常见反应是拿完全相同的参数再调一次 （如 {@code queryWeather(city=zhuhai)} 连发 6
   * 次），参数没变、结果也不可能变， 纯粹浪费轮次和 token。这里对同一提问内的 {@code (工具名 + 参数)} 签名去重：
   * 第二次起不再执行工具，直接把拦截提示回喂给大模型，让它要么结束本轮去问用户， 要么换参数。
   *
   * @return 与 toolCalls 一一对应的结果，外加「本轮是否全部不可重试」
   */
  /** P0 Harness: 带 session 的工具调用入口，用于权限检查和钩子触发 */
  private ToolRound invokeToolRound(
      Agent agent,
      List<ToolCall> toolCalls,
      Set<String> executedCalls,
      Map<String, Integer> callsPerTool,
      List<PendingToolCall> pending,
      String sessionId) {
    return invokeToolRoundInternal(
        agent, toolCalls, executedCalls, callsPerTool, pending, sessionId, 0);
  }

  private ToolRound invokeToolRound(
      Agent agent,
      List<ToolCall> toolCalls,
      Set<String> executedCalls,
      Map<String, Integer> callsPerTool,
      List<PendingToolCall> pending) {
    return invokeToolRoundInternal(agent, toolCalls, executedCalls, callsPerTool, pending, null, 0);
  }

  private ToolRound invokeToolRoundInternal(
      Agent agent,
      List<ToolCall> toolCalls,
      Set<String> executedCalls,
      Map<String, Integer> callsPerTool,
      List<PendingToolCall> pending,
      String sessionId,
      int baseRound) {
    List<ToolOutcome> results = new ArrayList<>(toolCalls.size());
    List<ToolCall> fresh = new ArrayList<>();
    List<Integer> freshAt = new ArrayList<>();
    int budget = maxCallsPerTool();

    for (int i = 0; i < toolCalls.size(); i++) {
      ToolCall call = toolCalls.get(i);
      String signature = signatureOf(call);
      String toolName = call.function().name();
      // 前端执行的工具不参与去重：它的结果靠前端回喂，同参数再发一次可能是前端的驱动方式
      boolean frontend = toolName != null && isFrontendTool(toolName);
      int used = callsPerTool.getOrDefault(toolName, 0);
      if (!frontend && budget > 0 && used >= budget) {
        // 超预算 = 再试也不会有新信息，标成不可重试，让上层直接收尾回答
        results.add(
            ToolOutcome.terminal(
                "⚠️ 一次提问里 "
                    + toolName
                    + " 已经调了 "
                    + used
                    + " 次，本次不再执行。"
                    + "请直接用已有结果回答用户；信息不够就把已查到的内容和需要用户补充的问题一起说出来，"
                    + "不要继续试新参数。"));
        log.warn(
            "🚫 Agent[{}] 工具 {} 调用次数达上限({})，本次不再执行 (args={})",
            agent.getName(),
            toolName,
            budget,
            call.function().arguments());
        continue;
      }
      if (!duplicateCallBlocked() || frontend || executedCalls.add(signature)) {
        // P0 Harness: 权限检查 + PRE_TOOL_USE 钩子
        if (sessionId != null) {
          // 传入真实参数：权限规则需要看参数才能判断（危险命令、写入路径、实体标识都依赖参数），
          // 传 null 会让这些规则拿不到值甚至抛 NPE。
          Map<String, Object> toolArgs = parseToolArgs(call.function().arguments());
          PermissionVerdict verdict =
              permissionService.checkVerdict(agent.getName(), toolName, toolArgs);
          if (verdict.decision() == PermissionDecision.DENY) {
            // 拒绝理由要回喂给模型，它才知道该怎么纠正（例如先去查证工具查真实实体标识）
            String denyMessage =
                verdict.reason() == null || verdict.reason().isBlank()
                    ? "🚫 权限拒绝: 工具 '" + toolName + "' 被权限策略拦截"
                    : "🚫 " + verdict.reason();
            results.add(ToolOutcome.terminal(denyMessage));
            log.warn("🚫 Agent[{}] 工具 {} 被权限拒绝", agent.getName(), toolName);
            continue;
          }
          if (verdict.decision() == PermissionDecision.ASK_USER) {
            results.add(ToolOutcome.terminal("⏸️ 需要用户确认: 工具 '" + toolName + "' 需要人工授权"));
            log.info("⏸️ Agent[{}] 工具 {} 需要用户确认", agent.getName(), toolName);
            continue;
          }
          // PRE_TOOL_USE 钩子
          HookContext preToolCtx = new HookContext(agent, sessionId, baseRound + i);
          preToolCtx.setToolCall(call);
          hookRegistry.firePreToolUse(preToolCtx);
        }
        results.add(null);
        fresh.add(call);
        freshAt.add(i);
        callsPerTool.merge(toolName, 1, Integer::sum);
        continue;
      }
      results.add(duplicateHint(call));
      log.warn(
          "🚫 Agent[{}] 重复调用工具 {}({})：与之前的调用参数完全一致，已拦截，不再执行工具",
          agent.getName(),
          toolName,
          call.function().arguments());
    }

    if (!fresh.isEmpty()) {
      List<ToolOutcome> invoked = toolFactory.invokeAllOutcomes(fresh, pending);
      for (int i = 0; i < freshAt.size(); i++) {
        results.set(
            freshAt.get(i), invoked.get(i).withText(capResult(invoked.get(i).textOrEmpty())));
      }
    }
    List<String> texts = new ArrayList<>(results.size());
    boolean allTerminal = !results.isEmpty();
    for (ToolOutcome outcome : results) {
      ToolOutcome used = outcome == null ? ToolOutcome.error("工具无返回") : outcome;
      texts.add(used.textOrEmpty());
      allTerminal &= used.terminate();
    }
    if (allTerminal) {
      log.warn("🛑 Agent[{}] 本轮 {} 个工具结果全部不可重试，准备直接收尾回答", agent.getName(), texts.size());
    }
    return new ToolRound(texts, allTerminal);
  }

  /**
   * 一轮工具调用的结果：回喂文本 + 「本轮是否所有结果都不可重试」。
   *
   * <p>全部 terminate 才掐循环（照搬 pi agent 的批内规则 shouldTerminateToolBatch）： 一批里只要有一个工具拿到了数据，就还有继续推理的价值。
   */
  private record ToolRound(List<String> results, boolean allTerminal) {}

  /** 从已有消息里重建「执行过的工具调用签名」（前端回喂恢复重入时也能延续拦截） */
  private Set<String> executedSignaturesOf(List<ChatMessage> messages) {
    Set<String> signatures = new HashSet<>();
    for (ChatMessage msg : messages) {
      if (msg.toolCalls() == null) {
        continue;
      }
      for (ToolCall call : msg.toolCalls()) {
        signatures.add(signatureOf(call));
      }
    }
    return signatures;
  }

  /** P0 Harness: 将 Todo 状态附加到 user 消息中（如果有待办事项） */
  private List<ChatMessage> appendTodoContext(List<ChatMessage> messages, String sessionId) {
    if (sessionId == null || todoManager == null) return messages;
    List<TodoItem> todos = todoManager.getTodos(sessionId);
    if (todos.isEmpty()) return messages;
    String todoStr = todoManager.render(sessionId);
    // 在 user 消息前插入一个 system 提示，让模型知道当前任务状态
    List<ChatMessage> enriched = new ArrayList<>(messages);
    enriched.add(new ChatMessage("system", "【当前任务进度】\n" + todoStr + "\n请根据当前进度继续完成任务。"));
    return enriched;
  }

  /** 从已有消息里重建「每个工具被调了几次」（前端回喂恢复重入时也能延续限制） */
  private Map<String, Integer> executedToolCountsOf(List<ChatMessage> messages) {
    Map<String, Integer> counts = new java.util.HashMap<>();
    for (ChatMessage msg : messages) {
      if (msg.toolCalls() == null) {
        continue;
      }
      for (ToolCall call : msg.toolCalls()) {
        counts.merge(call.function().name(), 1, Integer::sum);
      }
    }
    return counts;
  }

  /** 一次提问内同一个工具最多调几次（0 或负数 = 不限制） */
  private int maxCallsPerTool() {
    return props.getTool() == null ? 3 : props.getTool().getMaxCallsPerTool();
  }

  /**
   * 单条工具结果回喂给大模型前的长度闸门。
   *
   * <p>dev 的日志配置是「不截断」，所以这里不能复用 {@code LogText.cut}（它会把 1 万多字的 天气 JSON 原样放行）；超过上限就截断并告诉模型「后面没了」。
   */
  private String capResult(String text) {
    int max = props.getTool() == null ? 0 : props.getTool().getMaxResultChars();
    if (max <= 0 || text == null || text.length() <= max) {
      return text;
    }
    log.warn("✂️ 工具结果 {}字 超过上限 {}，已截断后回喂大模型（避免上下文被单个工具撑爆）", text.length(), max);
    return preview(text, max) + "\n…（结果过长已截断，请只按上面的内容回答，不要再调工具要更多）";
  }

  /** 与日志配置无关的硬截断，给用户看的降级文案也用它 */
  private static String preview(String text, int maxChars) {
    if (text == null || text.length() <= maxChars) {
      return text;
    }
    return text.substring(0, maxChars) + "…";
  }

  /** 该工具是否由前端执行（拿不到定义时按后端处理，不拦截） */
  private boolean isFrontendTool(String toolName) {
    var def = toolFactory.get(toolName);
    return def != null && def.executor() == com.yangyun.llmai.ai.tool.ToolExecutor.FRONTEND;
  }

  /** 调用签名 = 工具名 + 参数规范化后的 JSON（键序无关） */
  private String signatureOf(ToolCall call) {
    return call.function().name() + "|" + canonicalArgs(call.function().arguments());
  }

  /** 参数 JSON 规范化：解析失败时退回去空白的原文，保证不抛异常 */
  private String canonicalArgs(String argsJson) {
    if (argsJson == null || argsJson.isBlank()) {
      return "{}";
    }
    try {
      Map<String, Object> parsed =
          objectMapper.readValue(
              argsJson,
              new com.fasterxml.jackson.core.type.TypeReference<
                  java.util.TreeMap<String, Object>>() {});
      return objectMapper.writeValueAsString(parsed);
    } catch (Exception e) {
      return argsJson.trim();
    }
  }

  /** 拦截提示：告诉大模型「再调一次也不会有新结果」，并给出正确的下一步 */
  private static ToolOutcome duplicateHint(ToolCall call) {
    // 重复调用 = 再试也不会有新信息，标成不可重试
    return ToolOutcome.terminal(
        "⚠️ 你已经用完全相同的参数调用过 "
            + call.function().name()
            + "，重复调用不会得到新结果。请二选一："
            + "①如果上次结果以【需要用户选择】开头，请把那些候选用中文列给用户、请他回复编号，然后直接结束本轮回答；"
            + "②如果上次结果已经够用（如以【查询地点】开头），请据此回答用户；"
            + "③确实要换地点，请改参数（如换 city 拼写、带上 seq 或 admin1）后再调用。");
  }

  /** 结构化返回：让大模型输出 JSON 并反序列化为目标类型（POJO） */
  public <T> T chatForType(Agent agent, String userPrompt, Class<T> returnType) throws Exception {
    LlmResult result = runWithToolsResult(agent, userPrompt);
    return objectMapper.readValue(extractJson(result.text()), returnType);
  }

  // ==================== 记忆 ====================

  /**
   * 一轮回答结束后落记忆： 需求3（模型回带的本轮语义累加进会话记忆）+ 需求4（没回带时原文兜底 + 异步提炼）+ 历史流水。
   *
   * <p>兼容一种模型常见偏差：只回带了 {@code <semantic_memory>} 块、标签外没写正文。
   * 这时剥完标签正文为空，上层会误报「无法处理」，所以这里用本轮语义记忆兜底出一段回答。
   *
   * @return 剥掉语义记忆标签后的正文（正文为空时用本轮语义记忆兜底）
   */
  private String saveMemory(Agent agent, Turn turn, ResolvedConfig config, String rawAnswer) {
    SemanticMemoryService.ApplyResult applied =
        semanticMemoryService.applyReply(
            turn.sessionId(), agent.getName(), turn.userQuery(), rawAnswer);
    String answer = applied.answer() == null ? "" : applied.answer().trim();
    if (answer.isEmpty()) {
      answer =
          semanticMemoryService.answerFromMemory(
              turn.sessionId(), agent.getName(), turn.userQuery(), rawAnswer);
    }

    // 为异步捕获创建最终副本
    final String finalAnswer = answer;
    final SemanticMemoryService.ApplyResult finalApplied = applied;
    final boolean isFirstTurn = turn.firstTurn();
    final String sessionId = turn.sessionId();
    final String agentName = agent.getName();
    final String userQuery = turn.userQuery();
    final ResolvedConfig finalConfig = config;
    final boolean semanticEnabled = semanticMemoryService.isEnabled();

    // 落库分两段（对应 docs/design/LLM_Memory.md 需求3/需求4）：
    //   1) 「本轮记忆」是下一轮提问的输入，必须同步写完再返回。若异步写，下一轮可能读不到：
    //      历史流水缺失 → 语义记忆为空 → 历史消息退化成滑动窗口原话；
    //      兜底语义缺失 → 下一轮没有 assistant 历史消息，多轮上下文直接断掉。
    //   2) 纯提炼的额外 LLM 调用（summarizeLater）只优化措辞，晚到不影响正确性，保持异步。
    try {
      if (isFirstTurn) {
        memoryService.append(sessionId, agentName, "user", userQuery);
        memoryService.append(sessionId, agentName, "assistant", finalAnswer);
      }

      if (!finalApplied.updated() && semanticMemoryService.isEnabled()) {
        // 模型本轮没回带语义记忆：按原文兜底落库（这一步在记忆服务内部同步完成）
        semanticMemoryService.recordFallbackRound(sessionId, agentName, userQuery, finalAnswer);
        // 兜底之后的提炼属于额外优化，异步进行，不阻塞主回答返回
        CompletableFuture.runAsync(
            () ->
                semanticMemoryService.summarizeLater(
                    sessionId, agentName, finalConfig, userQuery, finalAnswer),
            asyncExecutor);
      } else if (finalApplied.updated()) {
        log.info(
            "🧠 记忆已更新: session={} agent={} 历史流水={} 本轮语义=模型当轮回带（已累加）",
            sessionId,
            agentName,
            isFirstTurn);
      }
    } catch (Exception e) {
      log.warn(
          "⚠️ 记忆落库失败（不影响本次对话）: session={} agent={} err={}", sessionId, agentName, e.toString(), e);
    }

    return answer;
  }

  /**
   * 拼装提交给大模型的消息列表（需求2：每轮只提交三条消息）。
   *
   * <pre>
   *   system    = Agent 人设 + 技能目录 + 语义记忆协议指令（只一条）
   *   assistant = 本会话到目前为止的全部历史（用户问过什么、助手答过什么，语义累计总结，只一条）
   *   user      = 用户本轮的提问（只一条）
   * </pre>
   *
   * <p>首轮提问还没有任何历史，所以只有 system + user 两条； 工具调用循环中追加的 assistant/tool 消息不在本限（那是 function calling
   * 协议需要的）。
   *
   * <p>{@code llm.semantic-memory.enabled=false} 时退回旧的「滑动窗口历史」行为。
   */
  private List<ChatMessage> buildMessageList(
      Agent agent, Turn turn, boolean useMemory, ResolvedConfig config) {
    List<ChatMessage> messages = new ArrayList<>();
    boolean semanticMode = useMemory && semanticMemoryService.isEnabled();

    // 1) 只拼一条 system：人设 → 技能目录（官方渐进式披露第 1 层）→ 语义记忆协议指令
    StringBuilder system = new StringBuilder(textOrEmpty(agent.getSystemPrompt()));
    // 身份约束：不管响应字段怎么脱敏，模型自己在正文里报出真名就前功尽弃，所以写进提示词
    system.append("\n\n").append(ModelNames.identityGuardPrompt());
    String skillPrompt = skillService.systemPromptBlock(agent.getName());
    if (skillPrompt != null && !skillPrompt.isBlank()) {
      system.append("\n\n").append(skillPrompt);
    }
    // 上下文增强（RAG 知识片段）：人设 → 技能目录 → 检索到的知识 → 语义记忆协议
    String augmented = augmentContext(agent, turn);
    if (!augmented.isBlank()) {
      system.append("\n\n").append(augmented);
    }
    SemanticMemory semantic = null;
    if (semanticMode) {
      // 需求2：先判断系统里是否已有语义记忆（同时把轮号推进到本轮）
      semantic =
          semanticMemoryService.prepareForQuestion(
              turn.sessionId(), agent.getName(), turn.userQuery());
      String instruction = semanticMemoryService.systemInstruction(turn.sessionId());
      if (instruction != null && !instruction.isBlank()) {
        system.append("\n\n").append(instruction);
      }
    }
    messages.add(new ChatMessage("system", system.toString().trim()));

    int historyChars = 0;
    if (semanticMode) {
      // 2) 整场对话的累计语义作为一条 assistant 消息；下面再补 3) 本轮提问的 user 消息
      //
      // 读历史用 readSessionId()：它是本轮开始前的快照。不能拿 turn.sessionId() 读，
      // 否则并行派发的第 2、3 个子 Agent 会读到第 1 个刚写进去的工具结果，
      // 把“别人查到的天气”当成自己要用的数据（这就是修复前的 2217字 → 5278字 膨胀）。
      String history = semanticMemoryService.historyMessage(semantic, turn.readSessionId());
      // 统一会话、上下文共享：同 session 里其它 Agent 已确认的事实也带上（换助手不丢上下文）
      String crossAgent =
          semanticMemoryService.crossAgentContext(turn.readSessionId(), agent.getName());
      String combined;
      if (history != null && !history.isBlank()) {
        combined = crossAgent == null ? history : history + crossAgent;
      } else {
        combined = crossAgent;
      }
      if ((combined == null || combined.isBlank())) {
        // 语义记忆为空（比如应用刚重启、或这是靠 DB 记录续聊的会话）时，
        // 回退去读持久化到 MySQL 的会话流水，保证历史不被重启冲掉
        combined = persistentHistoryFallback(turn.readSessionId());
      }
      if (combined != null && !combined.isBlank()) {
        messages.add(new ChatMessage("assistant", combined));
        historyChars = combined.length();
      }
    } else if (useMemory) {
      // 语义记忆关闭时的降级路径：仍然按滑动窗口提交最近 N 轮原话
      memoryService
          .getRecentHistory(turn.sessionId(), agent.getName(), props.getMemoryMaxRounds())
          .forEach(entry -> messages.add(new ChatMessage(entry.role(), entry.content())));
    }
    if (turn.hasAttachments()) {
      messages.add(userMessage(turn));
    } else if (turn.userQuery() != null && !turn.userQuery().isBlank()) {
      messages.add(new ChatMessage("user", turn.userQuery()));
    }
    log.info(
        "🧠 提交大模型的消息结构: session={} 条数={} 角色=[{}] 历史语义={}字",
        turn.sessionId(),
        messages.size(),
        messages.stream().map(ChatMessage::role).toList(),
        historyChars);
    return messages;
  }

  /**
   * 执行全部上下文增强器，拼成一段可追加到 system 消息的文本。
   *
   * <p>单个增强器异常只记 WARN 并跳过：向量库/embedding 服务不可用时对话必须能继续， 不能因为一条知识检索把整轮问答搞挂。
   */
  private String augmentContext(Agent agent, Turn turn) {
    if (contextAugmenters.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (ContextAugmenter augmenter : contextAugmenters) {
      try {
        String block = augmenter.augment(agent, turn.userQuery(), turn.readSessionId());
        if (block != null && !block.isBlank()) {
          if (!sb.isEmpty()) {
            sb.append("\n\n");
          }
          sb.append(block);
        }
      } catch (Exception e) {
        log.warn(
            "⚠️ 上下文增强器 {} 执行失败（不影响本次对话）: agent={} err={}",
            augmenter.getClass().getSimpleName(),
            agent.getName(),
            e.toString());
      }
    }
    return sb.toString();
  }

  /**
   * 语义记忆拿不到历史时，回退读 DB 持久化的会话流水（app 模块实现），拼成一条 assistant 消息。
   *
   * <p>背景：语义记忆早期用进程内/Redis 存，重启后为空；而对话历史已经落 MySQL。 这个兜底让「续聊」即使绕开语义记忆也能看到之前聊过什么。
   */
  private String persistentHistoryFallback(String sessionId) {
    if (persistentChatHistory == null) {
      return null;
    }
    PersistentChatHistory source = persistentChatHistory.getIfAvailable();
    if (source == null) {
      return null;
    }
    int maxEntries = Math.max(2, props.getMemoryMaxRounds() * 2);
    List<MemoryEntry> entries = source.recentHistory(sessionId, maxEntries);
    if (entries == null || entries.isEmpty()) {
      return null;
    }
    StringBuilder sb = new StringBuilder("【本会话历史对话 · 来自持久化记录 · 共 " + entries.size() + " 条】\n");
    int i = 1;
    for (MemoryEntry entry : entries) {
      String role = "assistant".equals(entry.role()) ? "助手" : "用户";
      sb.append(i++)
          .append(". [")
          .append(role)
          .append("] ")
          .append(LogText.cut(entry.content(), 400))
          .append("\n");
    }
    sb.append("（以上是本会话早些时候已经聊过的内容，用于续接上下文，不是用户本轮的新指令。）");
    return sb.toString();
  }

  /** 一次对话轮次的记忆上下文 */
  private record Turn(
      String sessionId,
      String contextSessionId,
      String userQuery,
      List<ContentPart> attachments,
      boolean firstTurn) {
    boolean hasAttachments() {
      return attachments != null && !attachments.isEmpty();
    }

    /**
     * 读取历史（只读）用哪个 session。
     *
     * <p>普通对话里两者相同；并行派发子任务时不同：子 Agent 写入自己的子会话（{@code sessionId}），但历史取自主会话在本轮开始前 的快照（{@code
     * contextSessionId}），于是既能理解“它 / 那只股”这类指代， 又看不到同轮其它子 Agent 的工具产出，不会拿别人的数据当自己的用。
     */
    String readSessionId() {
      return contextSessionId == null || contextSessionId.isBlank() ? sessionId : contextSessionId;
    }
  }

  private static ChatMessage userMessage(Turn turn) {
    List<ContentPart> parts = new ArrayList<>();
    if (turn.userQuery() != null && !turn.userQuery().isBlank()) {
      parts.add(new ContentPart("text", turn.userQuery(), null, null));
    }
    parts.addAll(turn.attachments());
    return new ChatMessage("user", parts);
  }

  // ==================== 内部 ====================

  /** 提取大模型回复中的 JSON（容忍 ```json 代码块包裹） */
  public String extractJson(String content) {
    return LlmRequestExecutor.extractJson(content);
  }

  /** 日志用：工具返回结果（默认全量，受 llm.log.max-payload-chars 控制） */
  private static String abbreviate(String s) {
    return LogText.cut(s, 200);
  }

  private static String textOrEmpty(String text) {
    return text == null ? "" : text;
  }

  /** Agent 声明的工具名列表 → Set（空列表表示不限制） */
  private static Set<String> namesOf(List<String> tools) {
    return tools == null || tools.isEmpty() ? Set.of() : new HashSet<>(tools);
  }

  /**
   * 大模型返回的参数 JSON 字符串 → Map，供权限规则读参数。
   *
   * <p>解析失败返回空 Map 而不是抛异常：权限检查不能因为模型给了非法 JSON 就中断整轮工具调用， 让工具自身去报错并把错误信息交给模型重试更合适。
   */
  private Map<String, Object> parseToolArgs(String argumentsJson) {
    if (argumentsJson == null || argumentsJson.isBlank()) {
      return Map.of();
    }
    try {
      return objectMapper.readValue(
          argumentsJson,
          new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
    } catch (Exception e) {
      log.debug("工具参数解析失败，权限检查按空参数处理: {}", e.getMessage());
      return Map.of();
    }
  }
}
