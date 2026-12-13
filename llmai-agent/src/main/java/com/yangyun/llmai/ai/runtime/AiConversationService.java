package com.yangyun.llmai.ai.runtime;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.agent.IntentRouter;
import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.client.ModelNames;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.dto.AgentCall;
import com.yangyun.llmai.ai.dto.CallResult;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.dto.RouteResult;
import com.yangyun.llmai.ai.dto.SubAgentResult;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.memory.AgentMemoryService;
import com.yangyun.llmai.ai.memory.SemanticMemoryService;
import com.yangyun.llmai.ai.session.ConversationSession;
import com.yangyun.llmai.ai.session.ConversationSessionStore;
import com.yangyun.llmai.ai.stream.AgentProgressEvent;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * AI 对话服务：完整流程编排（新流程：chatAgent 做意图识别+规划+总结）。
 *
 * <pre>
 * 用户提问 → chatAgent（内置意图识别，输出分发计划或直接回答）
 *            → 并行执行子 Agent（toolsAgent, financeAgent, imageAgent 等）
 *            → chatAgent 汇总生成最终回答
 *            → 返回新格式：subAgent 数组 + answer
 * </pre>
 *
 * <p>FRONTEND 工具支持：当 LLM 调用的工具声明为 executor=FRONTEND 时， 后端把会话中间态存入 {@link
 * ConversationSessionStore}，返回 (sessionId, pendingToolCalls) 给前端；前端把工具执行结果通过 {@link #resume(String,
 * String, String)} 回喂，后端恢复推理并继续。
 */
@Service
public class AiConversationService {

  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(AiConversationService.class);

  private final IntentRouter intentRouter;

  /**
   * 进度事件空实现：同步链路用它代替 null。
   *
   * <p>不能直接传 {@code null}：{@code askStreaming} 内部有三处直接调 {@code listener.accept(...)} 而未判空，传 null 会
   * NPE。 用空实现而不是在各处补判空，是为了把「同步链路不推事件」的语义收在一处。
   */
  private static final java.util.function.Consumer<AgentProgressEvent> NOOP_LISTENER = event -> {};

  private final AgentRegistry agentRegistry;
  private final LlmChatClient chatClient;
  private final ConversationSessionStore sessionStore;
  private final SemanticMemoryService semanticMemoryService;
  private final AgentConfigProperties props;

  /** 并行执行 Agent 的线程池（核心数=最大注册 Agent 数，避免无限扩张） */
  private final ExecutorService parallelExecutor;

  public AiConversationService(
      IntentRouter intentRouter,
      AgentRegistry agentRegistry,
      LlmChatClient chatClient,
      ConversationSessionStore sessionStore,
      SemanticMemoryService semanticMemoryService,
      AgentConfigProperties props) {
    this.intentRouter = intentRouter;
    this.agentRegistry = agentRegistry;
    this.chatClient = chatClient;
    this.sessionStore = sessionStore;
    this.semanticMemoryService = semanticMemoryService;
    this.props = props;
    // 核心数 = 最大可能并行数（Agent 总数），队列无界，拒绝策略=CallerRuns 保证不丢任务
    int core = Math.max(1, agentRegistry.list().size());
    this.parallelExecutor =
        Executors.newFixedThreadPool(
            core,
            r -> {
              Thread t = new Thread(r, "agent-parallel-" + r.hashCode());
              t.setDaemon(true);
              return t;
            });
  }

  /** 完整对话入口（新会话、不指定 sessionId）。 */
  public ConversationAnswer ask(String userQuery) {
    return ask(userQuery, null);
  }

  /** 完整对话入口。 */
  public ConversationAnswer ask(String userQuery, String sessionId) {
    return ask(userQuery, sessionId, List.of());
  }

  /** 完整对话入口（支持附件）。 */
  public ConversationAnswer ask(String userQuery, String sessionId, List<ContentPart> attachments) {
    return ask(userQuery, sessionId, attachments, null);
  }

  /**
   * 完整对话入口（新流程：chatAgent 做意图识别+规划+总结）。
   *
   * <p>新流程：
   *
   * <ol>
   *   <li>用户提问 → chatAgent（内置意图识别，输出分发计划或直接回答）
   *   <li>若需分发 → 并行执行子 Agent（toolsAgent, financeAgent, imageAgent 等）
   *   <li>子 Agent 结果汇总 → chatAgent 生成最终回答
   *   <li>返回新格式：subAgent 数组 + answer
   * </ol>
   *
   * @param forceAgent 指定执行的 Agent 名；空 = 走 chatAgent 自动规划
   */
  public ConversationAnswer ask(
      String userQuery, String sessionId, List<ContentPart> attachments, String forceAgent) {
    return ask(userQuery, sessionId, attachments, forceAgent, null);
  }

  /**
   * 流式对话入口：在同步链路的基础上，每个阶段完成时通过 listener 往外推事件。
   *
   * <p>为什么要另开一个重载而不是改造原方法：原 {@code ask(...)} 已被同步接口、工具回调等多处调用， 改签名会把改动面铺到整个项目。
   *
   * <p><b>注意</b>：本方法与四参重载不得互相转发。两边都转发（四参转五参、 五参在 listener 为 null 时又转回四参）会形成无限递归，直接 {@code
   * StackOverflowError}。四参重载只单向转发到这里。
   *
   * @param listener 进度事件出口；为 null 时等同于普通同步调用（不推事件）
   * @return 完整回答（与同步接口一致）
   */
  public ConversationAnswer ask(
      String userQuery,
      String sessionId,
      List<ContentPart> attachments,
      String forceAgent,
      java.util.function.Consumer<AgentProgressEvent> listener) {
    return askStreaming(
        userQuery, sessionId, attachments, forceAgent, listener == null ? NOOP_LISTENER : listener);
  }

