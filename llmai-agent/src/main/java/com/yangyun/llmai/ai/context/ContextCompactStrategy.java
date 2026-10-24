package com.yangyun.llmai.ai.context;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;

import java.util.List;

/**
 * 上下文压缩策略接口
 */
public interface ContextCompactStrategy {

    List<ChatMessage> compact(List<ChatMessage> messages, int tokenBudget, ResolvedConfig config);

    int estimateTokens(List<ChatMessage> messages);

    String getName();

    boolean isEnabled();
}
