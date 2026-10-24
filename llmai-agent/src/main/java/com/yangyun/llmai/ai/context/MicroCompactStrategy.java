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
 * Micro 压缩策略：清理旧工具结果内容
 */
@Component
@ConditionalOnProperty(prefix = "llm.context-compact.micro", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MicroCompactStrategy implements ContextCompactStrategy {

    private static final Logger log = LoggerFactory.getLogger(MicroCompactStrategy.class);

    private final int keepRecentToolResults;

    public MicroCompactStrategy() {
        this.keepRecentToolResults = 3;
    }

    public MicroCompactStrategy(int keepRecentToolResults) {
        this.keepRecentToolResults = keepRecentToolResults;
    }

    @Override
    public List<ChatMessage> compact(List<ChatMessage> messages, int tokenBudget, ResolvedConfig config) {
        int toolResultCount = 0;
        for (ChatMessage msg : messages) {
            if ("user".equals(msg.role()) && msg.content() instanceof List<?> contentList) {
                for (Object part : contentList) {
                    if (part instanceof java.util.Map<?, ?> map && "tool_result".equals(map.get("type"))) {
                        toolResultCount++;
                    }
                }
            }
        }
        if (toolResultCount <= keepRecentToolResults) return messages;

        int cleared = 0;
        List<ChatMessage> result = new ArrayList<>(messages.size());
        for (ChatMessage msg : messages) {
            if ("user".equals(msg.role()) && msg.content() instanceof List<?> contentList) {
                List<Object> newContent = new ArrayList<>();
                for (Object part : contentList) {
                    if (part instanceof java.util.Map<?, ?> map && "tool_result".equals(map.get("type"))) {
                        if (toolResultCount > keepRecentToolResults) {
                            @SuppressWarnings("unchecked")
                            java.util.Map<String, Object> newPart = new java.util.HashMap<String, Object>();
                            for (java.util.Map.Entry<?, ?> entry : map.entrySet()) {
                                newPart.put((String) entry.getKey(), entry.getValue());
                            }
                            Object contentObj = newPart.get("content");
                            if (contentObj instanceof String str && !str.equals("[cleared]")) {
                                newPart.put("content", "[cleared]");
                                cleared++;
                            }
                            toolResultCount--;
                            newContent.add(newPart);
                        } else {
                            newContent.add(part);
                        }
                    } else {
                        newContent.add(part);
                    }
                }
                result.add(new ChatMessage(msg.role(), newContent, msg.toolCallId(), null));
            } else {
                result.add(msg);
            }
        }
        if (cleared > 0) log.info("📦 MicroCompact: 清理了 {} 个旧 tool_result 内容", cleared);
        return result;
    }

    @Override
    public int estimateTokens(List<ChatMessage> messages) {
        return messages.toString().length() / 4;
    }

    @Override
    public String getName() { return "micro-compact"; }

    @Override
    public boolean isEnabled() { return true; }
}
