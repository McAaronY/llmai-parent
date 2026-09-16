package com.yangyun.llmai.ai.memory;

import com.yangyun.llmai.ai.client.LlmRequestExecutor;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.client.router.ModelRouter;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.log.LogText;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 语义记忆异步总结器（需求4）。
 *
 * <p>大模型当轮没有按协议回带语义记忆时，在回答已经返回给用户之后，
 * 再向大模型发一次「请把本轮对话并入累计语义记忆」的请求，写回记忆存储。
 * 因为发生在主链路之外，用独立线程池，不拖慢用户响应。</p>
 *
 * <p>写回时带上当轮的 {@code round}：{@link SemanticMemory#accumulateFrom} 会按轮号归位，
 * 所以异步补写只会把同一轮的「系统兜底要点」提炼成真正的语义要点，不会重复追加历史。</p>
 *
 * <p>同一 (sessionId, agentName) 同时只允许一个总结任务在跑，避免连续快速提问时
 * 多条异步任务互相覆盖语义记忆。</p>
 */
@Component
@Slf4j
public class SemanticMemorySummarizer {

    /** 兜底的输出预算（配置给了非正数时用它）：见 {@code llm.semantic-memory.summarizer-max-tokens} */
    private static final int FALLBACK_SUMMARY_MAX_TOKENS = 1500;

    private final LlmRequestExecutor requestExecutor;
    private final ModelRouter modelRouter;
    private final AgentMemoryService memoryService;
    private final SemanticMemoryCodec codec;
    private final SemanticMemoryProperties props;

    /** 正在跑的任务：sessionId|agentName */
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor executor;

    public SemanticMemorySummarizer(LlmRequestExecutor requestExecutor,
                                    ModelRouter modelRouter,
                                    AgentMemoryService memoryService,
                                    SemanticMemoryCodec codec,
                                    SemanticMemoryProperties props) {
        this.requestExecutor = requestExecutor;
        this.modelRouter = modelRouter;
        this.memoryService = memoryService;
        this.codec = codec;
        this.props = props;
        this.executor = new ThreadPoolExecutor(1, 2, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(64),
                runnable -> {
                    Thread thread = new Thread(runnable, "semantic-memory-summarizer");
                    thread.setDaemon(true);
                    return thread;
                });
        this.executor.setRejectedExecutionHandler((runnable, pool) ->
                log.warn("⚠️ 语义记忆异步总结队列已满（{}），丢弃本次补写任务", pool.getQueue().size()));
    }

    /**
     * 提交一次异步总结。
     *
     * @param config 本轮 Agent 实际使用的模型配置（总结用同一个模型，避免额外配置）
     * @param round  本轮轮号（提交时锁定，避免用户接着提问导致写错轮次）
     * @return 已提交的未来；被去重/未启用时返回空 future
     */
    public CompletableFuture<SemanticMemory> summarizeAsync(String sessionId, String agentName,
                                                            ResolvedConfig config, int round,
                                                            String userQuery, String assistantReply) {
        if (!props.isAsyncEnabled()) {
            log.debug("语义记忆异步补写未开启（llm.semantic-memory.async-enabled=false）");
            return CompletableFuture.completedFuture(null);
        }
        String key = sessionId + "|" + agentName;
        if (!inFlight.add(key)) {
            log.info("🧩 语义记忆补写任务已在运行，跳过本次: {}", key);
            return CompletableFuture.completedFuture(null);
        }
        log.info("🧩 提交语义记忆异步补写: session={} agent={} 第{}轮 model={}",
                sessionId, agentName, round, config.model());
        return CompletableFuture.supplyAsync(() -> {
            try {
                return summarize(sessionId, agentName, config, round, userQuery, assistantReply);
            } catch (Exception e) {
                log.warn("语义记忆异步补写失败 session={} agent={}: {}", sessionId, agentName, e.getMessage());
                memoryService.recordException(sessionId, agentName, "语义记忆异步总结", describe(e));
                return null;
            } finally {
                inFlight.remove(key);
            }
        }, executor);
    }

    /** 同步执行一次总结（异步任务内部使用，也便于测试直接调用） */
    public SemanticMemory summarize(String sessionId, String agentName, ResolvedConfig config, int round,
                                    String userQuery, String assistantReply) throws Exception {
        ResolvedConfig used = resolveSummaryConfig(config);
        SemanticMemory current = memoryService.findSemantic(sessionId, agentName).orElse(null);
        List<ChatMessage> messages = List.of(
                new ChatMessage("system", "你是语义记忆整理器，只输出 JSON，不输出任何多余文字。"),
                new ChatMessage("user", codec.renderSummarizePrompt(current, round, userQuery, assistantReply)));

        long start = System.currentTimeMillis();
        ChatResponse resp = requestExecutor.chat(used, messages);
        TokenUsage usage = LlmRequestExecutor.toUsage(resp.usage());
        String raw = requestExecutor.content(resp);
        log.info("🧩 语义记忆补写模型返回: session={} agent={} 第{}轮 model={} tokens={} 耗时={}ms",
                sessionId, agentName, round, used.model(), usage.totalTokens(), System.currentTimeMillis() - start);

        // 被 max_tokens 截断时 JSON 一定不完整，先喊出来，别让人去猜「这轮上下文怎么丢了」
        if ("length".equalsIgnoreCase(resp.finishReasonOfFirstChoice())) {
            log.warn("⚠️ 语义记忆补写被输出上限截断（finish_reason=length）: session={} agent={} 第{}轮 "
                    + "请调大 llm.semantic-memory.summarizer-max-tokens（当前 {}）",
                    sessionId, agentName, round, props.getSummarizerMaxTokens());
        }

        SemanticMemory parsed = codec.parseJson(sessionId, agentName, round,
                LlmRequestExecutor.extractJson(raw));
        if (parsed == null) {
            log.warn("🧩 语义记忆补写解析失败（模型返回不是合法 JSON）: session={} agent={} 原文={}",
                    sessionId, agentName, abbreviate(raw));
            return null;
        }
        // 本轮要点模型没写时用原文兜底（历史仍然由后端累计）
        codec.backfillRound(parsed, userQuery, assistantReply);
        parsed.setSource(SemanticMemorySource.MODEL_ASYNC);
        memoryService.saveSemantic(parsed);
        return parsed;
    }

    /** 有排队中的任务数，日志 / 监控用 */
    public int pendingTasks() {
        return executor.getQueue().size() + inFlight.size();
    }

    /** 配置了专用总结模型就用它，否则沿用本轮 Agent 的模型配置 */
    private ResolvedConfig resolveSummaryConfig(ResolvedConfig config) {
        String key = props.getAsyncConfigKey();
        if (key == null || key.isBlank()) {
            return withSummaryBudget(config);
        }
        ResolvedConfig dedicated = modelRouter.select(key);
        log.debug("语义记忆总结使用专用模型配置 {}（model={}）", key, dedicated.model());
        return withSummaryBudget(dedicated);
    }

    /**
     * 总结请求 temperature 调 0 保证格式稳定；输出预算取
     * {@code llm.semantic-memory.summarizer-max-tokens}（写死 512 会把语义记忆 JSON 拦腰截断）。
     */
    private ResolvedConfig withSummaryBudget(ResolvedConfig config) {
        int maxTokens = props.getSummarizerMaxTokens() > 0
                ? props.getSummarizerMaxTokens() : FALLBACK_SUMMARY_MAX_TOKENS;
        return new ResolvedConfig(config.baseUrl(), config.apiKey(), config.model(),
                0.0, maxTokens, config.memoryEnabled());
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("🧩 语义记忆异步总结线程池已关闭");
    }

    private static String describe(Exception e) {
        return e.getClass().getSimpleName() + ": " + (e.getMessage() == null ? "unknown" : e.getMessage());
    }

    private static String abbreviate(String text) {
        // 日志专用：只把换行压成空格保证单行，长度不再任意截断（统一由 llm.log.max-payload-chars 控制）
        return LogText.cut(text == null ? "" : text.replace('\n', ' '), 200);
    }
}
