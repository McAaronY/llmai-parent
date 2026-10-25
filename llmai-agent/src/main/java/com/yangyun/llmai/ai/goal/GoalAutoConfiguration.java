package com.yangyun.llmai.ai.goal;

import com.yangyun.llmai.ai.client.LlmChatClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Goal Loop 自动配置
 * <p>
 * 对应 learn-claude-code s17: Goal Loop
 */
@Configuration
// @EnableConfigurationProperties(GoalProperties.class)  // @ConfigurationProperties 自动注册，无需显式启用
// @ConditionalOnProperty(prefix = "llm.goal", name = "enabled", havingValue = "true", matchIfMissing = true)
public class GoalAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(GoalAutoConfiguration.class);

    @PostConstruct
    public void init() {
        log.info("🎯 GoalAutoConfiguration 已加载");
    }

    @Bean
    public GoalJudge goalJudge(ObjectProvider<LlmChatClient> chatClientProvider, GoalProperties properties) {
        log.info("🎯 GoalAutoConfiguration: 创建 GoalJudge");
        return new GoalJudge(chatClientProvider, properties);
    }

    @Bean
    public AutoContinueController autoContinueController(GoalJudge goalJudge, GoalProperties properties,
                                                          ObjectProvider<LlmChatClient> chatClientProvider) {
        log.info("🎯 GoalAutoConfiguration: 创建 AutoContinueController");
        return new AutoContinueController(goalJudge, properties, chatClientProvider);
    }
}