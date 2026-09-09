package com.yangyun.llmai.ai.memory;

import com.yangyun.llmai.ai.config.AgentConfigProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 默认记忆服务：把请求转成对 {@link MemoryRecord} 实体的读写，存储交给 {@link MemoryStore}。
 *
 * <p>三类数据（历史 / 语义 / 异常）都落在同一条实体记录上，所以按 sessionId
 * 就能拉出「这个会话跟哪些 Agent 说过话、任务到哪一步、中间错在哪」。</p>
 */
@Service
@Slf4j
public class DefaultAgentMemoryService implements AgentMemoryService {

    /** 异常记录最多保留多少条（超过丢最旧的） */
    private static final int MAX_EXCEPTIONS = 20;

    /** 系统备注前缀（例如「等待前端执行工具」），只保留最新一条 */
    private static final String SYSTEM_NOTE_PREFIX = "系统: ";

    private final MemoryStore store;
    private final AgentConfigProperties props;

    public DefaultAgentMemoryService(MemoryStore store, AgentConfigProperties props) {
        this.store = store;
        this.props = props;
        log.info("🧠 记忆服务已装配：store={} 滑动窗口={} 轮", store.name(), props.getMemoryMaxRounds());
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
        store.update(sessionOf(sessionId), agentKey, record -> record.appendHistory(role, content, maxEntries));
        log.debug("📝 记忆[{}][{}] 追加 {} 消息：{}", agentKey, sessionOf(sessionId), role, abbreviate(content));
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
        store.update(sessionId, semantic.getAgentName(), record -> record.replaceSemantic(semantic));
        log.info("🧩 更新语义记忆: session={} agent={} 状态={} 任务={} 版本={}",
                sessionId, semantic.getAgentName(), semantic.getStatus(), abbreviate(semantic.getTask()),
                semantic.getVersion());
    }

    @Override
    public SemanticMemory startTask(String sessionId, String agentKey, String task) {
        String session = sessionOf(sessionId);
        SemanticMemory fresh = SemanticMemory.startTask(session, agentKey, task);
        store.update(session, agentKey, record -> {
            if (record.getSemantic() == null) {
                record.replaceSemantic(fresh);
            }
        });
        // 已有语义记忆时不覆盖，把已存在的那条回给调用方
        return findSemantic(session, agentKey).orElse(fresh);
    }

    @Override
    public void updateSemanticStatus(String sessionId, String agentKey, TaskStatus status, String note) {
        String session = sessionOf(sessionId);
        store.update(session, agentKey, record -> {
            SemanticMemory semantic = record.getSemantic();
            if (semantic == null) {
                semantic = SemanticMemory.startTask(session, agentKey, note);
                record.replaceSemantic(semantic);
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
    }

    // ==================== 异常记录 ====================

    @Override
    public void recordException(String sessionId, String agentKey, String stage, String error) {
        String session = sessionOf(sessionId);
        store.update(session, agentKey, record -> record.recordException(stage, error, MAX_EXCEPTIONS));
        // 任务状态同步成「异常」，下一轮提问大模型能看到「上次失败了」
        updateSemanticStatus(session, agentKey, TaskStatus.EXCEPTION, stage + ": " + error);
        log.warn("❌ 异常记录: session={} agent={} 环节={} 原因={}", session, agentKey, stage, abbreviate(error));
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

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        String one = text.replace('\n', ' ');
        return one.length() <= 80 ? one : one.substring(0, 80) + "...";
    }
}
