package com.yangyun.llmai.ai.memory;

import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * 语义记忆服务：把「语义记忆怎么进 prompt、怎么从回复里取回来、没写就异步补」这条链路收口。
 *
 * <p>对应 {@code docs/LLM_Memory.md} 的开发需求：</p>
 * <ol>
 *   <li>需求1：在原有滑动窗口记忆之外增加语义记忆 —— {@link SemanticMemory} + {@link MemoryRecord}</li>
 *   <li>需求2：提问前先判断有没有语义记忆，有就连同需求一起提交 —— {@link #prepareForQuestion}</li>
 *   <li>需求3：让大模型回带当前语义记忆并替换存储 —— {@link #applyReply}</li>
 *   <li>需求4：当轮没总结就异步再问一次 —— {@link #summarizeLater}</li>
 *   <li>需求5：语义记忆与 sessionId 关联 —— 所有方法都带 sessionId，落库到同一条实体记录</li>
 * </ol>
 */
@Service
@Slf4j
public class SemanticMemoryService {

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
        log.info("🧠 语义记忆已装配: enabled={} 异步补写={} 滑动窗口记忆保持原样",
                props.isEnabled(), props.isAsyncEnabled());
    }

    public boolean isEnabled() {
        return props.isEnabled();
    }

    /**
     * 需求2：提问前的准备 —— 判断系统里是否已存在语义记忆。
     *
     * <p>没有就先落一条「开始」状态的语义记忆；上一任务已是终态又继续提问，
     * 状态回到「开始」，让模型知道这是新任务。</p>
     *
     * @return 当前语义记忆（未启用语义记忆时返回 null）
     */
    public SemanticMemory prepareForQuestion(String sessionId, String agentName, String userQuery) {
        if (!props.isEnabled()) {
            return null;
        }
        Optional<SemanticMemory> existing = memoryService.findSemantic(sessionId, agentName);
        if (existing.isEmpty()) {
            log.info("🧩 会话[{}] Agent[{}] 尚无语义记忆，创建「开始」状态记忆", sessionId, agentName);
            return memoryService.startTask(sessionId, agentName, brief(userQuery));
        }
        SemanticMemory memory = existing.get();
        if (memory.isFinished()) {
            log.info("🧩 会话[{}] 上一任务已是终态({})，本轮按新任务处理",
                    sessionId, memory.getStatus() == null ? "-" : memory.getStatus().label());
            memoryService.updateSemanticStatus(sessionId, agentName, TaskStatus.START, null);
            memory.setStatus(TaskStatus.START);
        }
        return memory;
    }

    /**
     * 渲染要连同用户提问一起提交给大模型的语义记忆提示块。
     *
     * @return 未启用语义记忆时返回 null（调用方就不插这条 system 消息）
     */
    public String promptBlock(SemanticMemory semantic, String sessionId) {
        if (!props.isEnabled()) {
            return null;
        }
        return codec.renderPrompt(semantic, sessionId);
    }

    /**
     * 需求3：解析大模型回复里的语义记忆，替换存储，并返回剥掉协议标签后的正文。
     *
     * @param updated=false 表示模型当轮没按协议回带语义记忆，调用方应走 {@link #summarizeLater}
     */
    public ApplyResult applyReply(String sessionId, String agentName, String reply) {
        if (!props.isEnabled()) {
            return new ApplyResult(reply, false);
        }
        SemanticMemoryCodec.ParsedReply parsed = codec.parseReply(sessionId, agentName, reply);
        if (parsed.updated()) {
            memoryService.saveSemantic(parsed.semantic());
        }
        return new ApplyResult(parsed.answer(), parsed.updated());
    }

    /** 需求4：模型当轮没总结语义记忆时，异步再发一次请求补写 */
    public CompletableFuture<SemanticMemory> summarizeLater(String sessionId, String agentName,
                                                            ResolvedConfig config,
                                                            String userQuery, String assistantReply) {
        if (!props.isEnabled()) {
            return CompletableFuture.completedFuture(null);
        }
        return summarizer.summarizeAsync(sessionId, agentName, config, userQuery, assistantReply);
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
}
