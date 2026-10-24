package com.yangyun.llmai.ai.hook;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.PendingToolCall;
import com.yangyun.llmai.ai.tool.ToolCall;
import com.yangyun.llmai.ai.tool.ToolOutcome;

import java.util.List;
import java.util.Map;

/**
 * Hook 执行上下文
 * <p>
 * 封装了切入点所需的上下文信息，Hook 实现可读取并修改其中的可变字段。
 * <p>
 * 线程安全：每次 Hook 调用创建新的 HookContext 实例，Hook 实现需保证无状态或线程安全。
 */
public class HookContext {

    /** 当前处理的 Agent */
    private final Agent agent;

    /** 当前会话 ID（语义记忆会话） */
    private final String sessionId;

    /** 当前工具调用轮次 */
    private final int round;

    // ===== PRE_LLM_CALL / POST_LLM_CALL 相关 =====
    /** 发送给 LLM 的消息列表（PRE_LLM_CALL 可修改） */
    private List<ChatMessage> messages;

    /** LLM 配置 */
    private Object llmConfig;

    /** 可用工具列表（PRE_LLM_CALL 可修改） */
    private List<Map<String, Object>> llmTools;

    // ===== POST_LLM_CALL 相关 =====
    /** LLM 原始响应 */
    private ChatResponse llmResponse;

    /** 解析后的 LlmResult */
    private LlmResult llmResult;

    // ===== PRE_TOOL_USE / POST_TOOL_USE 相关 =====
    /** 正在执行的工具调用 */
    private ToolCall toolCall;

    /** 工具执行参数（PRE_TOOL_USE 可修改） */
    private Map<String, Object> toolArgs;

    /** 工具执行结果（POST_TOOL_USE 可修改） */
    private ToolOutcome toolOutcome;

    // ===== ON_ERROR 相关 =====
    /** 发生的异常 */
    private Exception exception;

    // ===== 通用 =====
    /** 附加数据，供 Hook 间传递信息 */
    private final Map<String, Object> attributes = new java.util.concurrent.ConcurrentHashMap<>();

    public HookContext(Agent agent, String sessionId, int round) {
        this.agent = agent;
        this.sessionId = sessionId;
        this.round = round;
    }

    // --- Getters ---

    public Agent getAgent() {
        return agent;
    }

    public String getSessionId() {
        return sessionId;
    }

    public int getRound() {
        return round;
    }

    public List<ChatMessage> getMessages() {
        return messages;
    }

    public void setMessages(List<ChatMessage> messages) {
        this.messages = messages;
    }

    public Object getLlmConfig() {
        return llmConfig;
    }

    public void setLlmConfig(Object llmConfig) {
        this.llmConfig = llmConfig;
    }

    public List<Map<String, Object>> getLlmTools() {
        return llmTools;
    }

    public void setLlmTools(List<Map<String, Object>> llmTools) {
        this.llmTools = llmTools;
    }

    public ChatResponse getLlmResponse() {
        return llmResponse;
    }

    public void setLlmResponse(ChatResponse llmResponse) {
        this.llmResponse = llmResponse;
    }

    public LlmResult getLlmResult() {
        return llmResult;
    }

    public void setLlmResult(LlmResult llmResult) {
        this.llmResult = llmResult;
    }

    public ToolCall getToolCall() {
        return toolCall;
    }

    public void setToolCall(ToolCall toolCall) {
        this.toolCall = toolCall;
    }

    public Map<String, Object> getToolArgs() {
        return toolArgs;
    }

    public void setToolArgs(Map<String, Object> toolArgs) {
        this.toolArgs = toolArgs;
    }

    public ToolOutcome getToolOutcome() {
        return toolOutcome;
    }

    public void setToolOutcome(ToolOutcome toolOutcome) {
        this.toolOutcome = toolOutcome;
    }

    public Exception getException() {
        return exception;
    }

    public void setException(Exception exception) {
        this.exception = exception;
    }

    public Map<String, Object> getAttributes() {
        return attributes;
    }
}