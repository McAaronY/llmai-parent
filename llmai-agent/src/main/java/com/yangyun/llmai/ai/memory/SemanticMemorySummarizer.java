package com.yangyun.llmai.ai.memory;

import com.yangyun.llmai.ai.client.LlmRequestExecutor;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.client.router.ModelRouter;
import com.yangyun.llmai.ai.dto.TokenUsage;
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
 * 再向大模型发一次「请把这轮对话整理成语义记忆 JSON」的请求，写回记忆存储。
 * 因为发生在主链路之外，用独立线程池，不拖慢用户响应。</p>
 *
 * <p>同一 (sessionId, agentName) 同时只允许一个总结任务在跑，避免连续快速提问时
 * 多条异步任务互相覆盖语义记忆。</p>
 */
@Component
@Slf4j
public class SemanticMemorySummarizer {

    /** 总结请求只要 JSON，不需要大样本输出 */
    private static final int SUMMARY_MAX_TOKENS = 512;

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
     * @return 已提交的未来；被去重/未启用时返回空 future
     */
    public CompletableFuture<SemanticMemory> summarizeAsync(String sessionId, String agentName,
                                                            ResolvedConfig config,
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
        log.info("🧩 提交语义记忆异步补写: session={} agent={} model={}", sessionId, agentName, config.model());
        return CompletableFuture.supplyAsync(() -> {
            try {
                return summarize(sessionId, agentName, config, userQuery, assistantReply);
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
    public SemanticMemory summarize(String sessionId, String agentName, ResolvedConfig config,
                                    String userQuery, String assistantReply) throws Exception {
        ResolvedConfig used = resolveSummaryConfig(config);
        SemanticMemory current = memoryService.findSemantic(sessionId, agentName).orElse(null);
        List<ChatMessage> messages = List.of(
                new ChatMessage("system", "你是语义记忆整理器，只输出 JSON，不输出任何多余文字。"),
                new ChatMessage("user", codec.renderSummarizePrompt(current, userQuery, assistantReply)));

        long start = System.currentTimeMillis();
        ChatResponse resp = requestExecutor.chat(used, messages);
        TokenUsage usage = LlmRequestExecutor.toUsage(resp.usage());
        String raw = requestExecutor.content(resp);
        log.info("🧩 语义记忆补写模型返回: session={} agent={} model={} tokens={} 耗时={}ms",
                sessionId, agentName, used.model(), usage.totalTokens(), System.currentTimeMillis() - start);

        SemanticMemory parsed = codec.parseJson(sessionId, agentName,
                LlmRequestExecutor.extractJson(raw));
        if (parsed == null) {
            log.warn("🧩 语义记忆补写解析失败（模型返回不是合法 JSON）: session={} agent={} 原文={}",
                    sessionId, agentName, abbreviate(raw));
            return null;
        }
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

    /** 总结只要一小段 JSON，压小 max_tokens 省成本；temperature 调低保证稳定 */
    private ResolvedConfig withSummaryBudget(ResolvedConfig config) {
        return new ResolvedConfig(config.baseUrl(), config.apiKey(), config.model(),
                0.0, SUMMARY_MAX_TOKENS, config.memoryEnabled());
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
        if (text == null) {
            return "";
        }
        String one = text.replace('\n', ' ');
        return one.length() <= 200 ? one : one.substring(0, 200) + "...";
    }
}
