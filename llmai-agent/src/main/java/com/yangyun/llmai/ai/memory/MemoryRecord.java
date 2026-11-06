package com.yangyun.llmai.ai.memory;


import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 记忆存储实体：一个 {@code (sessionId, agentName)} 一条记录。
 *
 * <p>按 {@code docs/design/LLM_Memory.md} 的要求，memoryStore 用实体记录三样东西：</p>
 * <ol>
 *   <li>{@link #history} —— Agent 对应的<b>历史记录</b>（原始对话流水，只供接口查询与
 *       语义记忆关闭时的滑动窗口；语义记忆开启时不再直接提交给大模型）</li>
 *   <li>{@link #semantic} —— <b>语义记录</b>（整场对话的累计语义总结，每轮问答后累加更新）</li>
 *   <li>{@link #exceptions} —— <b>异常记录</b>（哪一步失败、原因是什么）</li>
 * </ol>
 *
 * <p>本类是可变对象，只允许在 {@link MemoryStore#update} 的回调里改，
 * 保证裁剪（滑动窗口）与写回是同一个原子动作。</p>
 */
public class MemoryRecord {

    /** 会话 ID；未显式传会话时用 {@link AgentMemoryService#DEFAULT_SESSION_ID} */
    private String sessionId;

    /** Agent 名 */
    private String agentName;

    /** 历史记录：原始 user / assistant 对话流水 */
    private List<MemoryEntry> history = new ArrayList<>();

    /** 语义记录：整场对话的累计语义（可空 = 本会话还没生成语义记忆） */
    private SemanticMemory semantic;

    /** 异常记录：本会话内该 Agent 的失败点（只留最近若干条） */
    private List<MemoryExceptionRecord> exceptions = new ArrayList<>();

    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();

    public MemoryRecord() {
    }

    public MemoryRecord(String sessionId, String agentName) {
        this.sessionId = sessionId;
        this.agentName = agentName;
    }

    public static MemoryRecord of(String sessionId, String agentName) {
        return new MemoryRecord(sessionId, agentName);
    }

    /**
     * 追加一条对话流水，并按滑动窗口裁掉最旧的（maxEntries = 轮数 * 2）。
     *
     * @param maxEntries 最多保留多少条；<=0 表示不裁剪
     */
    public void appendHistory(String role, String content, int maxEntries) {
        history.add(new MemoryEntry(role, content));
        if (maxEntries > 0 && history.size() > maxEntries) {
            history = new ArrayList<>(history.subList(history.size() - maxEntries, history.size()));
        }
        touch();
    }

    /**
     * 放一条初始语义记忆（本会话第一次提问时建，不算一次问答，所以轮号从 1 开始、版本从 1 开始）。
     * 已有语义记忆时什么都不做。
     */
    public void initSemantic(SemanticMemory fresh) {
        if (fresh == null || semantic != null) {
            return;
        }
        semantic = fresh;
        semantic.setSessionId(sessionId);
        semantic.setAgentName(agentName);
        if (semantic.getVersion() <= 0) {
            semantic.setVersion(1);
        }
        if (semantic.getRound() <= 0) {
            semantic.setRound(1);
        }
        touch();
    }

    /**
     * 需求3/需求4：把本轮的语义增量<b>累计</b>进会话记忆（不是整条替换）。
     *
     * <p>合并规则见 {@link SemanticMemory#accumulateFrom}；轮号（round）不在这里改，
     * 由 {@link #beginRound} 在提问时递增，所以同一轮的异步补写只会提炼、不会重复追加。</p>
     */
    public void mergeSemantic(SemanticMemory next, SemanticMemoryBudget budget) {
        if (next == null) {
            return;
        }
        SemanticMemory old = this.semantic;
        next.setSessionId(sessionId);
        next.setAgentName(agentName);
        next.setVersion(old == null ? 1 : old.getVersion() + 1);
        if (next.getRound() <= 0) {
            next.setRound(old == null ? 1 : old.getRound());
        }
        next.setCreatedAt(old == null ? LocalDateTime.now() : old.getCreatedAt());
        next.setUpdatedAt(LocalDateTime.now());
        next.accumulateFrom(old, budget);
        next.applyBudget(budget);
        this.semantic = next;
        touch();
    }

    /**
     * 开新一轮提问（需求2）：上一轮已经记下问答要点就把轮号 +1，
     * 上一任务是终态则状态退回「开始」，让模型知道这是新一轮需求。
     *
     * @param taskBrief 本轮任务名（首次提问时用来建记忆）
     * @return 当前语义记忆（轮号已经推进）
     */
    public SemanticMemory beginRound(String taskBrief) {
        if (semantic == null) {
            initSemantic(SemanticMemory.startTask(sessionId, agentName, taskBrief));
            return semantic == null ? null : semantic.copy();
        }
        if (semantic.hasTurnFor(semantic.getRound())) {
            semantic.setRound(semantic.getRound() + 1);
        }
        if (semantic.isFinished()) {
            semantic.setStatus(TaskStatus.START);
        }
        semantic.setUpdatedAt(LocalDateTime.now());
        touch();
        return semantic.copy();
    }

    /** 记录一次异常（只保留最近 maxKept 条，避免会话被失败刷爆） */
    public void recordException(String stage, String error, int maxKept) {
        exceptions.add(MemoryExceptionRecord.of(sessionId, agentName, stage, error));
        if (maxKept > 0 && exceptions.size() > maxKept) {
            exceptions = new ArrayList<>(exceptions.subList(exceptions.size() - maxKept, exceptions.size()));
        }
        touch();
    }

    /** 语义记录当前的状态（没有语义记忆时返回 null） */
    public TaskStatus status() {
        return semantic == null ? null : semantic.getStatus();
    }

    public void touch() {
        this.updatedAt = LocalDateTime.now();
    }

    /** 深拷贝：交给外部使用时，改副本不会影响存储里的数据 */
    public MemoryRecord copy() {
        MemoryRecord copy = new MemoryRecord(sessionId, agentName);
        copy.history = new ArrayList<>(history);
        copy.semantic = semantic == null ? null : semantic.copy();
        copy.exceptions = new ArrayList<>(exceptions);
        copy.createdAt = createdAt;
        copy.updatedAt = updatedAt;
        return copy;
    }

    @Override
    public String toString() {
        return "MemoryRecord{sessionId='%s', agent='%s', history=%d, semantic=%s, exceptions=%d}"
                .formatted(sessionId, agentName, history.size(),
                        semantic == null ? "null" : semantic.getStatus(), exceptions.size());
    }

    // ==================== 手动 getter/setter（替代 Lombok @Getter/@Setter） ====================

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }

    public String getAgentName() { return agentName; }
    public void setAgentName(String agentName) { this.agentName = agentName; }

    public List<MemoryEntry> getHistory() { return history; }
    public void setHistory(List<MemoryEntry> history) { this.history = history; }

    public SemanticMemory getSemantic() { return semantic; }
    public void setSemantic(SemanticMemory semantic) { this.semantic = semantic; }

    public List<MemoryExceptionRecord> getExceptions() { return exceptions; }
    public void setExceptions(List<MemoryExceptionRecord> exceptions) { this.exceptions = exceptions; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

}
