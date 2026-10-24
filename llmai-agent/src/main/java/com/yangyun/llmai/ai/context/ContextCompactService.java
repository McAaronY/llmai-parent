package com.yangyun.llmai.ai.context;

import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 上下文压缩服务
 */
@Service
public class ContextCompactService {

    private static final Logger log = LoggerFactory.getLogger(ContextCompactService.class);

    private final List<ContextCompactStrategy> strategies;
    private final int thresholdPercent;

    public ContextCompactService(
            List<ContextCompactStrategy> strategies,
            @org.springframework.beans.factory.annotation.Value("${llm.context-compact.threshold-percent:80}") int thresholdPercent) {
        this.strategies = strategies.stream().filter(ContextCompactStrategy::isEnabled).toList();
        this.thresholdPercent = thresholdPercent;
        log.info("✅ ContextCompactService 初始化: threshold={}%, 策略数={}", thresholdPercent, this.strategies.size());
        this.strategies.forEach(s -> log.info("  - {}", s.getName()));
    }

    public List<ChatMessage> compactIfNeeded(List<ChatMessage> messages, ResolvedConfig config) {
        int contextWindow = config.contextWindow();
        if (contextWindow <= 0) return messages;

        int tokenBudget = contextWindow * thresholdPercent / 100;
        int currentTokens = estimateTokens(messages);

        if (currentTokens <= tokenBudget) return messages;

        log.info("📦 上下文压缩触发: {} tokens > 预算 {} ({}% of {})", currentTokens, tokenBudget, thresholdPercent, contextWindow);

        List<ChatMessage> compacted = messages;
        for (ContextCompactStrategy strategy : strategies) {
            int beforeTokens = estimateTokens(compacted);
            compacted = strategy.compact(compacted, tokenBudget, config);
            int afterTokens = estimateTokens(compacted);
            log.debug("  - {}: {} -> {} tokens", strategy.getName(), beforeTokens, afterTokens);
            if (afterTokens <= tokenBudget) {
                log.info("✅ 压缩达标: {} tokens <= 预算 {}", afterTokens, tokenBudget);
                break;
            }
        }

        int finalTokens = estimateTokens(compacted);
        if (finalTokens > tokenBudget) log.warn("⚠️ 压缩后仍超预算: {} tokens > 预算 {}，可能影响模型推理", finalTokens, tokenBudget);
        return compacted;
    }

    public int estimateTokens(List<ChatMessage> messages) {
        if (!strategies.isEmpty()) return strategies.get(0).estimateTokens(messages);
        return messages.toString().length() / 4;
    }

    public List<ContextCompactStrategy> getStrategies() { return List.copyOf(strategies); }
}
