package com.yangyun.app.config;

import com.yangyun.app.module.chat.ChatTaskProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 启用长耗时对话相关配置绑定（{@code llmai.chat.*}）。
 *
 * <p>与 {@code llmai-agent} 里 {@code SkillConfig} 同样的写法：Bean 由组件扫描装配， 这里只负责 properties 绑定，避免在业务类上散落
 * {@code @Value} 导致同一组参数到处抄。
 *
 * @see ChatTaskProperties
 */
@Configuration
@EnableConfigurationProperties(ChatTaskProperties.class)
public class ChatTaskConfig {}
