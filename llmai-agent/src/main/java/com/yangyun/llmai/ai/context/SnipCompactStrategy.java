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
 * Snip 压缩策略：截断超长工具结果
 */
@Component
@ConditionalOnProperty(prefix = "llm.context-compact.snip", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SnipCompactStrategy implements ContextCompactStrategy {

    private static final Logger log = LoggerFactory.getLogger(SnipCompactStrategy.class);

    private final int maxToolResultChars;

    public SnipCompactStrategy() {
        this.maxToolResultChars = 5000;
    }

    public SnipCompactStrategy(int maxToolResultChars) {
        this.maxToolResultChars = maxToolResultChars;
    }

    @Override
    public List<ChatMessage> compact(List<ChatMessage> messages, int tokenBudget, ResolvedConfig config) {
        boolean anySnipped = false;
        List<ChatMessage> result = new ArrayList<>(messages.size());
        for (ChatMessage msg : messages) {
            if ("user".equals(msg.role()) && msg.content() instanceof List<?> contentList) {
                List<Object> newContent = new ArrayList<>();
                for (Object part : contentList) {
                    if (part instanceof java.util.Map<?, ?> map && "tool_result".equals(map.get("type"))) {
                        Object contentObj = map.get("content");
                        if (contentObj instanceof String str && str.length() > maxToolResultChars) {
                            @SuppressWarnings("unchecked")
                            java.util.HashMap<String, Object> newPart = new java.util.HashMap<String, Object>();
                            for (java.util.Map.Entry<?, ?> entry : map.entrySet()) {
                                newPart.put((String) entry.getKey(), entry.getValue());
                            }
                            String snipped = str.substring(0, maxToolResultChars)
                                    + "\n...（结果过长已截断，请只按上面的内容回答，不要再调工具要更多）";
                            newPart.put("content", snipped);
                            newContent.add(newPart);
                            anySnipped = true;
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
        if (anySnipped) log.info("📦 SnipCompact: 截断了超长 tool_result");
        return result;
    }

    @Override
    public int estimateTokens(List<ChatMessage> messages) {
        return messages.toString().length() / 4;
    }

    @Override
    public String getName() { return "snip-compact"; }

    @Override
    public boolean isEnabled() { return true; }
}