  /**
   * 带进度推送的完整链路。
   *
   * <p>与同步链路的差异只有一处：把 listener 透传给 {@code executeSubAgents}， 在每个子 Agent 跑完时推一次 {@code
   * agent_done}。规划与汇总阶段的结果仍由调用方 （{@code AiStreamController}）根据返回值与 plan 列表自行补发，避免在这里重复插桩。
   */
  private ConversationAnswer askStreaming(
      String userQuery,
      String sessionId,
      List<ContentPart> attachments,
      String forceAgent,
      java.util.function.Consumer<AgentProgressEvent> listener) {
    String memorySessionId = normalizeSession(sessionId);
    log.info(
        "========== 用户提问 (session={} 指定Agent={}): {} ==========",
        memorySessionId,
        forceAgent == null || forceAgent.isBlank() ? "(chatAgent自动规划)" : forceAgent,
        userQuery);

    // 收集本次 ask 内所有的 LLM 调用统计
    List<LlmCall> calls = new ArrayList<>();
    List<PendingToolCall> pending = new ArrayList<>();
    TokenUsage totalUsage = TokenUsage.EMPTY;
    String primaryModel = null;
    String pauseSessionId = null;

    // ===== 步骤 1：chatAgent 做意图识别并制定分发计划 =====
    Agent chatAgent =
        agentRegistry
            .get("chatAgent")
            .orElseThrow(() -> new IllegalStateException("chatAgent 不存在，请检查配置"));

    // 如果指定了 forceAgent，直接构建单 Agent 计划
    List<SubAgentResult> subAgentResults;
    String finalAnswer;
    String realPrimaryModel = null;

    if (forceAgent != null && !forceAgent.isBlank()) {
      // 指定 Agent 模式：直接构建计划，跳过 chatAgent 规划
      String target = forceAgent.trim();
      Agent chosen =
          agentRegistry
              .get(target)
              .orElseThrow(() -> new IllegalArgumentException("Agent 不存在: " + target));
      subAgentResults =
          List.of(SubAgentResult.planned(1.0, chosen.getName(), "none", userQuery, List.of()));
      log.info("📌 指定 Agent 直连: {}（跳过 chatAgent 规划）", chosen.getName());
    } else {
      // 正常模式：chatAgent 识别意图并制定计划
      var planResult = chatAgentPlan(userQuery, memorySessionId, chatAgent, calls, totalUsage);
      totalUsage = planResult.totalUsage();
      primaryModel = planResult.primaryModel();
      realPrimaryModel = planResult.primaryModel(); // 规划阶段的真实模型名
      subAgentResults = planResult.subAgentPlan();

      // 如果 chatAgent 直接回答了（无需分发），直接返回
      if (planResult.directAnswer() != null) {
        finalAnswer = planResult.directAnswer();
        log.info("========== chatAgent 直接回答: {} ==========", finalAnswer);
        // 直接回答也要告知前端「本轮不分发」，否则界面会一直等 Agent 步骤
        listener.accept(AgentProgressEvent.plan(List.of(), true, finalAnswer));
        return buildResponse(
            subAgentResults,
            finalAnswer,
            primaryModel,
            totalUsage,
            calls,
            pending,
            pauseSessionId,
            memorySessionId,
            realPrimaryModel);
      }
    }

    // ===== 步骤 2：并行执行子 Agent =====
    // 规划结果先推给前端：界面据此先画出「将要哪几个 Agent 干活」的清单
    listener.accept(buildPlanEvent(subAgentResults));
    List<SubAgentResult> executedResults =
        executeSubAgents(
            subAgentResults,
            userQuery,
            memorySessionId,
            attachments,
            calls,
            totalUsage,
            emitSubAgentProgress(listener));
    // 更新 totalUsage 和 primaryModel
    TokenUsage execUsage =
        executedResults.stream()
            .flatMap(r -> r.calls().stream())
            .map(AgentCall::result)
            .map(CallResult::usage)
            .reduce(TokenUsage.EMPTY, TokenUsage::add);
    totalUsage = totalUsage.add(execUsage);

    // 找出第一个有模型的（用于脱敏显示），同时记录真实模型名
    for (SubAgentResult r : executedResults) {
      for (AgentCall call : r.calls()) {
        if (call.result().model() != null && !call.result().model().isBlank()) {
          if (primaryModel == null) {
            primaryModel = call.result().model(); // 脱敏后用于显示
          }
          if (realPrimaryModel == null) {
            realPrimaryModel = call.result().model(); // 真实模型名用于内部记录
          }
          break;
        }
      }
      if (realPrimaryModel != null) break;
    }

    // 处理暂停会话：如果有子 Agent 暂持，持久化会话
    for (SubAgentResult r : executedResults) {
      for (AgentCall call : r.calls()) {
        if (call.result().pendingToolCalls() != null
            && !call.result().pendingToolCalls().isEmpty()) {
          pending.addAll(call.result().pendingToolCalls());
        }
        if (call.result().isPaused() && pauseSessionId == null) {
          // 持久化会话到 Redis
          pauseSessionId =
              persistSession(
                  r.targetAgent(), userQuery, toLlmResult(call.result()), memorySessionId);
        }
      }
    }

    // ===== 步骤 3：chatAgent 汇总生成最终回答 =====
    if (!pending.isEmpty()) {
      // 有工具在等前端执行 → 此刻根本没有任何工具结果可供汇总。
      // 再调一次 chatAgent(summarize) 只会让它凭空编造（并且白白多花一次 LLM 请求），
      // 所以这里直接把「已暂停、等你执行」的提示回给前端，等 resume 之后再出最终回答。
      finalAnswer = "已经安排好要执行的工具，但其中 " + pending.size() + " 个需要在你这边（前端/浏览器）运行。执行完把结果回传给我，我接着把回答补完。";
      log.info("⏸️ 存在待前端执行的工具调用（{} 个），跳过 chatAgent 汇总", pending.size());
    } else {
      finalAnswer =
          chatAgentSummarize(
              userQuery, executedResults, memorySessionId, chatAgent, calls, totalUsage);
    }

    // 合并 subAgentResults（保留计划中的 toolHint 等信息，更新 calls）
    List<SubAgentResult> finalSubAgents = mergeSubAgentResults(subAgentResults, executedResults);

    log.info("========== 输出用户: {} ==========", finalAnswer);
    log.info(
        "📊 本次 LLM 统计: session={} model={} totalUsage={} calls={} pending={} 暂停会话={}",
        memorySessionId,
        primaryModel,
        totalUsage,
        calls.size(),
        pending.size(),
        pauseSessionId);

    return buildResponse(
        finalSubAgents,
        finalAnswer,
        primaryModel,
        totalUsage,
        calls,
        pending,
        pauseSessionId,
        memorySessionId,
        realPrimaryModel);
  }

