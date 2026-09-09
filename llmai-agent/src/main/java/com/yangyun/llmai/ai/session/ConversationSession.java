package com.yangyun.llmai.ai.session;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.dto.TokenUsage;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * LLM 工具循环的"中间态"，遇到 FRONTEND 工具时序列化进 Redis，
 * 等前端把工具执行结果回喂后从 Redis 恢复继续推理。
 *
 * <p>字段说明：</p>
 * <ul>
 *   <li>{@code sessionId} - 会话唯一标识（UUID），Redis key 的后缀</li>
 *   <li>{@code agentName} - 正在跑的 Agent 名（用于从 AgentRegistry 拿到 SystemPrompt / 工具配置）</li>
 *   <li>{@code config} - 模型路由结果（baseUrl / apiKey / model / temperature / maxTokens），
 *       保证恢复会话时仍走同一个模型</li>
 *   <li>{@code messages} - 截至中断时的完整对话历史（含 system / user / assistant(tool_calls) / tool）</li>
 *   <li>{@code llmTools} - 当前 Agent 可用工具的 OpenAI schema 列表（避免每次重新生成）</li>
 *   <li>{@code usedTools} - 本会话已注册的工具名（便于回放校验）</li>
 *   <li>{@code pendingToolCalls} - 本轮要求前端执行的工具调用（回喂后清空）</li>
 *   <li>{@code carriedUsage} - 累计 token（恢复时接续累加）</li>
 *   <li>{@code lastModel} - 最后命中的模型（用于响应里展示）</li>
 *   <li>{@code nextRound} - 工具循环从第几轮继续（防止重入导致轮次计数错误）</li>
 *   <li>{@code originalUserQuery} - 用户最初的提问，记忆写入用</li>
 *   <li>{@code memorySessionId} - 语义记忆所属会话（需求5：语义记忆跟 sessionId 关联）；
 *       为 null 时落到 {@code AgentMemoryService.DEFAULT_SESSION_ID}</li>
 *   <li>{@code createdAt} - 会话创建时间，用于 TTL 监控</li>
 * </ul>
 */
public class ConversationSession {

    private String sessionId;
    private String agentName;
    private ResolvedConfig config;
    private List<ChatMessage> messages = new ArrayList<>();
    private List<Map<String, Object>> llmTools = new ArrayList<>();
    private List<String> usedTools = new ArrayList<>();
    private List<PendingToolCall> pendingToolCalls = new ArrayList<>();
    private TokenUsage carriedUsage = TokenUsage.EMPTY;
    private String lastModel;
    private int nextRound;
    private String originalUserQuery;
    /** 语义记忆会话 ID（与前端传的 sessionId 一致，方便按会话追踪语义记忆） */
    private String memorySessionId;
    private Instant createdAt = Instant.now();

    public ConversationSession() {}

    public ConversationSession(String sessionId, String agentName, ResolvedConfig config,
                               List<ChatMessage> messages,
                               List<Map<String, Object>> llmTools,
                               List<String> usedTools,
                               List<PendingToolCall> pendingToolCalls,
                               TokenUsage carriedUsage,
                               String lastModel,
                               int nextRound,
                               String originalUserQuery) {
        this(sessionId, agentName, config, messages, llmTools, usedTools, pendingToolCalls,
                carriedUsage, lastModel, nextRound, originalUserQuery, null);
    }

    public ConversationSession(String sessionId, String agentName, ResolvedConfig config,
                               List<ChatMessage> messages,
                               List<Map<String, Object>> llmTools,
                               List<String> usedTools,
                               List<PendingToolCall> pendingToolCalls,
                               TokenUsage carriedUsage,
                               String lastModel,
                               int nextRound,
                               String originalUserQuery,
                               String memorySessionId) {
        this.sessionId = sessionId;
        this.agentName = agentName;
        this.config = config;
        this.messages = messages;
        this.llmTools = llmTools;
        this.usedTools = usedTools;
        this.pendingToolCalls = pendingToolCalls;
        this.carriedUsage = carriedUsage;
        this.lastModel = lastModel;
        this.nextRound = nextRound;
        this.originalUserQuery = originalUserQuery;
        this.memorySessionId = memorySessionId;
    }

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }

    public String getAgentName() { return agentName; }
    public void setAgentName(String agentName) { this.agentName = agentName; }

    public ResolvedConfig getConfig() { return config; }
    public void setConfig(ResolvedConfig config) { this.config = config; }

    public List<ChatMessage> getMessages() { return messages; }
    public void setMessages(List<ChatMessage> messages) { this.messages = messages; }

    public List<Map<String, Object>> getLlmTools() { return llmTools; }
    public void setLlmTools(List<Map<String, Object>> llmTools) { this.llmTools = llmTools; }

    public List<String> getUsedTools() { return usedTools; }
    public void setUsedTools(List<String> usedTools) { this.usedTools = usedTools; }

    public List<PendingToolCall> getPendingToolCalls() { return pendingToolCalls; }
    public void setPendingToolCalls(List<PendingToolCall> pendingToolCalls) { this.pendingToolCalls = pendingToolCalls; }

    public TokenUsage getCarriedUsage() { return carriedUsage; }
    public void setCarriedUsage(TokenUsage carriedUsage) { this.carriedUsage = carriedUsage; }

    public String getLastModel() { return lastModel; }
    public void setLastModel(String lastModel) { this.lastModel = lastModel; }

    public int getNextRound() { return nextRound; }
    public void setNextRound(int nextRound) { this.nextRound = nextRound; }

    public String getOriginalUserQuery() { return originalUserQuery; }
    public void setOriginalUserQuery(String originalUserQuery) { this.originalUserQuery = originalUserQuery; }

    public String getMemorySessionId() { return memorySessionId; }
    public void setMemorySessionId(String memorySessionId) { this.memorySessionId = memorySessionId; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
