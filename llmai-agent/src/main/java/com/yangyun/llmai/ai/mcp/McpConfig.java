package com.yangyun.llmai.ai.mcp;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 启用 {@link McpProperties} 配置绑定。
 * MCP 客户端管理器 {@link McpClientManager} 由 @Component 自动装配，无需额外 Bean。
 */
@Configuration
@EnableConfigurationProperties(McpProperties.class)
public class McpConfig {
}