  /** 恢复会话：把前端执行 FRONTEND 工具的结果回喂 LLM，继续推理直到拿到最终回答。 */
  public ConversationAnswer resume(String sessionId, String toolCallId, String toolResult) {
    ConversationSession session =
        sessionStore
            .loadAndTouch(sessionId, ConversationSessionStore.DEFAULT_TTL_SECONDS)
            .orElseThrow(() -> new IllegalArgumentException("会话不存在或已过期: " + sessionId));

    Agent agent =
        agentRegistry
            .get(session.getAgentName())
            .orElseThrow(
                () -> new IllegalStateException("会话对应的 Agent 已不存在: " + session.getAgentName()));

    String memorySessionId = normalizeSession(session.getMemorySessionId());

    // 追加前端回传的工具结果（按 toolCallId 关联）
    List<ChatMessage> messages = new ArrayList<>(session.getMessages());
    messages.add(new ChatMessage("tool", toolResult, toolCallId));

    log.info(
        "🔄 恢复会话: sessionId={}, agent={}, memorySession={}, 已回喂 toolCallId={}, 携带 token={}",
        sessionId,
        agent.getName(),
        memorySessionId,
        toolCallId,
        session.getCarriedUsage());

    try {
      LlmResult result =
          chatClient.continueToolLoop(
              agent,
              session.getConfig(),
              messages,
              session.getLlmTools(),
              session.getCarriedUsage(),
              session.getLastModel(),
              session.getNextRound(),
              memorySessionId,
              session.getOriginalUserQuery());

      // pending 已包含本次前端结果，要从 pending 列表里清除这一条
      List<PendingToolCall> stillPending =
          new ArrayList<>(
              result.pendingToolCalls().stream().filter(p -> !p.id().equals(toolCallId)).toList());

      String sessionIdNext = null;
      if (result.isPaused() && !stillPending.isEmpty()) {
        // 又遇到 FRONTEND 工具，更新 session
        sessionIdNext = updateSession(session, result);
      } else {
        // 到达终态：清理 session
        sessionStore.delete(sessionId);
      }

      String hint =
          stillPending.isEmpty()
              ? ""
              : "\n\n⏸️ 检测到需要前端执行的工具调用（共 "
                  + stillPending.size()
                  + " 个，会话 sessionId="
                  + sessionIdNext
                  + "），请按 pendingToolCalls 执行后回传结果。";

      List<LlmCall> calls = List.of(new LlmCall(agent.getName(), result));
      return forUser(
          new ConversationAnswer(
              List.of(),
              result.text().isBlank() ? hint.trim() : result.text() + hint,
              result.model(),
              result.usage(),
              calls,
              stillPending,
              sessionIdNext,
              memorySessionId,
              null));
    } catch (Exception e) {
      // 失败时清理 session，避免污染；并把这次失败落成语义记忆的异常记录
      sessionStore.delete(sessionId);
      semanticMemoryService.markException(
          memorySessionId, agent.getName(), "恢复会话(" + sessionId + ")", describe(e));
      throw new RuntimeException("恢复会话失败: " + e.getMessage(), e);
    }
  }

  /** 主动放弃会话（前端取消 / 报错重置） */
  public void discardSession(String sessionId) {
    sessionStore.delete(sessionId);
    log.info("🗑️ 主动放弃会话: {}", sessionId);
  }

  // ==================== 内部方法 ====================

  /** chatAgent 做意图识别并制定分发计划。 返回：分发计划、是否直接回答、直接回答内容、累计 token */
  private record PlanResult(
      List<SubAgentResult> subAgentPlan,
      String directAnswer,
      TokenUsage totalUsage,
      String primaryModel) {}

  private PlanResult chatAgentPlan(
      String userQuery,
      String memorySessionId,
      Agent chatAgent,
      List<LlmCall> calls,
      TokenUsage currentUsage) {
    // 构建包含路由规则的 prompt，让 chatAgent 输出结构化的分发计划
    String planPrompt = buildChatAgentPlanPrompt(userQuery);

    try {
      LlmResult result =
          chatClient.runWithToolsResult(chatAgent, planPrompt, List.of(), memorySessionId);

      // 记录调用
      if (result.model() != null) {
        calls.add(new LlmCall("chatAgent(plan)", result));
        currentUsage = currentUsage.add(result.usage());
      }

      // 解析 chatAgent 返回的计划
      return parseChatAgentPlan(result, currentUsage);
    } catch (Exception e) {
      log.error("chatAgent 规划失败，降级到默认路由", e);
      // 降级：使用 IntentRouter 兜底
      List<RouteResult> routes = intentRouter.recognize(userQuery, memorySessionId);
      List<SubAgentResult> fallbackPlan =
          routes.stream()
              .map(
                  r ->
                      SubAgentResult.planned(
                          r.confidence() != null ? r.confidence() : 0.9,
                          r.targetAgent(),
                          r.toolHint(),
                          r.intent() == null || r.intent().isBlank() ? userQuery : r.intent(),
                          List.of()))
              .toList();
      return new PlanResult(fallbackPlan, null, currentUsage, null);
    }
  }

