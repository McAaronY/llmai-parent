package com.yangyun.llmai.ai.dto;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;

import java.util.List;
import java.util.Map;

/**
 * 一次 Agent / Router 调用的结果封装。
 *
 * <p>在原本的 {@code String} 文本返回之上，附加：</p>
 * <ul>
 *   <li>{@code model}：本次（最后一轮）实际命中的模型名——单轮就是 1 次；多轮工具调用取最后一轮</li>
 *   <li>{@code usage}：所有轮次累计的 token 用量</li>
 *   <li>{@code pendingToolCalls}：本轮 LLM 调用要求"前端执行"的工具调用列表（executor=FRONTEND），
 *       供上层透传给前端浏览器/客户端执行</li>
 *   <li>{@code pauseState}：当出现 FRONTEND 工具被中断时，会话中间态（messages / config / llmTools / round），
 *       供上层存入 Redis；前端回喂后由 {@code LlmChatClient.continueToolLoop} 恢复</li>
 * </ul>
 *
 * <p>{@code model} 与 {@code usage} 都允许为 null（早期链路未跑通、或供应商不返回 usage）。</p>
 */
public record LlmResult(
        String text,
        String model,
        TokenUsage usage,
        List<PendingToolCall> pendingToolCalls,
        PauseState pauseState,
        String sessionId,
        List<ChatMessage> finalMessages
) {
    public LlmResult withFinalMessages(List<ChatMessage> msgs) {
        return new LlmResult(text, model, usage, pendingToolCalls, pauseState, sessionId, msgs);
    }

    public static LlmResult of(String text) {
        return new LlmResult(text, null, TokenUsage.EMPTY, List.of(), null, null, null);
    }

    public static LlmResult of(String text, String model, TokenUsage usage) {
        return new LlmResult(text, model, usage == null ? TokenUsage.EMPTY : usage, List.of(), null, null, null);
    }

    public static LlmResult of(String text, String model, TokenUsage usage,
                                List<PendingToolCall> pendingToolCalls) {
        return new LlmResult(text, model,
                usage == null ? TokenUsage.EMPTY : usage,
                pendingToolCalls == null ? List.of() : List.copyOf(pendingToolCalls),
                null, null, null);
    }

    public static LlmResult of(String text, String model, TokenUsage usage,
                                List<PendingToolCall> pendingToolCalls,
                                List<ChatMessage> finalMessages) {
        return new LlmResult(text, model,
                usage == null ? TokenUsage.EMPTY : usage,
                pendingToolCalls == null ? List.of() : List.copyOf(pendingToolCalls),
                null, null, finalMessages);
    }

    public LlmResult withSessionId(String sessionId) {
        return new LlmResult(text, model, usage, pendingToolCalls, pauseState, sessionId, finalMessages);
    }

    public static LlmResult ofPaused(String text, String model, TokenUsage usage,
                                     List<PendingToolCall> pendingToolCalls,
                                     PauseState pauseState) {
        return new LlmResult(text, model,
                usage == null ? TokenUsage.EMPTY : usage,
                pendingToolCalls == null ? List.of() : List.copyOf(pendingToolCalls),
                pauseState, null, null);
    }

    public static LlmResult ofPaused(String text, String model, TokenUsage usage,
                                     List<PendingToolCall> pendingToolCalls,
                                     PauseState pauseState,
                                     List<ChatMessage> finalMessages) {
        return new LlmResult(text, model,
                usage == null ? TokenUsage.EMPTY : usage,
                pendingToolCalls == null ? List.of() : List.copyOf(pendingToolCalls),
                pauseState, null, finalMessages);
    }

    public boolean hasPendingToolCalls() {
        return pendingToolCalls != null && !pendingToolCalls.isEmpty();
    }

    public boolean isPaused() {
        return pauseState != null;
    }

    /**
     * 工具循环暂停时的中间态：前端回喂 FRONTEND 工具结果后，由此恢复继续推理。
     *
     * <ul>
     *   <li>{@code config} - 解析后的模型配置（baseUrl / apiKey / model / temperature / maxTokens）</li>
     *   <li>{@code messages} - 当前 LLM 消息历史（含 system / user / assistant(tool_calls) / tool）</li>
     *   <li>{@code llmTools} - 当前 Agent 可用工具的 OpenAI schema 列表</li>
     *   <li>{@code usedTools} - 本会话已注册的工具名（便于回放校验）</li>
     *   <li>{@code carriedUsage} - 截至中断时的累计 token</li>
     *   <li>{@code nextRound} - 工具循环从第几轮继续</li>
     *   <li>{@code originalUserQuery} - 用户最初的提问（记忆写入 / 后续追问标识用）</li>
     * </ul>
     */
    public record PauseState(
            ResolvedConfig config,
            List<ChatMessage> messages,
            List<Map<String, Object>> llmTools,
            List<String> usedTools,
            TokenUsage carriedUsage,
            String lastModel,
            int nextRound,
            String originalUserQuery
    ) {}
}
