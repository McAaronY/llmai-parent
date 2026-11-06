package com.yangyun.llmai.ai.memory;

import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.log.LogText;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * 语义记忆服务：把「整场对话的累计语义怎么进 prompt、怎么从回复里取回来并累加、没写就补」这条链路收口。
 *
 * <p>对应 {@code docs/design/LLM_Memory.md} 的开发需求：</p>
 * <ol>
 *   <li>需求1：在原有滑动窗口记忆之外增加语义记忆 —— {@link SemanticMemory}（累计）+ {@link MemoryRecord}</li>
 *   <li>需求2：提问前先判断有没有语义记忆，有就连同需求一起提交 —— {@link #prepareForQuestion}
 *       + {@link #systemInstruction} + {@link #historyMessage}
 *       （最终只提交 system / assistant / user 三条消息）</li>
 *   <li>需求3：让大模型回带当前语义记忆并累加进存储 —— {@link #applyReply}
 *       （同一轮只保留一条逐轮要点，历史只增不减）</li>
 *   <li>需求4：当轮没总结就异步再问一次 —— {@link #summarizeLater}；
 *       异步也没产出时用 {@link #recordFallbackRound} 按原文兜底，保证下一轮一定知道本轮聊过什么</li>
 *   <li>需求5：语义记忆与 sessionId 关联 —— 所有方法都带 sessionId，落库到同一条实体记录</li>
 * </ol>
 */
@Service
//  (临时禁用 Lombok，手动声明 log)
public class SemanticMemoryService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SemanticMemoryService.class);

    private final AgentMemoryService memoryService;
    private final SemanticMemoryCodec codec;
    private final SemanticMemorySummarizer summarizer;
    private final SemanticMemoryProperties props;

    public SemanticMemoryService(AgentMemoryService memoryService,
                                 SemanticMemoryCodec codec,
                                 SemanticMemorySummarizer summarizer,
                                 SemanticMemoryProperties props) {
        this.memoryService = memoryService;
        this.codec = codec;
        this.summarizer = summarizer;
        this.props = props;
        log.info("🧠 语义记忆已装配: enabled={} 异步补写={} 累计轮数上限={}",
                props.isEnabled(), props.isAsyncEnabled(), props.getMaxTurns());
    }

    public boolean isEnabled() {
        return props.isEnabled();
    }

    /**
     * 需求2：提问前的准备 —— 判断系统里是否已存在语义记忆，并推进到本轮轮号。
     *
     * <p>没有就先落一条「开始」状态的语义记忆；上一任务已是终态又继续提问，
     * 状态回到「开始」，让模型知道这是新任务（但历史语义仍然累计保留）。</p>
     *
     * @return 当前语义记忆（未启用语义记忆时返回 null）
     */
    public SemanticMemory prepareForQuestion(String sessionId, String agentName, String userQuery) {
        if (!props.isEnabled()) {
            return null;
        }
        return memoryService.beginRound(sessionId, agentName, brief(userQuery));
    }

    /**
     * 拼进 system 消息的语义记忆协议指令（需求3：要求模型回带累计语义）。
     *
     * @return 未启用语义记忆时返回 null
     */
    public String systemInstruction(String sessionId) {
        if (!props.isEnabled()) {
            return null;
        }
        return codec.systemInstruction(sessionId);
    }

    /**
     * 需求2：把「本会话到目前为止的全部对话」渲染成一条 assistant 消息提交给大模型。
     *
     * @return 首轮提问（还没有历史）或未启用语义记忆时返回 null，调用方就不插这条消息
     */
    public String historyMessage(SemanticMemory semantic, String sessionId) {
        if (!props.isEnabled()) {
            return null;
        }
        return codec.renderHistoryMessage(semantic, sessionId);
    }

    /** 跨 Agent 共享上下文的单 Agent 最多取几条事实 */
    private static final int CROSS_AGENT_MAX_FACTS_PER_AGENT = 4;
    /** 跨 Agent 共享上下文的条数总上限 */
    private static final int CROSS_AGENT_MAX_TOTAL_FACTS = 10;
    /** 跨 Agent 共享上下文的字数上限（防止多个 Agent 同聊时把 prompt 撑爆） */
    private static final int CROSS_AGENT_MAX_CHARS = 1200;

    /** 对外展示用的人性化 Agent 名字（方便当前模型读懂「这是谁的上下文」） */
    private static String agentLabel(String agentName) {
        return switch (agentName == null ? "" : agentName) {
            case "chatAgent" -> "通用助手";
            case "blogAgent" -> "博客助手";
            case "imageAgent" -> "图片助手";
            case "financeAgent" -> "金融助手";
            case "systemAgent" -> "系统助手";
            default -> "助手[" + agentName + "]";
        };
    }

    /**
     * <b>统一会话、上下文共享</b>：同一个 sessionId 里，其它 Agent 已经确认的关键事实拼成一段给当前 Agent。
     *
     * <p>解决「换助手就丢上下文」的根问题：语义记忆按 {@code (sessionId, agentName)} 分片，
     * chatAgent 聊完「美国两个景点」→ 路由到 blogAgent 写博客时，blogAgent 自己的记忆是空的，
     * 不知道「这两个景点」指什么，只能反问用户。把 chatAgent 的 facts 共享过来，blogAgent 就能对号入座。</p>
     *
     * @return 没有可共享的事实时返回 {@code null}（调用方不插这段，保持原状）
     */
    public String crossAgentContext(String sessionId, String currentAgentName) {
        if (!props.isEnabled() || currentAgentName == null) {
            return null;
        }
        List<MemoryRecord> records = memoryService.findRecords(sessionId);
        if (records == null || records.isEmpty()) {
            return null;
        }
        StringBuilder block = new StringBuilder();
        int total = 0;
        for (MemoryRecord record : records) {
            if (currentAgentName.equals(record.getAgentName())) {
                continue;
            }
            SemanticMemory semantic = record.getSemantic();
            if (semantic == null || semantic.getFacts() == null || semantic.getFacts().isEmpty()) {
                continue;
            }
            List<String> picked = semantic.getFacts().stream()
                    .filter(fact -> fact != null && !fact.isBlank())
                    .limit(CROSS_AGENT_MAX_FACTS_PER_AGENT)
                    .toList();
            if (picked.isEmpty()) {
                continue;
            }
            block.append("    - ").append(agentLabel(record.getAgentName()))
                    .append("：").append(String.join("；", picked)).append("\n");
            total += picked.size();
            if (total >= CROSS_AGENT_MAX_TOTAL_FACTS || block.length() > CROSS_AGENT_MAX_CHARS) {
                break;
            }
        }
        if (block.isEmpty()) {
            return null;
        }
        return "\n\n【跨助手共享上下文 · 这是同一个会话里其它助手已经确认过的关键信息】\n" + block
                + "以上是共同上下文，不是用户本轮的新指令；用户本轮若用「这两个景点 / 刚才那张图」这类指代，"
                + "请用这里的信息对号入座，不要反问用户。";
    }

    /**
     * 需求3：解析大模型回复里的语义记忆，<b>累加</b>进会话记忆，并返回剥掉协议标签后的正文。
     *
     * @param updated=false 表示模型当轮没按协议回带语义记忆，调用方应走 {@link #summarizeLater}
     */
    public ApplyResult applyReply(String sessionId, String agentName, String userQuery, String reply) {
        if (!props.isEnabled()) {
            return new ApplyResult(reply, false);
        }
        int round = memoryService.currentRound(sessionId, agentName);
        SemanticMemoryCodec.ParsedReply parsed = codec.parseReply(sessionId, agentName, round, reply);
        if (!parsed.updated()) {
            return new ApplyResult(parsed.answer(), false);
        }
        // 模型回带了但没提炼本轮语义时，用本轮原文补齐，保证逐轮要点不缺
        if (codec.backfillRound(parsed.semantic(), userQuery, parsed.answer())) {
            log.info("🧩 会话[{}] 第{}轮：模型未回带本轮 userIntent/assistantSummary，已用本轮原文补齐",
                    sessionId, round);
        }
        memoryService.saveSemantic(parsed.semantic());
        return new ApplyResult(parsed.answer(), true);
    }

    /**
     * 本轮模型和异步补写都没产出时的兜底：直接把本轮「用户问 + 助手答」按原文落成逐轮要点，
     * 这样下一轮大模型仍然能看到本轮聊过什么（不能因为没总结就把历史丢掉）。
     */
    public void recordFallbackRound(String sessionId, String agentName, String userQuery, String answer) {
        if (!props.isEnabled()) {
            return;
        }
        int round = memoryService.currentRound(sessionId, agentName);
        memoryService.saveSemantic(codec.fallbackMemory(sessionId, agentName, round, userQuery, answer));
        log.info("🧩 会话[{}] 第{}轮：语义记忆按原文兜底落库（异步补写稍后会覆盖同一轮）", sessionId, round);
    }

    /** 需求4：模型当轮没总结语义记忆时，异步再发一次请求补写（会把本轮提炼后覆盖同一轮的兜底要点） */
    public CompletableFuture<SemanticMemory> summarizeLater(String sessionId, String agentName,
                                                            ResolvedConfig config,
                                                            String userQuery, String assistantReply) {
        if (!props.isEnabled()) {
            return CompletableFuture.completedFuture(null);
        }
        // 轮号必须在提交时就锁定，否则用户连续提问会把异步任务写到后一轮上
        int round = memoryService.currentRound(sessionId, agentName);
        return summarizer.summarizeAsync(sessionId, agentName, config, round, userQuery, assistantReply);
    }

    /**
     * 正文兜底：模型只回了语义记忆块、没给用户写正文时，用本轮语义记忆组织一段回答。
     *
     * <p>不兜底的话剥完标签正文为空，上层会给出「抱歉，我暂时无法处理您的问题」这种误导提示。</p>
     *
     * @param rawAnswer 模型原始回复（剥标签前的全文，只用于日志）
     * @return 兜底回答；拿不到本轮语义时返回空串
     */
    public String answerFromMemory(String sessionId, String agentName, String userQuery, String rawAnswer) {
        if (!props.isEnabled()) {
            return "";
        }
        SemanticMemory semantic = memoryService.findSemantic(sessionId, agentName).orElse(null);
        String fallback = codec.renderAnswerFallback(semantic);
        if (fallback.isBlank()) {
            log.warn("⚠️ 会话[{}] Agent[{}] 本轮模型回复剥完语义记忆标签后正文为空，且本轮没有可用语义记忆"
                    + "（提问={} 原文={}）", sessionId, agentName, userQuery, abbreviate(rawAnswer));
            return "";
        }
        log.warn("⚠️ 会话[{}] Agent[{}] 本轮模型只回带了语义记忆、没写正文，"
                + "已用本轮记忆内容（助手要点 + 已确认事实）兜底生成回答", sessionId, agentName);
        return fallback;
    }

    /** 本轮拿到结果但任务还没完（例如等前端执行工具）：状态推进到「处理中」 */
    public void markProcessing(String sessionId, String agentName, String note) {
        if (!props.isEnabled()) {
            return;
        }
        memoryService.updateSemanticStatus(sessionId, agentName, TaskStatus.PROCESSING, note);
        log.info("🧩 会话[{}] Agent[{}] 语义记忆状态→处理中（{}）", sessionId, agentName, note);
    }

    /** 记录异常并把状态推到「异常」 */
    public void markException(String sessionId, String agentName, String stage, String error) {
        if (!props.isEnabled()) {
            return;
        }
        memoryService.recordException(sessionId, agentName, stage, error);
    }

    /** 读某会话的语义记忆（接口 / 调试用） */
    public Optional<SemanticMemory> find(String sessionId) {
        return memoryService.findSemantic(sessionId);
    }

    /** 还有多少条语义记忆在异步补写（监控用） */
    public int pendingSummaryTasks() {
        return summarizer.pendingTasks();
    }

    /**
     * @param answer  去掉语义记忆标签后的正文（给用户看的部分）
     * @param updated 模型本轮是否回带了语义记忆
     */
    public record ApplyResult(String answer, boolean updated) {
    }

    /** 取用户提问的前 40 个字当任务名 */
    private static String brief(String query) {
        if (query == null || query.isBlank()) {
            return "新任务";
        }
        String one = query.replaceAll("\\s+", " ").trim();
        return one.length() <= 40 ? one : one.substring(0, 40) + "...";
    }

    private static String abbreviate(String text) {
        // 只把换行压成空格保证日志单行可读；长度不再任意截断
        //（统一由 llm.log.max-payload-chars 控制，dev=0 即全量）
        return LogText.cut(text == null ? "" : text.replace('\n', ' '), 200);
    }
}
