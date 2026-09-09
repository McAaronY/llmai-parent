package com.yangyun.llmai.ai.memory;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 语义记忆实体（一个 sessionId + Agent 一条，随对话轮次不断被替换）。
 *
 * <p>区别于 {@link MemoryEntry}（原始对话流水，滑动窗口用），语义记忆是
 * <b>提炼后的任务状态</b>：用户想干什么、干到哪一步、拿到了哪些关键事实、
 * 还差什么。提交给大模型时只带这一小段文本，既省 token 又保证上下文连贯。</p>
 *
 * <p>字段与大模型协议一一对应，见 {@link SemanticMemoryCodec}。</p>
 */
@Getter
@Setter
public class SemanticMemory {

    /** 关联的会话 ID（需求5：语义记忆必须挂到 sessionId 上，便于追踪） */
    private String sessionId;

    /** 归属 Agent 名 */
    private String agentName;

    /** 当前任务（一句话描述，例如「查询北京明天天气」） */
    private String task;

    /** 任务状态：开始 → 处理中/异常 → 已完成/未完成 */
    private TaskStatus status = TaskStatus.START;

    /** 用户语义：提炼后的用户意图（不是原话） */
    private String userIntent;

    /** 助手语义：本轮大模型回复的要点摘要 */
    private String assistantSummary;

    /** 整体语义摘要：把用户提问 + 助手回复揉成一段连贯的话 */
    private String summary;

    /** 关键事实：已经确定的参数 / 工具结果 / 约束条件 */
    private List<String> facts = new ArrayList<>();

    /** 待办：下一步还缺什么（空表示可以给用户最终答案了） */
    private List<String> nextActions = new ArrayList<>();

    /** 异常说明（status=异常 时才有值） */
    private String error;

    /** 谁写的这条记忆 */
    private SemanticMemorySource source = SemanticMemorySource.SYSTEM;

    /** 第几版（每次替换 +1，方便前端判断记忆有没有更新） */
    private int version;

    /** 第几轮对话 */
    private int round;

    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();

    public SemanticMemory() {
    }

    public SemanticMemory(String sessionId, String agentName) {
        this.sessionId = sessionId;
        this.agentName = agentName;
    }

    /** 新建一条「开始」状态的语义记忆（本会话第一条提问时写） */
    public static SemanticMemory startTask(String sessionId, String agentName, String task) {
        SemanticMemory memory = new SemanticMemory(sessionId, agentName);
        memory.task = task;
        memory.userIntent = task;
        memory.summary = "任务已开始：" + (task == null ? "" : task);
        memory.status = TaskStatus.START;
        memory.source = SemanticMemorySource.SYSTEM;
        return memory;
    }

    @JsonIgnore
    public boolean hasContent() {
        return notBlank(task) || notBlank(summary) || notBlank(userIntent) || !facts.isEmpty();
    }

    /** 状态是否已经是终态（终态后又被提问，说明是新任务，状态会退回「开始/处理中」） */
    @JsonIgnore
    public boolean isFinished() {
        return status != null && status.isFinished();
    }

    /** 深拷贝：内存版存储返回副本给外部，避免调用方改到存储里的对象 */
    public SemanticMemory copy() {
        SemanticMemory copy = new SemanticMemory(sessionId, agentName);
        copy.task = task;
        copy.status = status;
        copy.userIntent = userIntent;
        copy.assistantSummary = assistantSummary;
        copy.summary = summary;
        copy.facts = new ArrayList<>(facts);
        copy.nextActions = new ArrayList<>(nextActions);
        copy.error = error;
        copy.source = source;
        copy.version = version;
        copy.round = round;
        copy.createdAt = createdAt;
        copy.updatedAt = updatedAt;
        return copy;
    }

    /** 限制长度，防止大模型写出一篇作文把 prompt 撑爆 */
    public void trimTo(int maxFacts, int maxChars) {
        this.task = cut(this.task, maxChars);
        this.userIntent = cut(this.userIntent, maxChars);
        this.assistantSummary = cut(this.assistantSummary, maxChars);
        this.summary = cut(this.summary, maxChars * 2);
        this.error = cut(this.error, maxChars);
        this.facts = cutList(this.facts, maxFacts, maxChars);
        this.nextActions = cutList(this.nextActions, maxFacts, maxChars);
    }

    private static List<String> cutList(List<String> list, int maxItems, int maxChars) {
        List<String> result = new ArrayList<>();
        if (list == null) {
            return result;
        }
        for (String item : list) {
            String text = cut(item, maxChars);
            if (text != null && !text.isBlank()) {
                result.add(text.trim());
            }
            if (result.size() >= maxItems) {
                break;
            }
        }
        return result;
    }

    private static String cut(String text, int maxChars) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.length() <= maxChars ? trimmed : trimmed.substring(0, maxChars) + "...";
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    @Override
    public String toString() {
        return "SemanticMemory{sessionId='%s', agent='%s', task='%s', status=%s, version=%d, round=%d}"
                .formatted(sessionId, agentName, task, status, version, round);
    }
}
