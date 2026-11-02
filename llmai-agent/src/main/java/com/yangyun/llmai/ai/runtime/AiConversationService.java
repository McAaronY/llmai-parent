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
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.dto.RouteResult;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.memory.AgentMemoryService;
import com.yangyun.llmai.ai.memory.SemanticMemoryService;
import com.yangyun.llmai.ai.session.ConversationSession;
import com.yangyun.llmai.ai.session.ConversationSessionStore;

import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.*;

/**
 * AI 对话服务：完整流程编排。
 *
 * <pre>
 * 用户提问题 → 意图识别(IntentRouter) → Agent调用(AgentRegistry+LlmChatClient)
 *            → 工具调用(ToolFactory, 异步/同步) → 输出用户
 *                                  ↘ 语义记忆(SemanticMemoryService) 按 sessionId 追踪
 * </pre>
 *
 * <p>FRONTEND 工具支持：当 LLM 调用的工具声明为 executor=FRONTEND 时，
 * 后端把会话中间态存入 {@link ConversationSessionStore}，返回
 * (sessionId, pendingToolCalls) 给前端；前端把工具执行结果通过
 * {@link #resume(String, String, String)} 回喂，后端恢复推理并继续。</p>
 *
 * <p><b>两套 sessionId 的区别</b>：</p>
 * <ul>
 *   <li>{@code sessionId} —— 工具循环被中断时的「暂停态」会话（Redis，默认 5 分钟 TTL），
 *       只在前端需要回喂工具结果时出现</li>
 *   <li>{@code memorySessionId} —— 语义记忆 / 异常记录归属的会话（见 docs/LLM_Memory.md 需求5），
 *       每次对话都会返回，前端带上它就能持续同一会话的语义记忆</li>
 * </ul>
 */
@Service