  /** 构建 chatAgent 规划用的 prompt。 要求 chatAgent 输出 JSON 格式的分发计划或直接回答标记。 */
  private String buildChatAgentPlanPrompt(String userQuery) {
    // 获取所有可用 Agent 的能力描述
    String agentList = agentRegistry.describeAll(60, false, List.of("routerAgent"), true);

    return String.format(
        """
用户问题：%s

你是总调度助手 chatAgent。请分析用户意图，决定如何处理：

## 可用 Agent 清单
%s

## 处理规则
1. 简单闲聊、常识问答、打招呼 → 直接回答（输出 {"direct": "你的回答"}）
2. 需要查询天气、新闻、网页、热点 → 分发给 toolsAgent
3. 需要查询股票、基金、金融数据、生成图表 → 分发给 financeAgent
4. 需要**从零画图/生成图片/改图**（用户明确说 画一张、生成图片、绘制、出图、改这张图、换风格）→ 分发给 imageAgent
5. 需要**联网搜索**（找图片、找素材、搜视频、搜新闻、查网页、查百科）→ 分发给 searchAgent
   **出图与搜图必须分清**：用户说「找几张XX图片 / 搜点XX图 / 有什么XX图片」是搜索，不是生成，
   必须给 searchAgent；allocate 到 imageAgent 会真的调用出图模型并产生费用。
   判据看核心动作：创作（画/生成/绘制/改）→ imageAgent；检索（找/搜/查/有什么）→ searchAgent。
6. 需要写博客、文章、推文 → 分发给 blogAgent
7. 系统操作、文件管理 → 分发给 systemAgent
8. 只有当子任务确实属于不同 Agent 的职责、且彼此独立时，才拆成多条 plan

## 拆分粒度约束（重要，违反会造成大量重复请求）

拆分的目标是「一个 Agent 处理一块」，不是「一句话对应一个目标对象」。
同一个 Agent 能承担的内容必须合并成一条 plan，由该 Agent 在内部多次调用工具完成。

必须合并的典型情形：
- 同一个 Agent 上的多个信息来源 / 多个站点 → 一条 intent 列出全部
  例：查知乎、微博、GitHub、Hacker News 热点，四个都是 toolsAgent 的资讯类工具 → 一条
- 同一个 Agent 上的多个对象但属于同一类查询 → 一条
  例：珠海和中山的天气 → 一条 「查询珠海市和中山的天气」，不要拆成两条
- 同一个 Agent 上的多只股票、多个指数、多只基金 → 一条 intent 列出全部
  例：对比茅台、五粮液、宁德时代 → 一条 「对比查询茅台/五粮液/宁德时代股价」

禁止：
- 禁止把同一个 Agent 的请求拆成多条 plan（多一条 plan = 多一个并行请求 = 多一份额度与延迟）
- 禁止为了「每条 plan 看起来更具体」而按对象/站点拆细
- plan 的条数应等于真正需要协作的子 Agent 个数，通常不超过 3

intent 要写成一条可独立理解的完整指令：把涉及的多个对象都列在同一个 intent 里。

## intent 只能重述，不能加工（重要，违反会污染下游）

intent 会被原样当作子 Agent 的输入，子 Agent 会把你写的内容当成已确认的事实。
因此：
- 只能重述用户问题里已有的信息，禁止补充用户没说的内容
- 股票代码 / 基金代码 / 订单号 / 日期 / 金额等具体取值一律不得自行推断或补全
- 例：用户说「查看天奇股份最近的股价波动」→ intent 写「查看天奇股份最近的股价波动」
- 反例：写成「查看天奇股份（002004）...」——代码是你凭记忆编的，可能是错的，
  子 Agent 拿到后会直接用它查行情，结果张冠李戴。真实标识由子 Agent 自己调用工具查证。

## 输出格式（只输出 JSON，不要任何解释）
{
  "direct": null,
  "plan": [
    {"intent": "查询珠海市和中山的天气", "targetAgent": "toolsAgent", "toolHint": "queryWeather", "confidence": 0.95},
    {"intent": "查询知乎、微博、GitHub 和 Hacker News 的热点新闻", "targetAgent": "toolsAgent", "toolHint": "dayNews", "confidence": 0.9}
  ]
}

上面的例子中，四个新闻来源合并在 1 条 intent 里，两个城市合并在 1 条 intent 里，
因为每一组都只由一个 Agent 承担，没必要再拆。

拆分粒度反例（错误，同一个 Agent 被拆成 4 条）：
[
  {"intent": "查询知乎热点", "targetAgent": "toolsAgent", "toolHint": "dayNews", "confidence": 0.9},
  {"intent": "查询微博热点", "targetAgent": "toolsAgent", "toolHint": "dayNews", "confidence": 0.9},
  {"intent": "查询 GitHub 热点", "targetAgent": "toolsAgent", "toolHint": "dayNews", "confidence": 0.9},
  {"intent": "查询 Hacker News 热点", "targetAgent": "toolsAgent", "toolHint": "dayNews", "confidence": 0.9}
]
这四项属于同一个 Agent、同一类工具，必须合并成 1 条。

- 如果能直接回答：plan 为空数组，direct 填回答内容
- 如果需要分发：direct 为 null，plan 填分发计划
- toolHint 必须是目标 Agent 拥有的工具名，没有则填 "none"
- targetAgent 必须在上述清单中
""",
        userQuery, agentList);
  }

