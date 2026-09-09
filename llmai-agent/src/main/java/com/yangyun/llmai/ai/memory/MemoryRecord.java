package com.yangyun.llmai.ai.memory;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 记忆存储实体：一个 {@code (sessionId, agentName)} 一条记录。
 *
 * <p>按 {@code docs/LLM_Memory.md} 的要求，memoryStore 用实体记录三样东西：</p>
 * <ol>
 *   <li>{@link #history} —— Agent 对应的<b>历史记录</b>（原始对话流水，滑动窗口取最近 N 轮）</li>
 *   <li>{@link #semantic} —— <b>语义记录</b>（提炼后的任务状态，随每轮对话被替换）</li>
 *   <li>{@link #exceptions} —— <b>异常记录</b>（哪一步失败、原因是什么）</li>
 * </ol>
 *
 * <p>本类是可变对象，只允许在 {@link MemoryStore#update} 的回调里改，
 * 保证裁剪（滑动窗口）与写回是同一个原子动作。</p>
 */
@Getter
@Setter
public class MemoryRecord {

    /** 会话 ID；未显式传会话时用 {@link AgentMemoryService#DEFAULT_SESSION_ID} */
    private String sessionId;

    /** Agent 名 */
    private String agentName;

    /** 历史记录：原始 user / assistant 对话流水 */
    private List<MemoryEntry> history = new ArrayList<>();

    /** 语义记录：当前任务状态（可空 = 本会话还没生成语义记忆） */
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
     * 替换语义记录（需求3：模型返回的当前语义记忆直接替换旧的）。
     * 版本号、轮次在这里自增，调用方只管填业务字段。
     */
    public void replaceSemantic(SemanticMemory next) {
        if (next == null) {
            return;
        }
        SemanticMemory old = this.semantic;
        next.setSessionId(sessionId);
        next.setAgentName(agentName);
        next.setVersion(old == null ? 1 : old.getVersion() + 1);
        next.setRound(old == null ? 1 : old.getRound() + 1);
        next.setCreatedAt(old == null ? LocalDateTime.now() : old.getCreatedAt());
        next.setUpdatedAt(LocalDateTime.now());
        this.semantic = next;
        touch();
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
}
