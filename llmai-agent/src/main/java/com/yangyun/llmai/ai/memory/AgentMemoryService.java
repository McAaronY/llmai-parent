package com.yangyun.llmai.ai.memory;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Agent 记忆服务：滑动窗口历史 + 语义记忆 + 异常记录（见 {@code docs/design/LLM_Memory.md}）。
 *
 * <p>记忆按 {@code (sessionId, agentName)} 存成一条 {@link MemoryRecord} 实体：</p>
 * <ul>
 *   <li><b>历史记录</b>：原始 user / assistant 对话流水，只供接口查询与降级（语义记忆开启时不再拼进 prompt）</li>
 *   <li><b>语义记录</b>：整场对话的累计语义总结（逐轮问答要点 + 累计摘要 + 任务状态
 *       开始→处理中/异常→已完成/未完成）</li>
 *   <li><b>异常记录</b>：哪一步失败、原因是什么</li>
 * </ul>
 *
 * <p>不传 sessionId 的旧方法统一落到 {@link #DEFAULT_SESSION_ID}，保持与重构前
 * 「按 Agent 单线对话」相同的行为，老调用方无需改动。</p>
 */
public interface AgentMemoryService {

    /** 调用方没有会话概念时使用的默认 sessionId */
    String DEFAULT_SESSION_ID = "default";

    // ==================== 历史记录（滑动窗口） ====================

    /** 追加一条对话流水（默认会话） */
    void append(String agentKey, String role, String content);

    /** 追加一条对话流水（指定会话） */
    void append(String sessionId, String agentKey, String role, String content);

    /** 某个 Agent 的全部历史（跨会话聚合，按时间升序） */
    List<MemoryEntry> getHistory(String agentKey);

    /** 某个 Agent 在指定会话下的历史 */
    List<MemoryEntry> getHistory(String sessionId, String agentKey);

    /** 最近 rounds 轮历史（默认会话，一轮 = user + assistant 两条） */
    List<MemoryEntry> getRecentHistory(String agentKey, int rounds);

    /** 最近 rounds 轮历史（指定会话） */
    List<MemoryEntry> getRecentHistory(String sessionId, String agentKey, int rounds);

    /** 清空某个 Agent 的全部记忆（含语义与异常记录） */
    void clear(String agentKey);

    /** 清空某个会话的全部记忆（所有 Agent） */
    void clearSession(String sessionId);

    /** agentKey -> 历史流水，运维 / 调试用 */
    Map<String, List<MemoryEntry>> getAllHistories();

    // ==================== 语义记忆 ====================

    /**
     * 需求2：提问前先判断系统里是否已有语义记忆。
     * 同一会话里多个 Agent 时，返回最近更新的那条语义记忆。
     */
    Optional<SemanticMemory> findSemantic(String sessionId);

    /** 取指定 Agent 在本会话的语义记忆 */
    Optional<SemanticMemory> findSemantic(String sessionId, String agentKey);

    /** 需求3：把本轮的语义增量累计进会话语义记忆（版本 +1，同一轮只保留一条逐轮要点） */
    void saveSemantic(SemanticMemory semantic);

    /**
     * 需求2：一次提问开始时调用 —— 没有语义记忆先建一条「开始」状态；
     * 上一轮已经记下问答要点则把轮号 +1；上一任务已终态则状态退回「开始」。
     *
     * @param taskBrief 本轮任务名（取用户提问的简短描述）
     * @return 当前语义记忆（已含本轮轮号）
     */
    SemanticMemory beginRound(String sessionId, String agentKey, String taskBrief);

    /** 当前轮号（保存本轮语义时用来归位逐轮要点；本会话还没有语义记忆时返回 0） */
    int currentRound(String sessionId, String agentKey);

    /**
     * 只改语义记忆的状态与备注（系统内部标记用，例如「等前端回喂工具结果」）。
     * 不算新一轮对话，所以不涨版本号，也没有语义记忆时自动补一条。
     */
    void updateSemanticStatus(String sessionId, String agentKey, TaskStatus status, String note);

    // ==================== 异常记录 ====================

    /** 记录一次失败（同时把语义记忆状态推到「异常」） */
    void recordException(String sessionId, String agentKey, String stage, String error);

    /** 本会话（可含多个 Agent）的异常记录，按时间升序 */
    List<MemoryExceptionRecord> getExceptions(String sessionId);

    // ==================== 实体记录 ====================

    /** 单个 (会话, Agent) 的完整记忆实体 */
    Optional<MemoryRecord> findRecord(String sessionId, String agentKey);

    /** 一个会话下所有 Agent 的记忆实体（需求5：按 sessionId 追踪） */
    List<MemoryRecord> findRecords(String sessionId);

    /** 全部记忆实体（运维 / 调试用） */
    List<MemoryRecord> findAllRecords();
}