  /** 解析 chatAgent 返回的规划结果 */
  private PlanResult parseChatAgentPlan(LlmResult result, TokenUsage currentUsage) {
    String raw = result.text();
    if (raw == null || raw.isBlank()) {
      return new PlanResult(List.of(), null, currentUsage, result.model());
    }

    // 提取 JSON
    String json = extractJson(raw);
    if (json == null) {
      log.warn("chatAgent 规划未返回有效 JSON，原文: {}", raw.substring(0, Math.min(200, raw.length())));
      return new PlanResult(List.of(), null, currentUsage, result.model());
    }

    try {
      com.fasterxml.jackson.databind.JsonNode node =
          new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);

      // 检查是否直接回答
      if (node.hasNonNull("direct") && node.get("direct").isTextual()) {
        String direct = node.get("direct").asText();
        if (!direct.isBlank()) {
          return new PlanResult(List.of(), direct, currentUsage, result.model());
        }
      }

      // 解析 plan
      List<SubAgentResult> plan = new ArrayList<>();
      if (node.has("plan") && node.get("plan").isArray()) {
        for (var item : node.get("plan")) {
          String intent = item.path("intent").asText("");
          String targetAgent = item.path("targetAgent").asText("");
          String toolHint = item.path("toolHint").asText("none");
          double confidence = item.path("confidence").asDouble(0.9);

          if (!targetAgent.isBlank() && agentRegistry.get(targetAgent).isPresent()) {
            // 用 planned 保留 intent：执行阶段每个子 Agent 只该看到自己这条子任务，
            // 否则同一个 targetAgent 的多个子任务会重复拿到用户原话。
            plan.add(SubAgentResult.planned(confidence, targetAgent, toolHint, intent, List.of()));
          } else {
            log.warn("chatAgent 规划中的 targetAgent 不存在: {}", targetAgent);
          }
        }
      }

      return new PlanResult(plan, null, currentUsage, result.model());
    } catch (Exception e) {
      log.error("解析 chatAgent 规划失败", e);
      return new PlanResult(List.of(), null, currentUsage, result.model());
    }
  }

  /** 从文本中提取 JSON */
  private String extractJson(String text) {
    int start = text.indexOf('{');
    int end = text.lastIndexOf('}');
    if (start >= 0 && end > start) {
      return text.substring(start, end + 1);
    }
    start = text.indexOf('[');
    end = text.lastIndexOf(']');
    if (start >= 0 && end > start) {
      return text.substring(start, end + 1);
    }
    return null;
  }

  /** 并行执行子 Agent 列表。 返回执行后的 SubAgentResult（包含 calls 等详细结果）。 */
  private List<SubAgentResult> executeSubAgents(
      List<SubAgentResult> plan,
      String userQuery,
      String memorySessionId,
      List<ContentPart> attachments,
      List<LlmCall> calls,
      TokenUsage currentUsage) {
    return executeSubAgents(
        plan, userQuery, memorySessionId, attachments, calls, currentUsage, null);
  }

  /**
   * 并行执行子 Agent，每个 Agent 跑完就通过 listener 推一次完整结果。
   *
   * <p>listener 为 null 时退化为纯同步执行（同步接口走这条路径，行为与改造前完全一致）。
   *
   * <p>回调线程说明：listener 在 parallelExecutor 的工作线程里被调用，且同一 Agent 组内是串行的， 不同组之间才并行。因此 listener
   * 实现必须自己保证线程安全（SSE 的发送端就是这种情况）。
   */
  private List<SubAgentResult> executeSubAgents(
      List<SubAgentResult> plan,
      String userQuery,
      String memorySessionId,
      List<ContentPart> attachments,
      List<LlmCall> calls,
      TokenUsage currentUsage,
      java.util.function.BiConsumer<String, SubAgentResult> listener) {
    if (plan.isEmpty()) {
      return List.of();
    }

    // 按 targetAgent 分组：同一个 Agent 的多个子任务仍串行跑（避免闠时突升打爆限流）。
    // 不同 Agent 之间并行跑。
    // 注意：串行 ≠ 共享记忆。每个子任务都用独立的子会话（见 runOneSubAgent），
    // 所以同组内先后两个子任务也互看不到对方的输出，串行仅为了控速。
    Map<String, List<SubAgentResult>> grouped =
        plan.stream()
            .collect(
                LinkedHashMap::new,
                (m, p) -> m.computeIfAbsent(p.targetAgent(), k -> new ArrayList<>()).add(p),
                Map::putAll);

    List<CompletableFuture<List<SubAgentResult>>> futures =
        grouped.entrySet().stream()
            .map(
                entry ->
                    CompletableFuture.supplyAsync(
                        () -> {
                          List<SubAgentResult> groupResult = new ArrayList<>();
                          for (int i = 0; i < entry.getValue().size(); i++) {
                            SubAgentResult subPlan = entry.getValue().get(i);
                            if (listener != null) {
                              // 开跑前先报一声：出图类 Agent 要跑几十秒，没有开始事件界面会像卡死
                              listener.accept(AgentProgressEvent.TYPE_AGENT_START, subPlan);
                            }
                            SubAgentResult done =
                                runOneSubAgent(
                                    subPlan, userQuery, memorySessionId, i, attachments, calls);
                            groupResult.add(done);
                            if (listener != null) {
                              // 跑完立刻推：这是「每个 Agent 完成即返回完整结果」的落点
                              listener.accept(AgentProgressEvent.TYPE_AGENT_DONE, done);
                            }
                          }
                          return groupResult;
                        },
                        parallelExecutor))
            .toList();

    List<SubAgentResult> executed = new ArrayList<>();
    for (CompletableFuture<List<SubAgentResult>> f : futures) {
      executed.addAll(f.join());
    }
    return executed;
  }

  /** 执行单个子任务：只把该子任务的意图交给子 Agent，并且给它一个隔离的子会话 */
  private SubAgentResult runOneSubAgent(
      SubAgentResult subPlan,
      String userQuery,
      String memorySessionId,
      int index,
      List<ContentPart> attachments,
      List<LlmCall> calls) {
    String targetAgentName = subPlan.targetAgent();
    Agent agent = agentRegistry.get(targetAgentName).orElse(null);
    if (agent == null) {
      return SubAgentResult.error(targetAgentName, "Agent 不存在");
    }

    try {
      // 子 Agent 的输入 = 它自己那条子任务，不包含用户其他诉求。
      //
      // 这是多 Agent 分工的核心。早先把 userQuery 整段发下去，一句话提 7 件事时
      // 7 个子 Agent 拿到的输入完全相同，每个都去理解 7 件事，分工形同虚设；
      // 而且同一个 targetAgent 的 6 个子任务会发出 6 份一模一样的请求，白白把额度烧光。
      //
      // 需要跨任务的上下文，应该在规划阶段就写进 intent 里（规划者看得见全量用户诉求）；
      // 执行阶段再给每个 Agent 发全量消息，等于把「分工」退回成「单 Agent」。
      String subQuery = subPlan.message();
      if (subQuery == null || subQuery.isBlank()) {
        // 兜底：规划没给 intent 时才用原话（宁可上下文多点，也不能什么也不交给 Agent）
        subQuery = userQuery;
      }

      // 记忆同样是隔离的：每个子任务一个独立子会话。
      // 若共用 memorySessionId，后果有三：
      //   1) buildMessageList 会读主会话的语义记忆（日志里 「历史语义=5278字」），
      //      于是 financeAgent 查 K 线时被塞了一堆天气/知乎的内容；
      //   2) crossAgentContext 会把同轮其它 Agent 的产出拼进来（「换助手不丢上下文」
      //      本是为单用户串行聊天设计的，并行派发时变成了交叉污染）；
      //   3) 子 Agent 把自己的工具结果写回主会话，于是同一个人问了两次天气，
      //      后一次会学到前一次的「珠海 29°C」——拿旧数据当新数据。
      // 记忆隔离策略（A'）：
      //   写 → 自己的子会话（subSessionId）：子任务的工具结果不污染主会话，
      //        同轮其它子 Agent 也读不到，不会拿到别人的数据；
      //   读 → 主会话快照（memorySessionId）：历史截止于本轮开始前，所以
      //        用户上一轮说的“宇树科技”仍然可见，“它的 K 线”里的“它”不会悬空。
      //
      // 这两个参数必须分开传。如果读也变成 subSessionId，跨轮指代就彻底失效（纯 A 方案的漏洞）；
      // 如果写也变成 memorySessionId，子任务就会污染主会话（修复前的 2217字 → 5278字 膨胀）。
      // 子会话 ID 只依赖（主会话， 序号），不依赖 map 遍历顺序，所以可重现。
      String subSessionId = memorySessionId + ":sub" + index + "-" + targetAgentName;
      LlmResult result =
          chatClient.runWithToolsResult(
              agent,
              subQuery,
              attachments == null ? List.of() : attachments,
              subSessionId,
              memorySessionId);
      List<AgentCall> agentCalls = List.of(AgentCall.of(CallResult.of(result)));
      // 记录子 Agent 的 LLM 调用（线程安全：calls 是共享的 ArrayList，需同步写入）
      if (result.model() != null) {
        synchronized (calls) {
          calls.add(new LlmCall(targetAgentName, result));
        }
      }
      return new SubAgentResult(
          subPlan.confidence(),
          targetAgentName,
          subPlan.toolHint(),
          subPlan.message(),
          subPlan.subAgent(),
          agentCalls);
    } catch (Exception e) {
      log.error("子 Agent {} 执行失败", targetAgentName, e);
      return SubAgentResult.error(targetAgentName, e.getMessage());
    }
  }

  /** chatAgent 汇总子 Agent 结果生成最终回答。 */
  private String chatAgentSummarize(
      String userQuery,
      List<SubAgentResult> executedResults,
      String memorySessionId,
      Agent chatAgent,
      List<LlmCall> calls,
      TokenUsage currentUsage) {
    // 构建汇总 prompt
    StringBuilder summaryPrompt = new StringBuilder(buildSummaryPrompt(userQuery, executedResults));

    try {
      LlmResult result =
          chatClient.runWithToolsResult(
              chatAgent, summaryPrompt.toString(), List.of(), memorySessionId);
      if (result.model() != null) {
        calls.add(new LlmCall("chatAgent(summarize)", result));
        currentUsage = currentUsage.add(result.usage());
      }
      String answer = result.text() != null ? result.text() : "抱歉，汇总回答生成失败。";
      return appendUnreportedFailures(answer, executedResults);
    } catch (Exception e) {
      log.error("chatAgent 汇总失败", e);
      // 降级：直接拼接结果
      StringBuilder fallback = new StringBuilder();
      for (SubAgentResult r : executedResults) {
        for (AgentCall call : r.calls()) {
          if (call.result().text() != null && !call.result().text().isBlank()) {
            if (!fallback.isEmpty()) fallback.append("\n\n---\n\n");
            fallback.append("【").append(r.targetAgent()).append("】\n").append(call.result().text());
          }
        }
      }
      // 无任何子 Agent 结果可拼接 → 用统一可读的兜底文案回复用户，不把裸异常抛给前端
      if (fallback.isEmpty()) {
        log.warn("⚠️ chatAgent 汇总失败且子 Agent 无结果，返回兜底回答", e);
        return readableFailure(e);
      }
      return fallback.toString();
    }
  }

  /** 合并计划和执行结果 */
  private List<SubAgentResult> mergeSubAgentResults(
      List<SubAgentResult> plan, List<SubAgentResult> executed) {
    // 用 targetAgent 为 key 合并
    Map<String, SubAgentResult> execMap =
        executed.stream()
            .collect(Collectors.toMap(SubAgentResult::targetAgent, r -> r, (a, b) -> a));

    return plan.stream()
        .map(
            p -> {
              SubAgentResult e = execMap.get(p.targetAgent());
              if (e != null) {
                // 用执行结果的 calls 替换计划的空 calls
                return new SubAgentResult(
                    p.confidence(),
                    p.targetAgent(),
                    p.toolHint(),
                    p.message(),
                    p.subAgent(),
                    e.calls());
              }
              return p;
            })
        .toList();
  }

  /**
   * 把规划结果转成 plan 事件。
   *
   * <p>只取 Agent 名，不带子任务正文：规划意图已经在 agent_start 事件里逐条发了， 在 plan 里再在在重复一遗会把 SSE 包撞得很大。
   */
  private AgentProgressEvent buildPlanEvent(List<SubAgentResult> plan) {
    List<String> targets =
        plan.stream().map(SubAgentResult::targetAgent).filter(Objects::nonNull).distinct().toList();
    return AgentProgressEvent.plan(targets, false, null);
  }

  /**
   * 把「(类型, 子结果)」回调包成子 Agent 粒度的进度推送。
   *
   * <p>agent_start 只带 Agent 名与子任务描述（来自 SubAgentResult.message 的双职字段）， agent_done 直接带完整结果。
   */
  private java.util.function.BiConsumer<String, SubAgentResult> emitSubAgentProgress(
      java.util.function.Consumer<AgentProgressEvent> listener) {
    return (type, result) -> {
      String agent = result.targetAgent();
      if (AgentProgressEvent.TYPE_AGENT_START.equals(type)) {
        listener.accept(AgentProgressEvent.agentStart(agent, result.message()));
      } else {
        listener.accept(AgentProgressEvent.agentDone(agent, result));
      }
    };
  }

  /** 构建最终响应 */
  private ConversationAnswer buildResponse(
      List<SubAgentResult> subAgent,
      String answer,
      String model,
      TokenUsage usage,
      List<LlmCall> calls,
      List<PendingToolCall> pending,
      String sessionId,
      String memorySessionId,
      String realModel) {
    ConversationAnswer resp =
        new ConversationAnswer(
            subAgent, answer, model, usage, calls, pending, sessionId, memorySessionId, realModel);
    return forUser(resp);
  }

  /** 将 CallResult 转换为 LlmResult 用于持久化会话 */
  private LlmResult toLlmResult(CallResult callResult) {
    if (callResult == null) return null;
    return new LlmResult(
        callResult.text(),
        callResult.model(),
        callResult.usage(),
        callResult.pendingToolCalls(),
        (LlmResult.PauseState) callResult.pauseState(),
        callResult.sessionId(),
        null);
  }

  // ==================== 复用原有的辅助方法 ====================

  /** sessionId 归一：空 → 默认会话 */
  private static String normalizeSession(String sessionId) {
    return sessionId == null || sessionId.isBlank()
        ? AgentMemoryService.DEFAULT_SESSION_ID
        : sessionId.trim();
  }

  /** 首次中断：把 LlmResult 的 pauseState 落 Redis */
  private String persistSession(
      String agentName, String userQuery, LlmResult result, String memorySessionId) {
    String sessionId = UUID.randomUUID().toString();
    LlmResult.PauseState ps = result.pauseState();
    ConversationSession session =
        new ConversationSession(
            sessionId,
            agentName,
            ps.config(),
            ps.messages(),
            ps.llmTools(),
            ps.usedTools(),
            result.pendingToolCalls(),
            ps.carriedUsage(),
            ps.lastModel(),
            ps.nextRound(),
            // originalUserQuery 存「用户真正说的话」，不能用 ps.originalUserQuery()：
            // 后者是子 Agent 的输入，而我们现在会在用户原话后面拼上「你只负责这一部分……」
            // 的分工说明。那是发给模型的加工文本，不是用户说的话，落库/回显会牛头不对马嘴。
            userQuery,
            memorySessionId);
    sessionStore.save(session, ConversationSessionStore.DEFAULT_TTL_SECONDS);
    log.info(
        "💾 持久化会话: sessionId={}, agent={}, memorySession={}, pending={}, TTL={}s",
        sessionId,
        agentName,
        memorySessionId,
        result.pendingToolCalls().size(),
        ConversationSessionStore.DEFAULT_TTL_SECONDS);
    return sessionId;
  }

  /** 再次中断：覆盖已有 session，pendingToolCalls 用最新一批 */
  private String updateSession(ConversationSession old, LlmResult result) {
    LlmResult.PauseState ps = result.pauseState();
    ConversationSession updated =
        new ConversationSession(
            old.getSessionId(),
            old.getAgentName(),
            ps.config(),
            ps.messages(),
            ps.llmTools(),
            ps.usedTools(),
            result.pendingToolCalls(),
            ps.carriedUsage(),
            ps.lastModel(),
            ps.nextRound(),
            old.getOriginalUserQuery(),
            old.getMemorySessionId());
    sessionStore.save(updated, ConversationSessionStore.DEFAULT_TTL_SECONDS);
    return old.getSessionId();
  }

  /** 出参脱敏：把「给用户看的 ConversationAnswer」收敛成安全形态。 */
  private static ConversationAnswer forUser(ConversationAnswer answer) {
    List<SubAgentResult> subAgents =
        answer.subAgent().stream()
            .map(
                r ->
                    new SubAgentResult(
                        r.confidence(),
                        r.targetAgent(),
                        r.toolHint(),
                        r.message(),
                        r.subAgent(),
                        r.calls().stream()
                            .map(c -> new AgentCall(withoutPauseStateCallResult(c.result())))
                            .toList()))
            .toList();
    List<LlmCall> calls =
        answer.calls().stream()
            .map(call -> new LlmCall(call.targetAgent(), withoutPauseState(call.result())))
            .toList();
    return new ConversationAnswer(
        subAgents,
        answer.answer(),
        ModelNames.mask(answer.model()),
        answer.usage(),
        calls,
        answer.pendingToolCalls(),
        answer.sessionId(),
        answer.memorySessionId(),
        answer.realModel());
  }

  /** 复制一份 LlmResult：模型名脱敏 + 去掉内部中间态（pauseState）。 */
  private static LlmResult withoutPauseState(LlmResult result) {
    if (result == null) {
      return null;
    }
    return new LlmResult(
        result.text(),
        ModelNames.mask(result.model()),
        result.usage(),
        result.pendingToolCalls(),
        null,
        result.sessionId(),
        result.finalMessages());
  }

  private static CallResult withoutPauseStateCallResult(CallResult result) {
    if (result == null) return CallResult.empty();
    return new CallResult(
        result.text(),
        ModelNames.mask(result.model()),
        result.usage(),
        result.pendingToolCalls(),
        null,
        result.sessionId(),
        result.paused());
  }

  /**
   * 代码层兜底：确保「失败的子任务」在最终回答里被如实告知，不依赖模型自觉。
   *
   * <p>为什么需要这道兜底：prompt 里已经写了「标了 ❌ 的项必须说明没拿到数据」， 但那只是提示，模型仍可能为了「回答完整」而把失败项糊过去（线上真实发生过： financeAgent
   * 因 429 失败，回答里却写「日K线图已就绪，请查看附件」）。 事实性问题不能只靠提示词约束，所以在汇总结果返回后做一次确定性检查：
   *
   * <ul>
   *   <li>某个子 Agent 完全没有产出可用正文（全部 calls 的 text 都为空）→ 视为失败项；
   *   <li>如果汇总答案里既没提到它的名字，也没提到「失败原因」的关键片段 → 认为它被糊过去了， 在答案末尾追加一段明确声明。
   * </ul>
   *
   * <p>只做「追加」，不改写模型已经写出的内容，避免引入新的不一致。
   */
  private static String appendUnreportedFailures(
      String answer, List<SubAgentResult> executedResults) {
    if (answer == null || executedResults == null || executedResults.isEmpty()) {
      return answer;
    }
    // 1) 收集失败项（没有任何可用正文的子任务），按 Agent 聚合、原因去重、保持出现顺序。
    //    一句话拆成 6 个子任务时，同一个 Agent 会失败 6 次；不聚合就会在回答后面
    //    连刷 6 行一模一样的 429。
    Map<String, LinkedHashSet<String>> failedByAgent = new LinkedHashMap<>();
    for (SubAgentResult r : executedResults) {
      boolean hasText = false;
      for (AgentCall call : r.calls()) {
        if (call.result().text() != null && !call.result().text().isBlank()) {
          hasText = true;
          break;
        }
      }
      if (hasText) {
        continue; // 有真实产出的不算失败项
      }
      String name =
          r.targetAgent() == null || r.targetAgent().isBlank() ? "未知 Agent" : r.targetAgent();
      String reason = r.message() == null || r.message().isBlank() ? "未返回任何内容" : r.message();
      failedByAgent.computeIfAbsent(name, k -> new LinkedHashSet<>()).add(readableReason(reason));
    }
    if (failedByAgent.isEmpty()) {
      return answer;
    }

    // 2) 正文已经如实说过失败就不再追加（避免「正文说 429 + 末尾又贴 429」的重复）。
    //    判据：提到了该 Agent，且提到了失败关键词（中文说法或 429）。
    List<String> missed = new ArrayList<>();
    for (Map.Entry<String, LinkedHashSet<String>> e : failedByAgent.entrySet()) {
      String name = e.getKey();
      String reasons = String.join("；", e.getValue());
      boolean alreadyExplained = answer.contains(name) && mentionsFailure(answer);
      if (!alreadyExplained) {
        missed.add(name + "（" + reasons + "）");
      }
    }

    if (missed.isEmpty()) {
      return answer;
    }
    StringBuilder sb = new StringBuilder(answer);
    sb.append("\n\n补充说明：以下部分这次没有取到数据，我没有替你编造结果——\n");
    for (String item : missed) {
      sb.append("- ").append(item).append("\n");
    }
    return sb.toString();
  }

  /** 答案里有没有出现过「失败」的中文语义或 429 限流关键词（判断是否已如实告知用户）。 */
  private static boolean mentionsFailure(String answer) {
    return answer.contains("429")
        || answer.contains("限流")
        || answer.contains("速率限制")
        || answer.contains("失败")
        || answer.contains("没有取到")
        || answer.contains("未获取");
  }

  /** 把内部异常文本压成用户能读的一句，避免把整段 429 JSON（含 request id）甩到回答里。 只做展示层浓缩，不改变失败判定。 */
  private static String readableReason(String raw) {
    if (raw == null || raw.isBlank()) {
      return "未返回任何内容";
    }
    String lower = raw.toLowerCase(java.util.Locale.ROOT);
    if (lower.contains("429") || lower.contains("rate limit")) {
      return "大模型接口触发限流（429，免费额度用尽），这次没能取到数据";
    }
    if (lower.contains("timeout") || lower.contains("timed out")) {
      return "请求超时，这次没能取到数据";
    }
    if (lower.contains("connection") || lower.contains("unknownhost")) {
      return "连不上外部服务，这次没能取到数据";
    }
    return shorten(raw);
  }

  /**
   * 构建汇总 prompt：把各子 Agent 的产出交给 chatAgent 整合成面向用户的最终回答。
   *
   * <p>关键约束（都是线上事故换来的）：
   *
   * <ol>
   *   <li>失败项必须显式标注 ❌ 并给出原因。{@code SubAgentResult.error(...)} 的原因存在 {@code message} 里、{@code calls}
   *       为空；早先只遍历 calls，失败原因整个丢掉了， 模型看到某块「没内容」就自由发挥，编出「日K线图已就绪，请查看附件」；
   *   <li>硬规则「禁止编造」+ 点名禁用「已生成/已就绪/请查看附件」这类无产物的替身话术。 只写「说明原因」不够，模型会把缺数据当成写作留白补上。
   * </ol>
   */
  private static String buildSummaryPrompt(String userQuery, List<SubAgentResult> executedResults) {
    StringBuilder summaryPrompt = new StringBuilder();
    summaryPrompt.append("用户原始问题：").append(userQuery).append("\n\n");
    summaryPrompt.append("以下是各专业 Agent 的执行结果：\n\n");

    for (SubAgentResult r : executedResults) {
      summaryPrompt.append("【").append(r.targetAgent()).append("】\n");
      boolean hasText = false;
      for (AgentCall call : r.calls()) {
        if (call.result().text() != null && !call.result().text().isBlank()) {
          summaryPrompt.append(call.result().text()).append("\n");
          hasText = true;
        }
      }
      if (!hasText) {
        String reason = r.message() == null || r.message().isBlank() ? "未返回任何内容" : r.message();
        summaryPrompt.append("❌ 执行失败，没有任何可用数据。失败原因：").append(reason).append("\n");
      }
      summaryPrompt.append("\n");
    }

    summaryPrompt.append("\n请根据上述执行结果，生成给用户的最终回答。要求：\n");
    summaryPrompt.append("1. 直接回答用户问题，不要说 \"根据工具结果\"\n");
    summaryPrompt.append("2. 整合多个 Agent 的结果，去重、去冲突\n");
    summaryPrompt.append("3. 如果某项查询失败，说明原因并给出建议\n");
    summaryPrompt.append("4. 简洁专业，避免冗长\n");
    summaryPrompt.append("5. 【最重要·禁止编造】只能使用上面执行结果里真实出现的内容和数据。\n");
    summaryPrompt.append("   标了 ❌ 的项就是没有拿到数据，必须明确告诉用户「这项没取到」并说明失败原因，\n");
    summaryPrompt.append("   绝对不能替它编造结果，也不能含糊带过、让用户以为它成功了。\n");
    summaryPrompt.append("   禁止使用「已生成 / 已就绪 / 已完成 / 已获取 / 请查看附件 / 请查看金融终端 / 数据如上」\n");
    summaryPrompt.append("   这类没有实际产物支撑的说法；没有真实数据就不要给具体数值、日期或图表描述。\n");
    summaryPrompt.append("   数据里没写的数字、日期、标题，一个都不要自己补。\n");
    return summaryPrompt.toString();
  }

  /** 仅供测试：显式暴露汇总 prompt 构建，用于断言「失败项是否被告知模型」。 */
  public String buildSummaryPromptForTest(String userQuery, List<SubAgentResult> executedResults) {
    return buildSummaryPrompt(userQuery, executedResults);
  }

  /** 仅供测试：显式暴露失败兜底追加逻辑。 */
  public String appendUnreportedFailuresForTest(
      String answer, List<SubAgentResult> executedResults) {
    return appendUnreportedFailures(answer, executedResults);
  }

  /** 仅供测试：显式暴露规划 prompt，用于断言「合并拆分粒度」约束是否下达给模型。 */
  public String buildChatAgentPlanPromptForTest(String userQuery) {
    return buildChatAgentPlanPrompt(userQuery);
  }

  private static String readableFailure(Exception e) {
    String name = e.getClass().getSimpleName();
    String msg = e.getMessage() == null ? "" : e.getMessage();
    String lower = (name + " " + msg).toLowerCase(java.util.Locale.ROOT);
    if (lower.contains("timeout")
        || lower.contains("timed out")
        || lower.contains("sockettimeout")) {
      return "这次大模型迟迟没有回应（请求超时），我没有替你编一个答案。" + "可以稍等几秒再问一次，或把问题拆小一点（比如只问一个城市、一个网址）。";
    }
    if (lower.contains("unknownhost")
        || lower.contains("connect")
        || lower.contains("connection")) {
      return "连不上大模型服务（网络或对端问题）。请确认这台机器能访问模型地址后再试一次。";
    }
    if (msg.contains("Agent 不存在")) {
      return "系统里没有找到你指定的那个智能体（"
          + shorten(msg)
          + "）。"
          + "请让管理员检查 llm.agents 配置，或去掉 agent 参数改回自动路由。";
    }
    return "这一轮没能完成回答（" + name + "）。" + "麻烦把问题再说具体一点，或换个问法，我会直接重试。";
  }

  private static String shorten(String text) {
    if (text == null) {
      return "";
    }
    String oneLine = text.replace('\r', ' ').replace('\n', ' ').trim();
    return oneLine.length() <= 120 ? oneLine : oneLine.substring(0, 120) + "…";
  }

  private static String describe(Exception e) {
    return e.getClass().getSimpleName()
        + ": "
        + (e.getMessage() == null ? "unknown" : shorten(e.getMessage()));
  }

  /**
   * @param subAgent 子 Agent 执行结果列表（新格式，包含分发计划和执行详情）
   * @param answer 最终输出给用户的回答
   * @param model 本次 ask 主要命中的模型——已脉敏，对用户永远就是「YYL 模型」
   * @param usage 本次 ask 全部 LLM 调用的累计 token（含意图识别 + 各 Agent 多轮工具调用）
   * @param calls 本次 ask 内的 LLM 调用明细（按调用顺序，内部中间态已丢弃）
   * @param pendingToolCalls 本次 ask 内需要前端执行的工具调用列表（executor=FRONTEND）
   * @param sessionId 本次 ask 创建/恢复的「工具暂停」会话 ID；前端回喂 FRONTEND 工具结果时使用
   * @param memorySessionId 本次对话的语义记忆会话 ID（需求5）；下次提问带上它即可延续语义记忆
   * @param realModel 本轮实际命中的真实模型名：【不参与 JSON 序列化，用户看不到】， 只给服务内部（如会话历史落库的 model_real 列）做排障与成本核算
   */
  public record ConversationAnswer(
      List<SubAgentResult> subAgent,
      String answer,
      String model,
      TokenUsage usage,
      List<LlmCall> calls,
      List<PendingToolCall> pendingToolCalls,
      String sessionId,
      String memorySessionId,
      /** 真实模型名（仅服务内部使用，绝不输出给调用方） */
      @JsonIgnore String realModel) {
    /** 兼容旧调用方：仅 (subAgent, answer)，其余字段为 null / empty */
    public ConversationAnswer(List<SubAgentResult> subAgent, String answer) {
      this(
          subAgent,
          answer,
          null,
          TokenUsage.EMPTY,
          List.of(),
          List.of(),
          null,
          AgentMemoryService.DEFAULT_SESSION_ID,
          null);
    }
  }

  /** 本次 ask 内的一次 LLM 调用明细 */
  public record LlmCall(String targetAgent, LlmResult result) {}
}
