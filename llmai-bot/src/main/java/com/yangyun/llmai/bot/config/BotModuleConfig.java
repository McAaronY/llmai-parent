package com.yangyun.llmai.bot.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * llmai-bot 模块内部 Bean 配置。
 */
@Configuration
public class BotModuleConfig {

    /** 游戏随机源（独立 Bean 便于测试注入固定序列）。 */
    @Bean
    public java.util.Random gameRandom() {
        return new java.util.Random();
    }
}
