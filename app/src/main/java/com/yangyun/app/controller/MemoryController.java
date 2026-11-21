package com.yangyun.app.controller;

import com.yangyun.llmai.ai.memory.AgentMemoryService;
import com.yangyun.llmai.ai.memory.MemoryEntry;
import com.yangyun.llmai.ai.memory.MemoryExceptionRecord;
import com.yangyun.llmai.ai.memory.MemoryRecord;
import com.yangyun.llmai.ai.memory.SemanticMemory;
import com.yangyun.llmai.ai.memory.SemanticMemoryService;
import com.yangyun.llmai.ai.memory.SemanticTurn;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 记忆系统入口（滑动窗口历史 + 语义记忆 + 异常记录，见 docs/design/LLM_Memory.md）。
 *
 * <p>记忆按 {@code (sessionId, agentName)} 存成一条实体记录，所以这里的查询都支持
 * 「按 Agent 查」和「按会话查」两个维度，方便追踪一次多 Agent 协作的完整上下文。</p>
 */
@RestController
@RequestMapping("/api/memory")
@Tag(name = "AI 记忆", description = "滑动窗口记忆 + 语义记忆（任务状态/异常记录）查询与清理")
@SecurityRequirement(name = "bearerAuth")
public class MemoryController {

    private final AgentMemoryService memoryService;
    private final SemanticMemoryService semanticMemoryService;

    public MemoryController(AgentMemoryService memoryService, SemanticMemoryService semanticMemoryService) {
        this.memoryService = memoryService;
        this.semanticMemoryService = semanticMemoryService;
    }

    // ==================== 按 Agent ====================

    @GetMapping("/{agentKey}")
    @Operation(summary = "获取 Agent 历史记忆",
               description = "返回该 Agent 的原始对话流水（跨会话聚合，已按滑动窗口裁剪）。")
    public Result<List<MemoryEntry>> getMemory(@PathVariable String agentKey) {
        return Resp.ok(memoryService.getHistory(agentKey));
    }

    @DeleteMapping("/{agentKey}")
    @Operation(summary = "清除 Agent 记忆",
               description = "删除该 Agent 的全部记忆实体（含历史、语义记忆、异常记录）。")
    public Result<Map<String, Object>> clearMemory(@PathVariable String agentKey) {
        memoryService.clear(agentKey);
        return Resp.ok(Map.of("cleared", agentKey));
    }

    // ==================== 按会话（需求5：语义记忆与 sessionId 关联） ====================

    @GetMapping("/session/{sessionId}")
    @Operation(summary = "获取会话完整记忆",
               description = "按 sessionId 拉出该会话下每个 Agent 的历史记录、语义记忆与异常记录。")
    public Result<SessionMemory> getSession(@PathVariable String sessionId) {
        List<MemoryRecord> records = memoryService.findRecords(sessionId);
        if (records.isEmpty()) {
            return Resp.err(404, "会话还没有记忆: " + sessionId);
        }
        return Resp.ok(toSessionMemory(sessionId, records));
    }

    @GetMapping("/session/{sessionId}/semantic")
    @Operation(summary = "获取会话语义记忆",
               description = "只返回语义记忆：累计总结（整场对话）、逐轮问答要点（用户问过什么/助手答过什么）、"
                             + "关键事实、任务状态[开始/处理中/异常/已完成/未完成]、版本与轮次。")
    public Result<List<SemanticView>> getSessionSemantic(@PathVariable String sessionId) {
        List<SemanticView> views = memoryService.findRecords(sessionId).stream()
                .filter(record -> record.getSemantic() != null)
                .map(record -> toSemanticView(record.getSemantic()))
                .toList();
        return Resp.ok(views);
    }

    @DeleteMapping("/session/{sessionId}")
    @Operation(summary = "清除会话记忆", description = "删除该会话下所有 Agent 的记忆实体。")
    public Result<Map<String, Object>> clearSession(@PathVariable String sessionId) {
        memoryService.clearSession(sessionId);
        return Resp.ok(Map.of("cleared", sessionId));
    }

