package com.yangyun.llmai.ai.memory;

import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.log.LogText;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 默认记忆服务：把请求转成对 {@link MemoryRecord} 实体的读写，存储交给 {@link MemoryStore}。
 *
 * <p>三类数据（历史 / 语义 / 异常）都落在同一条实体记录上，所以按 sessionId
 * 就能拉出「这个会话跟哪些 Agent 说过话、任务到哪一步、中间错在哪」。</p>
 */
@Service
//  (临时禁用 Lombok，手动声明 log)
public class DefaultAgentMemoryService implements AgentMemoryService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DefaultAgentMemoryService.class);

    /** 异常记录最多保留多少条（超过丢最旧的） */
    private static final int MAX_EXCEPTIONS = 20;

    /** 系统备注前缀（例如「等待前端执行工具」），只保留最新一条 */
    private static final String SYSTEM_NOTE_PREFIX = "系统: ";

    private final MemoryStore store;
    private final AgentConfigProperties props;
    private final SemanticMemoryProperties semanticProps;
    /** 异步写入执行器：core=4, max=16, queue=200, prefix=async-memory- */
    private final Executor asyncExecutor;

    public DefaultAgentMemoryService(MemoryStore store, AgentConfigProperties props,
                                     SemanticMemoryProperties semanticProps) {
        this.store = store;
        this.props = props;
        this.semanticProps = semanticProps;
        // 内部创建异步执行器（避免依赖 app 模块的 AsyncConfig，防止循环依赖）
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("async-memory-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        executor.initialize();
        this.asyncExecutor = executor;

        log.info("🧠 记忆服务已装配：store={} 滑动窗口={} 轮 语义记忆累计上限={} 轮 异步执行器=async-memory-",
                store.name(), props.getMemoryMaxRounds(), semanticProps.getMaxTurns());
    }

    // ==================== 历史记录 ====================

    @Override
    public void append(String agentKey, String role, String content) {
        append(DEFAULT_SESSION_ID, agentKey, role, content);
    }

    @Override
    public void append(String sessionId, String agentKey, String role, String content) {
        if (content == null || content.isBlank()) {
            return;
        }
        int maxEntries = Math.max(1, props.getMemoryMaxRounds()) * 2;
        String session = sessionOf(sessionId);
        CompletableFuture.runAsync(() -> {
            try {
                store.update(session, agentKey, record -> record.appendHistory(role, content, maxEntries));
                log.debug("📝 记忆[{}][{}] 追加 {} 消息（异步）：{}", agentKey, session, role, abbreviate(content));
            } catch (Exception e) {
                log.warn("⚠️ 记忆异步追加失败: session={} agent={} role={}", session, agentKey, role, e);
            }
        }, asyncExecutor);
    }

    @Override
    public List<MemoryEntry> getHistory(String agentKey) {
        List<MemoryEntry> merged = new ArrayList<>();
        store.findAll().stream()
                .filter(record -> agentKey.equals(record.getAgentName()))
                .forEach(record -> merged.addAll(record.getHistory()));
        return merged;
    }

    @Override
    public List<MemoryEntry> getHistory(String sessionId, String agentKey) {
        MemoryRecord record = store.find(sessionOf(sessionId), agentKey);
        return record == null ? List.of() : List.copyOf(record.getHistory());
    }

    @Override
    public List<MemoryEntry> getRecentHistory(String agentKey, int rounds) {
        return recent(getHistory(agentKey), rounds);
    }

    @Override
    public List<MemoryEntry> getRecentHistory(String sessionId, String agentKey, int rounds) {
        return recent(getHistory(sessionId, agentKey), rounds);
    }

    @Override
    public void clear(String agentKey) {
        int deleted = store.deleteByAgent(agentKey);
        log.info("🗑️ 清除 Agent[{}] 记忆 {} 条", agentKey, deleted);
    }

    @Override
    public void clearSession(String sessionId) {
        int deleted = store.deleteSession(sessionOf(sessionId));
        log.info("🗑️ 清除会话[{}] 记忆 {} 条", sessionOf(sessionId), deleted);
    }

    @Override
    public Map<String, List<MemoryEntry>> getAllHistories() {
        Map<String, List<MemoryEntry>> map = new LinkedHashMap<>();
        for (MemoryRecord record : store.findAll()) {
            map.computeIfAbsent(record.getAgentName(), k -> new ArrayList<>()).addAll(record.getHistory());
        }
        return map;
    }

    // ==================== 语义记忆 ====================

    @Override
    public Optional<SemanticMemory> findSemantic(String sessionId) {
        return store.findBySession(sessionOf(sessionId)).stream()
                .map(MemoryRecord::getSemantic)
                .filter(Objects::nonNull)
                .max(Comparator.comparing(SemanticMemory::getUpdatedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    @Override
    public Optional<SemanticMemory> findSemantic(String sessionId, String agentKey) {
        MemoryRecord record = store.find(sessionOf(sessionId), agentKey);
        return record == null || record.getSemantic() == null
                ? Optional.empty()
                : Optional.of(record.getSemantic());
    }

    @Override
    public void saveSemantic(SemanticMemory semantic) {
        if (semantic == null || semantic.getAgentName() == null) {
            log.warn("⚠️ 语义记忆缺少 agentName，忽略: {}", semantic);
            return;
        }
        String sessionId = sessionOf(semantic.getSessionId());
        String agentName = semantic.getAgentName();
        SemanticMemoryBudget budget = semanticProps.budget();
        SemanticMemory semanticCopy = semantic.copy();

        CompletableFuture.runAsync(() -> {
            try {
                SemanticMemory[] holder = new SemanticMemory[1];
                store.update(sessionId, agentName,
                        record -> {
                            record.mergeSemantic(semanticCopy, budget);
                            holder[0] = record.getSemantic();
                        });
                SemanticMemory merged = holder[0];
                log.info("🧩 累计语义记忆(异步): session={} agent={} 状态={} 第{}轮 已累计{}轮要点 事实{}条 版本={} 来源={}",
                        sessionId, agentName,
                        merged == null ? semantic.getStatus() : merged.getStatus(),
                        semantic.getRound(),
                        merged == null ? 0 : merged.getTurns().size(),
                        merged == null ? 0 : merged.getFacts().size(),
                        merged == null ? semantic.getVersion() : merged.getVersion(),
                        semantic.getSource() == null ? "-" : semantic.getSource().label());
            } catch (Exception e) {
                log.warn("⚠️ 语义记忆异步保存失败: session={} agent={}", sessionId, agentName, e);
            }
        }, asyncExecutor);
    }

    @Override
    public SemanticMemory beginRound(String sessionId, String agentKey, String taskBrief) {
        String session = sessionOf(sessionId);
        SemanticMemory[] holder = new SemanticMemory[1];
        store.update(session, agentKey, record -> holder[0] = record.beginRound(taskBrief));
        SemanticMemory current = holder[0];
        if (current != null) {
            log.info("🧩 会话[{}] Agent[{}] 进入第 {} 轮提问（已累计 {} 轮要点，状态={}）",
                    session, agentKey, current.getRound(), current.getTurns().size(), current.getStatus());
        }
        return current;
    }

    @Override
    public int currentRound(String sessionId, String agentKey) {
        return findSemantic(sessionId, agentKey).map(SemanticMemory::getRound).orElse(0);
    }

    @Override
    public void updateSemanticStatus(String sessionId, String agentKey, TaskStatus status, String note) {
        String session = sessionOf(sessionId);
        CompletableFuture.runAsync(() -> {
            try {
                store.update(session, agentKey, record -> {
                    SemanticMemory semantic = record.getSemantic();
                    if (semantic == null) {
                        record.initSemantic(SemanticMemory.startTask(session, agentKey, note));
                        semantic = record.getSemantic();
                    }
                    semantic.setStatus(status);
                    if (note != null && !note.isBlank()) {
                        if (status == TaskStatus.EXCEPTION) {
                            semantic.setError(note);
                        } else {
                            // 系统备注只留最新一条，避免多轮累积把 prompt 越写越长
                            semantic.getNextActions().removeIf(action -> action.startsWith(SYSTEM_NOTE_PREFIX));
                            semantic.getNextActions().add(SYSTEM_NOTE_PREFIX + note);
                        }
                    }
                    semantic.setUpdatedAt(LocalDateTime.now());
                });
            } catch (Exception e) {
                log.warn("⚠️ 语义状态异步更新失败: session={} agent={} status={}", session, agentKey, status, e);
            }
        }, asyncExecutor);
    }

    // ==================== 异常记录 ====================

    @Override
    public void recordException(String sessionId, String agentKey, String stage, String error) {
        String session = sessionOf(sessionId);
        // 异常记录和状态更新串行执行（保证顺序），但整体异步不阻塞主线程
        CompletableFuture.runAsync(() -> {
            try {
                store.update(session, agentKey, record -> record.recordException(stage, error, MAX_EXCEPTIONS));
                // 任务状态同步成「异常」，下一轮提问大模型能看到「上次失败了」
                store.update(session, agentKey, record -> {
                    SemanticMemory semantic = record.getSemantic();
                    if (semantic == null) {
                        record.initSemantic(SemanticMemory.startTask(session, agentKey, stage + ": " + error));
                        semantic = record.getSemantic();
                    }
                    semantic.setStatus(TaskStatus.EXCEPTION);
                    semantic.setError(stage + ": " + error);
                    semantic.setUpdatedAt(LocalDateTime.now());
                });
                log.warn("❌ 异常记录(异步): session={} agent={} 环节={} 原因={}", session, agentKey, stage, abbreviate(error));
            } catch (Exception e) {
                log.warn("⚠️ 异常记录异步失败: session={} agent={} stage={}", session, agentKey, stage, e);
            }
        }, asyncExecutor);
    }

    @Override
    public List<MemoryExceptionRecord> getExceptions(String sessionId) {
        List<MemoryExceptionRecord> list = new ArrayList<>();
        store.findBySession(sessionOf(sessionId)).forEach(record -> list.addAll(record.getExceptions()));
        list.sort(Comparator.comparing(MemoryExceptionRecord::at));
        return list;
    }

    // ==================== 实体记录 ====================

    @Override
    public Optional<MemoryRecord> findRecord(String sessionId, String agentKey) {
        return Optional.ofNullable(store.find(sessionOf(sessionId), agentKey));
    }

    @Override
    public List<MemoryRecord> findRecords(String sessionId) {
        return store.findBySession(sessionOf(sessionId));
    }

    @Override
    public List<MemoryRecord> findAllRecords() {
        return store.findAll();
    }

    // ==================== 内部 ====================

    private static String sessionOf(String sessionId) {
        return sessionId == null || sessionId.isBlank() ? DEFAULT_SESSION_ID : sessionId;
    }

    /** 取最近 rounds 轮（一轮 = user + assistant 两条） */
    private static List<MemoryEntry> recent(List<MemoryEntry> all, int rounds) {
        if (rounds <= 0) {
            return List.of();
        }
        int maxEntries = Math.min(all.size(), rounds * 2);
        return List.copyOf(all.subList(all.size() - maxEntries, all.size()));
    }

    /**
     * 日志用：只把换行压成空格（方便 grep），默认不截断（截断由 llm.log.max-payload-chars 管）。
     */
    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        return LogText.cut(text.replace('\n', ' '), 80);
    }
}
