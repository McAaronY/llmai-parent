package com.yangyun.llmai.ai.context;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Macro 压缩策略：合并连续同角色消息
 */
@Component
@ConditionalOnProperty(prefix = "llm.context-compact.macro", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MacroCompactStrategy implements ContextCompactStrategy {

    private static final Logger log = LoggerFactory.getLogger(MacroCompactStrategy.class);

    @Override
    public List<ChatMessage> compact(List<ChatMessage> messages, int tokenBudget, ResolvedConfig config) {
        if (messages.size() <= 2) return messages;
        List<ChatMessage> result = new ArrayList<>();
        ChatMessage prev = null;
        for (ChatMessage msg : messages) {
            if (prev != null && sameRole(prev, msg)) {
                prev = mergeMessages(prev, msg);
            } else {
                if (prev != null) result.add(prev);
                prev = msg;
            }
        }
        if (prev != null) result.add(prev);
        if (result.size() < messages.size()) log.info("📦 MacroCompact: 合并消息 {} -> {} 条", messages.size(), result.size());
        return result;
    }

    private boolean sameRole(ChatMessage a, ChatMessage b) {
        if (!a.role().equals(b.role())) return false;
        if ("tool".equals(a.role())) return false;
        if ("assistant".equals(a.role()) && a.toolCalls() != null && !a.toolCalls().isEmpty()) return false;
        return true;
    }

    private ChatMessage mergeMessages(ChatMessage a, ChatMessage b) {
        Object contentA = a.content();
        Object contentB = b.content();
        Object mergedContent;
        if (contentA instanceof String sa && contentB instanceof String sb) {
            mergedContent = sa + "\n" + sb;
        } else if (contentA instanceof List<?> la && contentB instanceof List<?> lb) {
            List<Object> merged = new ArrayList<>(la);
            merged.addAll(lb);
            mergedContent = merged;
        } else {
            mergedContent = contentB;
        }
        String toolCallId = a.toolCallId() != null ? a.toolCallId() : b.toolCallId();
        return new ChatMessage(a.role(), mergedContent, toolCallId, null);
    }

    @Override
    public int estimateTokens(List<ChatMessage> messages) {
        return messages.toString().length() / 4;
    }

    @Override
    public String getName() { return "macro-compact"; }

    @Override
    public boolean isEnabled() { return true; }
}
