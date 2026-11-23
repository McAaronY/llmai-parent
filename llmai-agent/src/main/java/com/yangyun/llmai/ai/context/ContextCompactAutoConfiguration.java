package com.yangyun.llmai.ai.context;

import com.yangyun.llmai.ai.client.LlmChatClient;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/** 上下文压缩模块自动配置 */
@Configuration
@ConditionalOnProperty(
    prefix = "llm.context-compact",
    name = "enabled",
    havingValue = "true",
    matchIfMissing = true)
public class ContextCompactAutoConfiguration {

  @Bean
  public MicroCompactStrategy microCompactStrategy() {
    return new MicroCompactStrategy();
  }

  @Bean
  public SnipCompactStrategy snipCompactStrategy() {
    return new SnipCompactStrategy();
  }

  @Bean
  public MacroCompactStrategy macroCompactStrategy() {
    return new MacroCompactStrategy();
  }

  @Bean
  public SummaryCompactStrategy summaryCompactStrategy(
      @Lazy ObjectProvider<LlmChatClient> chatClientProvider,
      @Value("${llm.context-compact.summary.model-key:}") String modelKey) {
    return new SummaryCompactStrategy(chatClientProvider, modelKey);
  }

  @Bean
  public ContextCompactService contextCompactService(
      List<ContextCompactStrategy> strategies,
      @Value("${llm.context-compact.threshold-percent:80}") int thresholdPercent) {
    return new ContextCompactService(strategies, thresholdPercent);
  }
}