    // ==================== 运维总览 ====================

    @GetMapping("/sessions")
    @Operation(summary = "全部会话记忆总览",
               description = "列出当前记忆存储里的所有 (sessionId, agent) 记录：历史条数、任务状态、版本、异常数，" +
                             "以及还在排队的异步语义记忆补写任务数。")
    public Result<Map<String, Object>> overview() {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (MemoryRecord record : memoryService.findAllRecords()) {
            SemanticMemory semantic = record.getSemantic();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sessionId", record.getSessionId());
            row.put("agentName", record.getAgentName());
            row.put("historySize", record.getHistory().size());
            row.put("task", semantic == null ? null : semantic.getTask());
            row.put("status", semantic == null ? null
                    : (semantic.getStatus() == null ? null : semantic.getStatus().label()));
            row.put("semanticVersion", semantic == null ? 0 : semantic.getVersion());
            row.put("round", semantic == null ? 0 : semantic.getRound());
            row.put("accumulatedTurns", semantic == null ? 0 : semantic.getTurns().size());
            row.put("exceptionSize", record.getExceptions().size());
            row.put("updatedAt", record.getUpdatedAt());
            rows.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("semanticEnabled", semanticMemoryService.isEnabled());
        data.put("pendingSummaryTasks", semanticMemoryService.pendingSummaryTasks());
        data.put("total", rows.size());
        data.put("records", rows);
        return Resp.ok(data);
    }

    // ==================== DTO ====================

    /** 一个会话在某条链路上的全部记忆 */
    public record SessionMemory(
            String sessionId,
            List<AgentMemory> agents
    ) {}

    /** 会话内单个 Agent 的记忆实体视图 */
    public record AgentMemory(
            String agentName,
            List<MemoryEntry> history,
            SemanticView semantic,
            List<ExceptionView> exceptions,
            LocalDateTime updatedAt
    ) {}

    /**
     * 语义记忆视图（累计整场对话）
     *
     * @param summary        累计总结（整场对话）
     * @param userIntent     本轮用户语义
     * @param assistantSummary 本轮助手语义
     * @param turns          逐轮问答要点（用户问过什么 / 助手答过什么，按轮次累计）
     */
    public record SemanticView(
            String agentName,
            String task,
            String status,
            String userIntent,
            String assistantSummary,
            String summary,
            List<String> facts,
            List<String> nextActions,
            List<SemanticTurn> turns,
            String error,
            String source,
            int version,
            int round,
            LocalDateTime updatedAt
    ) {}

    /** 异常记录视图 */
    public record ExceptionView(String agentName, String stage, String error, LocalDateTime at) {}

    private SessionMemory toSessionMemory(String sessionId, List<MemoryRecord> records) {
        List<AgentMemory> agents = records.stream()
                .map(record -> new AgentMemory(
                        record.getAgentName(),
                        record.getHistory(),
                        record.getSemantic() == null ? null : toSemanticView(record.getSemantic()),
                        record.getExceptions().stream()
                                .map(MemoryController::toExceptionView)
                                .toList(),
                        record.getUpdatedAt()))
                .toList();
        return new SessionMemory(sessionId, agents);
    }

    private static SemanticView toSemanticView(SemanticMemory semantic) {
        return new SemanticView(
                semantic.getAgentName(),
                semantic.getTask(),
                semantic.getStatus() == null ? null : semantic.getStatus().label(),
                semantic.getUserIntent(),
                semantic.getAssistantSummary(),
                semantic.getSummary(),
                semantic.getFacts(),
                semantic.getNextActions(),
                semantic.getTurns(),
                semantic.getError(),
                semantic.getSource() == null ? null : semantic.getSource().label(),
                semantic.getVersion(),
                semantic.getRound(),
                semantic.getUpdatedAt());
    }

    private static ExceptionView toExceptionView(MemoryExceptionRecord record) {
        return new ExceptionView(record.agentName(), record.stage(), record.error(), record.at());
    }
}
