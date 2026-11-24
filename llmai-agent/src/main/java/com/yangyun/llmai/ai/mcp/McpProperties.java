package com.yangyun.llmai.ai.mcp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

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
 *     local-filesystem:               # stdio 示例（本地子进程）
 *       enabled: true
 *       transport-type: stdio
 *       command: npx
 *       args: ["-y", "@modelcontextprotocol/server-filesystem", "/tmp"]
 *       env:
 *         LOG_LEVEL: info
 * </pre>
 */
@ConfigurationProperties(prefix = "llm")
public class McpProperties {

  /** 传输类型常量：Streamable HTTP（默认） */
  public static final String TRANSPORT_HTTP = "http";

  /** 传输类型常量：stdio 本地子进程 */
  public static final String TRANSPORT_STDIO = "stdio";

  /** 4 个 MCP server 共用的 API Key（读取自环境变量 FUYAO_API_KEY） */
  private McpAuth mcp = new McpAuth();

  /** serverName -> 配置 */
  private Map<String, McpServerConfig> mcpServers = new HashMap<>();

  /** 启用的 server 名称列表 */
  private List<String> enabledServers = new ArrayList<>();

  /** 连接超时（毫秒） */
  private int connectTimeoutMs = 10000;

  /** 读超时（毫秒） */
  private int readTimeoutMs = 30000;

  /** 最大重试次数 */
  private int maxRetries = 3;

  public static class McpAuth {
    private String apiKey = "";
    private String authHeader = "Authorization";
    private String authPrefix = "Bearer";

    public String getApiKey() {
      return apiKey;
    }

    public void setApiKey(String apiKey) {
      this.apiKey = apiKey;
    }

    public String getAuthHeader() {
      return authHeader;
    }

    public void setAuthHeader(String authHeader) {
      this.authHeader = authHeader;
    }

    public String getAuthPrefix() {
      return authPrefix;
    }

    public void setAuthPrefix(String authPrefix) {
      this.authPrefix = authPrefix;
    }
  }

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

    /** 传输类型：{@code http}（默认，Streamable HTTP）或 {@code stdio}（本地子进程） */
    private String transportType = TRANSPORT_HTTP;

    /** stdio 模式：启动命令（如 npx / node / python），必填 */
    private String command;

    /** stdio 模式：启动参数 */
    private List<String> args = new ArrayList<>();

    /** stdio 模式：附加环境变量（会叠加到操作系统继承的环境变量之上） */
    private Map<String, String> env = new HashMap<>();

    public boolean isEnabled() {
      return enabled;
    }

    public void setEnabled(boolean enabled) {
      this.enabled = enabled;
    }

    public String getUrl() {
      return url;
    }

    public void setUrl(String url) {
      this.url = url;
    }

    public String getApiKey() {
      return apiKey;
    }

    public void setApiKey(String apiKey) {
      this.apiKey = apiKey;
    }

    public String getAuthHeader() {
      return authHeader;
    }

    public void setAuthHeader(String authHeader) {
      this.authHeader = authHeader;
    }

    public String getAuthPrefix() {
      return authPrefix;
    }

    public void setAuthPrefix(String authPrefix) {
      this.authPrefix = authPrefix;
    }

    public List<String> getAllowedAgents() {
      return allowedAgents;
    }

    public void setAllowedAgents(List<String> allowedAgents) {
      this.allowedAgents = allowedAgents;
    }

    public int getRequestTimeoutMs() {
      return requestTimeoutMs;
    }

    public void setRequestTimeoutMs(int requestTimeoutMs) {
      this.requestTimeoutMs = requestTimeoutMs;
    }

    public int getConnectTimeoutMs() {
      return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
      this.connectTimeoutMs = connectTimeoutMs;
    }

    public String getTransportType() {
      return transportType;
    }

    public void setTransportType(String transportType) {
      this.transportType = transportType;
    }

    public String getCommand() {
      return command;
    }

    public void setCommand(String command) {
      this.command = command;
    }

    public List<String> getArgs() {
      return args;
    }

    public void setArgs(List<String> args) {
      this.args = args == null ? new ArrayList<>() : args;
    }

    public Map<String, String> getEnv() {
      return env;
    }

    public void setEnv(Map<String, String> env) {
      this.env = env == null ? new HashMap<>() : env;
    }

    /** 是否为 stdio 传输模式 */
    public boolean isStdio() {
      return TRANSPORT_STDIO.equalsIgnoreCase(transportType);
    }
  }

  // ==================== 手动 getter/setter ====================

  public McpAuth getMcp() {
    return mcp;
  }

  public void setMcp(McpAuth mcp) {
    this.mcp = mcp;
  }

  public Map<String, McpServerConfig> getMcpServers() {
    return mcpServers;
  }

  public void setMcpServers(Map<String, McpServerConfig> mcpServers) {
    this.mcpServers = mcpServers;
  }

  public List<String> getEnabledServers() {
    return enabledServers;
  }

  public void setEnabledServers(List<String> enabledServers) {
    this.enabledServers = enabledServers;
  }

  public int getConnectTimeoutMs() {
    return connectTimeoutMs;
  }

  public void setConnectTimeoutMs(int connectTimeoutMs) {
    this.connectTimeoutMs = connectTimeoutMs;
  }

  public int getReadTimeoutMs() {
    return readTimeoutMs;
  }

  public void setReadTimeoutMs(int readTimeoutMs) {
    this.readTimeoutMs = readTimeoutMs;
  }

  public int getMaxRetries() {
    return maxRetries;
  }

  public void setMaxRetries(int maxRetries) {
    this.maxRetries = maxRetries;
  }
}
