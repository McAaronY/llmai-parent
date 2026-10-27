package com.yangyun.llmai.ai.context;

import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Summary 压缩策略：LLM 生成历史摘要替换早期历史
 */
@Component
@ConditionalOnProperty(prefix = "llm.context-compact.summary", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SummaryCompactStrategy implements ContextCompactStrategy {

    private static final Logger log = LoggerFactory.getLogger(SummaryCompactStrategy.class);

    private final ObjectProvider<LlmChatClient> chatClientProvider;
    private final String summaryModelKey;

    public SummaryCompactStrategy(ObjectProvider<LlmChatClient> chatClientProvider,
                                  @org.springframework.beans.factory.annotation.Value("${llm.context-compact.summary.model-key:}") String summaryModelKey) {
        this.chatClientProvider = chatClientProvider;
        this.summaryModelKey = summaryModelKey;
    }

    private LlmChatClient getChatClient() {
        return chatClientProvider.getIfAvailable();
    }

    @Override
    public List<ChatMessage> compact(List<ChatMessage> messages, int tokenBudget, ResolvedConfig config) {
        LlmChatClient chatClient = getChatClient();
        if (chatClient == null) {
            log.warn("⚠️ SummaryCompact: LlmChatClient 不可用，跳过摘要压缩");
            return messages;
        }

        int keepRecentRounds = 2;
        int keepMessages = keepRecentRounds * 2;
        if (messages.size() <= keepMessages + 1) return messages;

        ChatMessage systemMsg = messages.get(0);
        List<ChatMessage> earlyHistory = messages.subList(1, messages.size() - keepMessages);
        List<ChatMessage> recentHistory = messages.subList(messages.size() - keepMessages, messages.size());
        if (earlyHistory.isEmpty()) return messages;

        // 确保 recentHistory 中至少有一条 user 消息，如果没有则从 earlyHistory 找最后一条 user 保留
        boolean hasUserInRecent = recentHistory.stream().anyMatch(m -> "user".equals(m.role()));
        ChatMessage lastUserMsg = null;
        if (!hasUserInRecent) {
            for (int i = earlyHistory.size() - 1; i >= 0; i--) {
                if ("user".equals(earlyHistory.get(i).role())) {
                    lastUserMsg = earlyHistory.get(i);
                    // 从 earlyHistory 移除，避免重复
                    earlyHistory = new ArrayList<>(earlyHistory);
                    earlyHistory.remove(i);
                    break;
                }
            }
        }

        try {
            String historyText = buildHistoryText(earlyHistory);
            String prompt = "请将以下对话历史压缩为一段简洁的中文摘要，保留关键信息：\n"
                    + "- 用户问过什么关键问题\n"
                    + "- 助手给出了什么关键回答/结论\n"
                    + "- 使用了什么工具、得到了什么关键数据\n"
                    + "- 当前任务进展到哪一步\n\n"
                    + "对话历史：\n" + historyText + "\n\n"
                    + "摘要要求：不超过 500 字，只保留关键事实，不要闲聊内容。";

            String summary = chatClient.simpleChat(summaryModelKey.isEmpty() ? config.model() : summaryModelKey,
                    "你是对话历史摘要助手，只输出摘要正文，不要任何解释。", prompt);

            if (summary == null || summary.isBlank()) {
                log.warn("⚠️ SummaryCompact: 模型返回空摘要，跳过");
                return messages;
            }

            List<ChatMessage> compacted = new ArrayList<>();
            compacted.add(systemMsg);
            compacted.add(new ChatMessage("assistant", "[历史摘要]\n" + summary.strip()));
            // 如果有从 earlyHistory 保留的 user 消息，插在摘要之后
            if (lastUserMsg != null) {
                compacted.add(lastUserMsg);
            }
            compacted.addAll(recentHistory);

            log.info("📦 SummaryCompact: 早期历史 {} 条压缩为 1 条摘要，消息 {} -> {} 条{}",
                    earlyHistory.size(), messages.size(), compacted.size(),
                    lastUserMsg != null ? " (保留 1 条 user 消息)" : "");
            return compacted;

        } catch (Exception e) {
            log.error("❌ SummaryCompact 生成摘要失败", e);
            return messages;
        }
    }

    private String buildHistoryText(List<ChatMessage> history) {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (ChatMessage msg : history) {
            String role = "assistant".equals(msg.role()) ? "助手" : "用户";
            String content = contentToString(msg.content());
            sb.append(i++).append(". [").append(role).append("] ").append(content).append("\n");
        }
        return sb.toString();
    }

    private String contentToString(Object content) {
        if (content == null) return "";
        if (content instanceof String s) return s;
        if (content instanceof List<?> list) {
            StringBuilder sb = new StringBuilder();
            for (Object part : list) {
                if (part instanceof java.util.Map<?, ?> map) {
                    String type = String.valueOf(map.get("type"));
                    if ("text".equals(type)) sb.append(map.get("content")).append(" ");
                    else if ("tool_result".equals(type)) sb.append("[工具结果] ").append(map.get("content")).append(" ");
                }
            }
            return sb.toString().trim();
        }
        return content.toString();
    }

    @Override
    public int estimateTokens(List<ChatMessage> messages) {
        return messages.toString().length() / 4;
    }

    @Override
    public String getName() { return "summary-compact"; }

    @Override
    public boolean isEnabled() { return true; }
}