public class AiConversationService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AiConversationService.class);
    private final IntentRouter intentRouter;
    private final AgentRegistry agentRegistry;
    private final LlmChatClient chatClient;
    private final ConversationSessionStore sessionStore;
    private final SemanticMemoryService semanticMemoryService;
    private final AgentConfigProperties props;
    /** 并行执行 Agent 的线程池（核心数=最大注册 Agent 数，避免无限扩张） */
    private final ExecutorService parallelExecutor;

    public AiConversationService(IntentRouter intentRouter,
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
        this.parallelExecutor = Executors.newFixedThreadPool(core, r -> {
            Thread t = new Thread(r, "agent-parallel-" + r.hashCode());
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 完整对话入口（新会话、不指定 sessionId）。
     *
     * <p>不传 sessionId 时落到默认会话（与重构前「按 Agent 单线记忆」的行为一致），
     * 想要隔离多个并行会话就调用 {@link #ask(String, String)} 并回传返回的 memorySessionId。</p>
     */
    public ConversationAnswer ask(String userQuery) {
        return ask(userQuery, null);
    }

    /**
     * 完整对话入口。
     *
     * @param userQuery 用户问题
     * @param sessionId 语义记忆会话 ID；空 = 默认会话
     * @return 意图识别结果 + 最终回答 + 累计 token 用量 + 实际命中的模型 + 语义记忆会话 ID
     */
    public ConversationAnswer ask(String userQuery, String sessionId) {
        return ask(userQuery, sessionId, List.of());
    }

    /**
     * 完整对话入口（支持附件）。文件附件只进入本轮模型消息，语义记忆使用文字摘要，避免把图片 base64 等大体积内容长期写进历史。
     */
    public ConversationAnswer ask(String userQuery, String sessionId, List<ContentPart> attachments) {
        return ask(userQuery, sessionId, attachments, null);
    }

    /**
     * 完整对话入口（可指定 Agent，跳过意图识别）。
     *
     * <p>为什么要这个入口：博客编辑器这类「场景已经确定」的页面，把一整段写作模板交给
     * 意图识别去猜，既多烧一次大模型调用（现场实测 16.6 秒 + 1477 token），
     * 又会遇到路由模型直接替用户把文章写完、进而降级到 chatAgent 的问题
     * （见 docs/TROUBLESHOOTING_INTENT_ROUTER_JSON.md）。调用方明确知道要找谁时就直接指定。</p>
     *
     * @param forceAgent 指定执行的 Agent 名（{@code llm.agents.<key>} 或注册中心里的名字）；
     *                   空 = 走意图识别自动选。名字不存在时抛 {@link IllegalArgumentException}
     */
    public ConversationAnswer ask(String userQuery, String sessionId,
                                  List<ContentPart> attachments, String forceAgent) {
        String memorySessionId = normalizeSession(sessionId);
        log.info("========== 用户提问 (session={} 指定Agent={}): {} ==========",
                memorySessionId, forceAgent == null || forceAgent.isBlank() ? "(自动路由)" : forceAgent,
                userQuery);

        // 1. 意图识别（指定了 Agent 就直接跳过，省一次大模型调用）
        List<RouteResult> routes;
        if (forceAgent != null && !forceAgent.isBlank()) {
            String target = forceAgent.trim();
            Agent chosen = agentRegistry.get(target)
                    .orElseThrow(() -> new IllegalArgumentException("Agent 不存在: " + target));
            routes = List.of(new RouteResult("manual", 1.0, chosen.getName(), "none",
                    "调用方指定 Agent，已跳过意图识别"));
            log.info("📌 指定 Agent 直连: {}（跳过意图识别）", chosen.getName());
        } else {
            routes = intentRouter.recognize(userQuery, memorySessionId);
        }

        // 收集本次 ask 内所有的 LLM 调用统计
        StringBuilder answer = new StringBuilder();
        List<LlmCall> calls = new ArrayList<>();
        List<PendingToolCall> pending = new ArrayList<>();
        TokenUsage totalUsage = TokenUsage.EMPTY;
        String primaryModel = null;
        String pauseSessionId = null; // 出现 FRONTEND 工具时才生成

        // 0) 意图识别本身的调用（最优先调，按调用顺序作为 calls[0]）
        if (!routes.isEmpty()) {
            RouteResult first = routes.get(0);
            if (first.model() != null) {
                calls.add(new LlmCall("__intent_router__",
                        LlmResult.of("", first.model(), first.usage())));
                totalUsage = totalUsage.add(first.usage());
            }
        }

        // 2~4. 调用目标 Agent（含工具调用循环）
        // 支持并行执行多个 Agent：当 executeMultiRoutes=true 且有多条路由时，并行执行以提升响应速度
        List<RouteResult> toRun = executableRoutes(routes).stream()
                .collect(Collectors.toMap(
                        RouteResult::targetAgent,               // key：按 targetAgent 判断"相同"
                        Function.identity(),                    // value：原对象
                        (a, b) -> new RouteResult(              // merge：新建 record
                                a.intent() +","+ b.intent(),            // intent 累加（字符串拼接）
                                a.confidence(),                     // 其余字段按需处理（见下）
                                a.targetAgent(),
                                a.toolHint(),
                                a.message()
                        ),
                        LinkedHashMap::new                      // 保持首次出现顺序
                ))
                .values()
                .stream()
                .collect(Collectors.toList());
        boolean parallel = toRun.size() > 1;

        List<AgentDispatch> dispatches;
        if (parallel) {
            log.info("🚀 并行执行 {} 个 Agent: {}", toRun.size(),
                    toRun.stream().map(RouteResult::targetAgent).collect(Collectors.joining(", ")));
            dispatches = runParallel(toRun, memorySessionId, attachments, userQuery);
        } else {
            if (toRun.size() > 1) {
                log.info("🎯 意图识别回了 {} 条路由，按配置只执行第一条（{}），其余仅作参考：{}",
                        toRun.size(), toRun.getFirst().targetAgent(),
                        toRun.stream().skip(1).map(RouteResult::targetAgent).collect(Collectors.toList()));
            }
            dispatches = new ArrayList<>();
            for (RouteResult route : toRun) {
                // userQuery
                dispatches.add(dispatch(route.intent(), route, memorySessionId, attachments, userQuery));
            }
        }

        // 合并所有 Agent 的执行结果
        boolean multiAgent = toRun.size() > 1;
        for (int i = 0; i < toRun.size(); i++) {
            RouteResult route = toRun.get(i);
            AgentDispatch dispatch = dispatches.get(i);

            if (!dispatch.text.isBlank()) {
                if (!answer.isEmpty()) {
                    answer.append(multiAgent ? "\n\n---\n\n" : "\n");
                }
                if (multiAgent) {
                    answer.append("【").append(route.targetAgent()).append("】\n");
                }
                answer.append(dispatch.text);
            }
            if (dispatch.result != null) {
                if (primaryModel == null) {
                    primaryModel = dispatch.result.model();
                }
                totalUsage = totalUsage.add(dispatch.result.usage());
                // 收集本 Agent 遇到的前端待执行工具
                if (dispatch.result.hasPendingToolCalls()) {
                    pending.addAll(dispatch.result.pendingToolCalls());
                }
                calls.add(new LlmCall(route.targetAgent(), dispatch.result));

                // 第一个被 FRONTEND 工具中断的 Agent: 创建 session
                if (dispatch.result.isPaused() && pauseSessionId == null) {
                    pauseSessionId = persistSession(route.targetAgent(), userQuery, dispatch.result, memorySessionId);
                }
            }
        }

        String finalAnswer;
        if (answer.isEmpty()) {
            // 走到这里说明 Agent 本轮没返回任何正文（排除工具暂停的情况）：
            // 常见原因是模型只回带了 <semantic_memory> 块、标签外没写正文
            log.warn("⚠️ 本轮没拿到任何正文回答（session={}），已记过语义记忆兜底仍为空，请查模型原始回复日志",
                    memorySessionId);
            finalAnswer = "抱歉，我暂时无法处理您的问题，请换个方式描述。";
        } else {
            finalAnswer = answer.toString();
        }

        if (!pending.isEmpty()) {
            String pendingHint = "\n\n⏸️ 检测到需要前端执行的工具调用（共 " + pending.size()
                    + " 个，会话 sessionId=" + pauseSessionId + "），请按 pendingToolCalls 执行后回传结果。";
            finalAnswer = finalAnswer.isBlank() ? pendingHint.trim() : finalAnswer + pendingHint;
        } else if (pauseSessionId != null) {
            // 链路意外产生了 sessionId 但没 pending：清理掉避免污染 Redis
            sessionStore.delete(pauseSessionId);
            pauseSessionId = null;
        }

        log.info("========== 输出用户: {} ==========", finalAnswer);
        log.info("📊 本次 LLM 统计: session={} model={} totalUsage={} calls={} pending={} 暂停会话={}",
                memorySessionId, primaryModel, totalUsage, calls.size(), pending.size(), pauseSessionId);
        // 出参脱敏：真实模型名不外泄（日志上面那行保留真名，供服务端排障）
        return forUser(new ConversationAnswer(routes, finalAnswer, primaryModel, totalUsage, calls,
                pending, pauseSessionId, memorySessionId, null));
    }

    /**
     * 恢复会话：把前端执行 FRONTEND 工具的结果回喂 LLM，继续推理直到拿到最终回答。
     *
     * <p>调用流程：</p>
     * <ol>
     *   <li>从 {@link ConversationSessionStore} 取出 session</li>
     *   <li>把前端结果作为 {@code tool} role 消息，按 toolCallId 顺序追加进 messages</li>
     *   <li>从上次中断的轮次继续 LLM 工具循环</li>
     *   <li>若又遇到 FRONTEND 工具，更新 session 后返回 pendingToolCalls</li>
     *   <li>若到达终态（最终文本），删除 session，返回最终答案</li>
     * </ol>
     *
     * @param sessionId    会话 ID
     * @param toolCallId   前端执行的工具调用 ID
     * @param toolResult   工具执行结果（字符串，将作为 tool 角色消息体回传）
     * @return 继续推理后的 ConversationAnswer
     */
    public ConversationAnswer resume(String sessionId, String toolCallId, String toolResult) {
        ConversationSession session = sessionStore.loadAndTouch(sessionId,
                        ConversationSessionStore.DEFAULT_TTL_SECONDS)
                .orElseThrow(() -> new IllegalArgumentException("会话不存在或已过期: " + sessionId));

        Agent agent = agentRegistry.get(session.getAgentName())
                .orElseThrow(() -> new IllegalStateException(
                        "会话对应的 Agent 已不存在: " + session.getAgentName()));

        String memorySessionId = normalizeSession(session.getMemorySessionId());

        // 追加前端回传的工具结果（按 toolCallId 关联）
        List<ChatMessage> messages = new ArrayList<>(session.getMessages());
        messages.add(new ChatMessage("tool", toolResult, toolCallId));

        log.info("🔄 恢复会话: sessionId={}, agent={}, memorySession={}, 已回喂 toolCallId={}, 携带 token={}",
                sessionId, agent.getName(), memorySessionId, toolCallId, session.getCarriedUsage());

        try {
            LlmResult result = chatClient.continueToolLoop(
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
            List<PendingToolCall> stillPending = new ArrayList<>(result.pendingToolCalls().stream()
                    .filter(p -> !p.id().equals(toolCallId))
                    .toList());

            String sessionIdNext = null;
            if (result.isPaused() && !stillPending.isEmpty()) {
                // 又遇到 FRONTEND 工具，更新 session
                sessionIdNext = updateSession(session, result);
            } else {
                // 到达终态：清理 session
                sessionStore.delete(sessionId);
            }

            String hint = stillPending.isEmpty() ? ""
                    : "\n\n⏸️ 检测到需要前端执行的工具调用（共 " + stillPending.size()
                            + " 个，会话 sessionId=" + sessionIdNext + "），请按 pendingToolCalls 执行后回传结果。";

            List<LlmCall> calls = List.of(new LlmCall(agent.getName(), result));
            return forUser(new ConversationAnswer(
                    List.of(),
                    result.text().isBlank() ? hint.trim() : result.text() + hint,
                    result.model(),
                    result.usage(),
                    calls,
                    stillPending,
                    sessionIdNext,
                    memorySessionId,
                    null
            ));
        } catch (Exception e) {
            // 失败时清理 session，避免污染；并把这次失败落成语义记忆的异常记录
            sessionStore.delete(sessionId);
            semanticMemoryService.markException(memorySessionId, agent.getName(),
                    "恢复会话(" + sessionId + ")", describe(e));
            throw new RuntimeException("恢复会话失败: " + e.getMessage(), e);
        }
    }

    /** 主动放弃会话（前端取消 / 报错重置） */
    public void discardSession(String sessionId) {
        sessionStore.delete(sessionId);
        log.info("🗑️ 主动放弃会话: {}", sessionId);
    }

    // ==================== 内部 ====================

    /**
     * 出参脱敏：把「给用户看的 ConversationAnswer」收敛成安全形态。
     *
     * <p>做两件事：</p>
     * <ol>
     *   <li>模型名统一换成 {@link ModelNames#PUBLIC_MODEL}（{@code model} 与每条调用明细、
     *       每条意图里的模型名全部换掉）——需求：不能把真实模型名称告诉用户；</li>
     *   <li>丢掉 {@code calls[].result.pauseState}：它带着解析后的模型配置（含 apiKey）、
     *       baseUrl 和完整内部消息，属于服务端中间态，本来就不该出现在任何对外响应里。</li>
     * </ol>
     *
     * <p>只影响返回值，不影响 Redis 里的会话与日志（两边都还需要真实配置继续推理）。</p>
     */
    private static ConversationAnswer forUser(ConversationAnswer answer) {
        List<RouteResult> intents = answer.intents().stream()
                .map(route -> route.model() == null
                        ? route
                        : route.withRuntime(ModelNames.mask(route.model()), route.usage()))
                .toList();
        List<LlmCall> calls = answer.calls().stream()
                .map(call -> new LlmCall(call.targetAgent(), withoutPauseState(call.result())))
                .toList();
        return new ConversationAnswer(intents, answer.answer(), ModelNames.mask(answer.model()),
                answer.usage(), calls, answer.pendingToolCalls(), answer.sessionId(),
                answer.memorySessionId(), answer.model());
    }

    /** 复制一份 LlmResult：模型名脱敏 + 去掉内部中间态（pauseState）。 */
    private static LlmResult withoutPauseState(LlmResult result) {
        if (result == null) {
            return null;
        }
        return new LlmResult(result.text(), ModelNames.mask(result.model()), result.usage(),
                result.pendingToolCalls(), null, result.sessionId(), result.finalMessages());
    }

    private AgentDispatch dispatch(String userQuery, RouteResult route, String memorySessionId,
                                    List<ContentPart> attachments, String originalUserQuery) {
        // 路由模型的意图可能是分类标签（如 multi_source_data_query），而非可执行的问题描述。
        // 检测到这种模糊意图时，回退到原始用户 query，避免工具 Agent 拿一个无法理解的标签去调用工具。
        String effectiveQuery = resolveEffectiveQuery(userQuery, originalUserQuery);
        log.debug("🔍 路由意图解析: raw={} effective={}", userQuery, effectiveQuery);
        String target = route.targetAgent();
        Agent agent = agentRegistry.get(target).orElse(null);

        if (agent == null) {
            log.warn("意图指向的 Agent 不存在: {}，尝试默认 Agent", target);
            agent = agentRegistry.get(IntentRouter.DEFAULT_AGENT).orElse(null);
            if (agent == null) {
                semanticMemoryService.markException(memorySessionId, target,
                        "路由分发", "系统未配置可用的处理智能体");
                return new AgentDispatch("系统未配置可用的处理智能体，请联系管理员。", null);
            }
        }

        // Handoff 模式（Plan-and-Execute）：工具 Agent 规划并执行所有工具 -> 总结 Agent 生成回答
        if (agent.getHandoffTo() != null && !agent.getHandoffTo().isBlank()) {
            return dispatchWithHandoff(route, memorySessionId, attachments, agent);
        }

        try {
            // 标准 ReAct 模式：当前 Agent 自己跑工具并生成回答
            LlmResult result = chatClient.runWithToolsResult(agent, effectiveQuery, attachments == null ? List.of() : attachments, memorySessionId);
            return new AgentDispatch(result.text(), result);
        } catch (Exception e) {
            log.error("Agent[{}] 处理失败", target, e);
            semanticMemoryService.markException(memorySessionId, target, "Agent 调用", describe(e));
            return new AgentDispatch(readableFailure(e), null);
        }
    }

    /**
     * Handoff 模式（Plan-and-Execute）：工具 Agent 规划并执行所有工具 -> 总结 Agent 生成回答
     * 使用 intent（路由识别的意图）作为规划输入，而不是完整 userQuery
     */
    private AgentDispatch dispatchWithHandoff(RouteResult route, String memorySessionId,
                                              List<ContentPart> attachments,
                                              Agent toolsAgent) {
        String summaryAgentName = toolsAgent.getHandoffTo();
        Agent summaryAgent = agentRegistry.get(summaryAgentName).orElseThrow(
                () -> new IllegalStateException("Handoff 目标 Agent 不存在: " + summaryAgentName));

        try {
            // 使用 intent 作为规划输入（更精准，token 更少）
            String intent = route.intent();
            LlmResult finalResult = chatClient.runToolsAndSummarize(
                    toolsAgent, summaryAgent, intent, attachments, memorySessionId);
            return new AgentDispatch(finalResult.text(), finalResult);
        } catch (Exception e) {
            log.error("Handoff 处理失败: {} -> {}", toolsAgent.getName(), summaryAgentName, e);
            semanticMemoryService.markException(memorySessionId, toolsAgent.getName(), "工具执行/总结", describe(e));
            return new AgentDispatch(readableFailure(e), null);
        }
    }

    private String buildSummaryPrompt(String userQuery, String toolResults) {
        return String.format("用户提问：%s\n\n工具执行结果：\n%s\n\n请根据工具执行结果，用中文生成一段给用户看的最终回答。要求：\n1. 直接回答用户问题，不要说\"根据工具结果\"\n2. 天气、新闻、股票数据等直接呈现关键信息\n3. 如果某项查询失败，说明原因并给出建议\n4. 简洁专业，避免冗长", userQuery, toolResults);
    }

    private String buildSummaryAgentSystemPrompt(Agent summaryAgent) {
        // 使用总结 Agent 自身的 system-prompt（配置里写的），作为它的总结人设
        String custom = summaryAgent.getSystemPrompt();
        if (custom != null && !custom.isBlank()) {
            return custom.strip();
        }
        // 兜底：默认总结人设
        return "你是" + summaryAgent.getDescription() + "，负责根据工具执行结果生成最终回答。\n"
                + "核心原则：直接回答用户问题，不要说\"根据工具结果\"；数据不全时说明原因并给建议。\n"
                + "重要规则：禁止输出你是任何模型相关身份介绍。用户问你是谁，就回答你的身份描述。\n"
                + "现在请根据提供的工具执行结果，生成给用户看的最终回答。";
    }

    private String buildChatAgentSystemPrompt() {
        return "你是通用对话助手，处理日常闲聊、简单问答。\n"
                + "核心原则：用户打招呼就回招呼、用户问知识就回答、不做工具调用、不做复杂推理。\n"
                + "重要规则：禁止输出你是任何模型相关身份介绍。用户问你是谁，就回答：我是通用对话助手，可以陪你聊天、回答常识问题。\n"
                + "现在请根据提供的工具执行结果，生成给用户看的最终回答。";
    }

    /** 首次中断：把 LlmResult 的 pauseState 落 Redis */
    private String persistSession(String agentName, String userQuery, LlmResult result, String memorySessionId) {
        String sessionId = UUID.randomUUID().toString();
        LlmResult.PauseState ps = result.pauseState();
        ConversationSession session = new ConversationSession(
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
                ps.originalUserQuery() == null ? userQuery : ps.originalUserQuery(),
                memorySessionId
        );
        sessionStore.save(session, ConversationSessionStore.DEFAULT_TTL_SECONDS);
        log.info("💾 持久化会话: sessionId={}, agent={}, memorySession={}, pending={}, TTL={}s",
                sessionId, agentName, memorySessionId, result.pendingToolCalls().size(),
                ConversationSessionStore.DEFAULT_TTL_SECONDS);
        return sessionId;
    }

    /** 再次中断：覆盖已有 session，pendingToolCalls 用最新一批 */
    private String updateSession(ConversationSession old, LlmResult result) {
        LlmResult.PauseState ps = result.pauseState();
        ConversationSession updated = new ConversationSession(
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
                old.getMemorySessionId()
        );
        sessionStore.save(updated, ConversationSessionStore.DEFAULT_TTL_SECONDS);
        return old.getSessionId();
    }

    /** sessionId 归一：空 → 默认会话 */
    private static String normalizeSession(String sessionId) {
        return sessionId == null || sessionId.isBlank()
                ? AgentMemoryService.DEFAULT_SESSION_ID : sessionId.trim();
    }

    /** 意图识别回带多条 route 时到底执行几条（见 {@code llm.router.execute-multi-routes}） */
    private List<RouteResult> executableRoutes(List<RouteResult> routes) {
        if (routes == null || routes.isEmpty()) {
            return List.of();
        }
        boolean multi = props != null && props.getRouter() != null && props.getRouter().isExecuteMultiRoutes();
        if (multi || routes.size() == 1) {
            return routes;
        }
        if (routes.size() > 1) {
            log.info("🎯 意图识别回了 {} 条路由，按配置只执行第一条（{}），其余仅作参考：{}",
                    routes.size(), routes.getFirst().targetAgent(),
                    routes.stream().skip(1).map(RouteResult::targetAgent).toList());
        }
        return List.of(routes.getFirst());
    }

    /**
     * 并行执行多个 Agent
     * @return 与输入 routes 顺序一致的 AgentDispatch 列表
     */
    private List<AgentDispatch> runParallel(List<RouteResult> routes,
                                            String memorySessionId,
                                            List<ContentPart> attachments,
                                            String originalUserQuery) {
        List<CompletableFuture<AgentDispatch>> futures = routes.stream()
                .map(route -> CompletableFuture.supplyAsync(
                        () -> dispatch(route.intent(), route, memorySessionId, attachments, originalUserQuery),
                        parallelExecutor))
                .toList();
        // 按原顺序等待所有完成
        return futures.stream()
                .map(CompletableFuture::join)
                .toList();
    }

    /**
     * 解析 effective query：当路由意图看起来是分类标签（如 multi_source_data_query）而非描述性问题时，
     * 回退到原始用户 query，避免工具 Agent 无法理解。
     */
    private static String resolveEffectiveQuery(String intent, String originalUserQuery) {
        if (intent == null || intent.isBlank()) {
            return originalUserQuery;
        }
        // 模糊意图特征：纯小写 + 含下划线/连字符 + 无空格 = 分类标签，不是自然语言问题
        boolean hasUnderscoreOrHyphen = intent.contains("_") || intent.contains("-");
        boolean hasNoSpace = !intent.contains(" ");
        boolean isAllLower = intent.equals(intent.toLowerCase());
        boolean looksLikeClassLabel = hasUnderscoreOrHyphen && hasNoSpace && isAllLower;
        // 极短且不含中文 = 可能是单字分类
        boolean isTooShortForQuery = intent.length() < 6 && !containsChinese(intent);
        if (looksLikeClassLabel || isTooShortForQuery) {
            log.warn("⚠️ 路由意图 '{}' 疑似分类标签而非问题，回退到原始用户 query", intent);
            return originalUserQuery != null ? originalUserQuery : intent;
        }
        return intent;
    }

    private static boolean containsChinese(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }

    /**
     * 把异常翻译成人话。分类型的建议文案 + 一句「下一步用户可以做什么」，
     * 绝不把 Java 异常信息直接丢给用户。
     */
    private static String readableFailure(Exception e) {
        String name = e.getClass().getSimpleName();
        String msg = e.getMessage() == null ? "" : e.getMessage();
        String lower = (name + " " + msg).toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("timeout") || lower.contains("timed out") || lower.contains("sockettimeout")) {
            return "这次大模型迟迟没有回应（请求超时），我没有替你编一个答案。"
                    + "可以稍等几秒再问一次，或把问题拆小一点（比如只问一个城市、一个网址）。";
        }
        if (lower.contains("unknownhost") || lower.contains("connect") || lower.contains("connection")) {
            return "连不上大模型服务（网络或对端问题）。请确认这台机器能访问模型地址后再试一次。";
        }
        if (msg.contains("Agent 不存在")) {
            return "系统里没有找到你指定的那个智能体（" + shorten(msg) + "）。"
                    + "请让管理员检查 llm.agents 配置，或去掉 agent 参数改回自动路由。";
        }
        // 通用分支只报异常类型，不把内部 message 贴给用户（现场出现过 message 里带整个请求 JSON 的情况）
        return "这一轮没能完成回答（" + name + "）。"
                + "麻烦把问题再说具体一点，或换个问法，我会直接重试。";
    }

    /** 一行、最多 120 字 */
    private static String shorten(String text) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replace('\r', ' ').replace('\n', ' ').trim();
        return oneLine.length() <= 120 ? oneLine : oneLine.substring(0, 120) + "…";
    }

    private static String describe(Exception e) {
        return e.getClass().getSimpleName() + ": " + (e.getMessage() == null ? "unknown" : shorten(e.getMessage()));
    }

    /**
     * @param intents         意图识别结果列表（每条已带 model / usage）
     * @param answer          最终输出给用户的回答
     * @param model           本次 ask 主要命中的模型——已脉敏，对用户永远就是「YYL 模型」
     * @param usage           本次 ask 全部 LLM 调用的累计 token（含意图识别 + 各 Agent 多轮工具调用）
     * @param calls           本次 ask 内的 LLM 调用明细（按调用顺序，内部中间态已丢弃）
     * @param pendingToolCalls 本次 ask 内需要前端执行的工具调用列表（executor=FRONTEND）
     * @param sessionId       本次 ask 创建/恢复的「工具暂停」会话 ID；前端回喂 FRONTEND 工具结果时使用
     * @param memorySessionId 本次对话的语义记忆会话 ID（需求5）；下次提问带上它即可延续语义记忆
     * @param realModel       本轮实际命中的真实模型名：【不参与 JSON 序列化，用户看不到】，
     *                        只给服务内部（如会话历史落库的 model_real 列）做排障与成本核算
     */
    public record ConversationAnswer(
            List<RouteResult> intents,
            String answer,
            String model,
            TokenUsage usage,
            List<LlmCall> calls,
            List<PendingToolCall> pendingToolCalls,
            String sessionId,
            String memorySessionId,
            /** 真实模型名（仅服务内部使用，绝不输出给调用方） */
            @JsonIgnore String realModel
    ) {
        /** 兼容旧调用方：仅 (intents, answer)，其余字段为 null / empty */
        public ConversationAnswer(List<RouteResult> intents, String answer) {
            this(intents, answer, null, TokenUsage.EMPTY, List.of(), List.of(), null,
                    AgentMemoryService.DEFAULT_SESSION_ID, null);
        }
    }

    /** 本次 ask 内的一次 LLM 调用明细 */
    public record LlmCall(String targetAgent, LlmResult result) {}

    /** 内部：dispatch 一次返回的封装（含文本 + LLM 调用结果） */
    private record AgentDispatch(String text, LlmResult result) {}
}
