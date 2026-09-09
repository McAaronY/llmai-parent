package com.yangyun.llmai.ai.mcp;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 配置（挂在 {@code llm.} 前缀下，复用项目既有的 LLM 配置命名空间）。
 *
 * <pre>
 * llm:
 *   mcp:
 *     api-key: ${FUYAO_API_KEY}      # 4 个 fuyao server 共用
 *     auth-header: X-api-key          # 自定义头名
 *     auth-prefix: ""                 # 不加 Bearer；如需 "Bearer xxx" 则填 "Bearer"
 *   mcp-servers:
 *     fuyao-a-share:
 *       enabled: true
 *       url: https://fuyao.aicubes.cn/mcp/a-share
 *       allowed-agents: []            # 空 = 全局可用
 * </pre>
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "llm")
public class McpProperties {

    /** 4 个 MCP server 共用的 API Key（读取自环境变量 FUYAO_API_KEY） */
    private McpAuth mcp = new McpAuth();

    /** serverName -> 配置 */
    private Map<String, McpServerConfig> mcpServers = new HashMap<>();

    @Getter
    @Setter
    public static class McpAuth {
        private String apiKey = "";
        private String authHeader = "Authorization";
        private String authPrefix = "Bearer";
    }

    @Getter
    @Setter
    public static class McpServerConfig {
        /** 是否启用；false 时跳过连接 */
        private boolean enabled = true;
        /** Streamable HTTP 端点 URL（必填） */
        private String url;
        /** 单个 server 可覆盖全局 apiKey，留空则使用 mcp.apiKey */
        private String apiKey;
        /** 单个 server 可覆盖全局 auth-header */
        private String authHeader;
        /** 单个 server 可覆盖全局 auth-prefix */
        private String authPrefix;
        /** 仅这些 Agent 能使用该 server 的工具；空 = 全局可用 */
        private List<String> allowedAgents = new ArrayList<>();
        /** MCP 请求超时（毫秒） */
        private int requestTimeoutMs = 30000;
        /** HTTP 连接超时（毫秒） */
        private int connectTimeoutMs = 10000;
    }
}
