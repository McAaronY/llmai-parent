package com.yangyun.app.module.mcp;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yangyun.llmai.ai.mcp.McpProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP 系统管理接口的入参/出参 DTO。
 *
 * <p>命名说明：项目全局 ObjectMapper 使用 snake_case 命名策略，前端契约也是 snake_case （{@code transport_type}、{@code
 * request_timeout_ms}）。为了让「HTTP 反序列化」和「配置文件序列化」 两条链路都稳定，字段统一显式标注 {@link JsonProperty}（snake_case）并用
 * {@link JsonAlias} 兼容 camelCase。
 *
 * <p>安全约束：出参 DTO 不含 apiKey 明文，只有 {@code apiKeyConfigured} 与 {@code apiKeyMasked}。
 */
public final class McpServerDtos {

  private McpServerDtos() {}

  /** server 名合法字符集：字母、数字、下划线、中划线（会作为 ToolFactory 工具名前缀与路径参数，必须严格限制）。 */
  public static final String NAME_PATTERN = "[A-Za-z0-9_-]+";

  /** apiKey 脱敏后的展示值（永不回显真实密钥）。 */
  public static final String API_KEY_MASKED = "******";

  /** 配置来源：yml（application-*.yml）。 */
  public static final String CONFIG_SOURCE_YML = "yml";

  /** 配置来源：file（运行目录 config/mcp-servers.json）。 */
  public static final String CONFIG_SOURCE_FILE = "file";

  /** 配置来源：yml + file 合并（file 覆盖同名 yml 项）。 */
  public static final String CONFIG_SOURCE_MERGED = "yml+file";

  /** 传输类型：Streamable HTTP。 */
  public static final String TRANSPORT_HTTP = McpProperties.TRANSPORT_HTTP;

  /** 传输类型：stdio 本地子进程。 */
  public static final String TRANSPORT_STDIO = McpProperties.TRANSPORT_STDIO;

  /** 合法传输类型集合。 */
  public static final List<String> TRANSPORT_TYPES = List.of(TRANSPORT_HTTP, TRANSPORT_STDIO);

  /** 配置项数量上限（防批量灌配置拖垮运行环境）。 */
  public static final int MAX_SERVER_COUNT = 100;

  // ==================== 入参 ====================

  /**
   * 新增/更新 MCP server 配置。
   *
   * <p>校验规则：name 必填且仅允许 {@code [A-Za-z0-9_-]}；{@code transport_type=http} 时 url 必填； {@code
   * transport_type=stdio} 时 command 必填；超时为正数；集合类字段有数量上限。
   */
  public record McpServerSaveRequest(
      @NotBlank(message = "server 名称不能为空")
          @Pattern(regexp = NAME_PATTERN, message = "server 名称只能包含字母、数字、下划线、中划线（长度 1~64）")
          @Size(max = 64, message = "server 名称长度不能超过 64")
          @JsonProperty("name")
          String name,
      @JsonProperty("enabled") Boolean enabled,
      @JsonProperty("transport_type")
          @Pattern(regexp = "(?i)http|stdio", message = "transportType 只能是 http 或 stdio")
          String transportType,
      @Size(max = 2048, message = "url 长度不能超过 2048") String url,
      @Size(max = 512, message = "command 长度不能超过 512") String command,
      @Size(max = 100, message = "启动参数个数不能超过 100") List<String> args,
      @Size(max = 50, message = "环境变量个数不能超过 50") Map<String, String> env,
      @Size(max = 512, message = "apiKey 长度不能超过 512") String apiKey,
      @Size(max = 128, message = "authHeader 长度不能超过 128") String authHeader,
      @Size(max = 64, message = "authPrefix 长度不能超过 64") String authPrefix,
      @Size(max = 50, message = "allowedAgents 个数不能超过 50") List<String> allowedAgents,
      @Min(value = 1000, message = "请求超时不能小于 1000 毫秒")
          @Max(value = 600_000, message = "请求超时不能大于 600000 毫秒")
          @JsonProperty("request_timeout_ms")
          Integer requestTimeoutMs,
      @Min(value = 1000, message = "连接超时不能小于 1000 毫秒")
          @Max(value = 120_000, message = "连接超时不能大于 120000 毫秒")
          @JsonProperty("connect_timeout_ms")
          Integer connectTimeoutMs) {}

  /**
   * MCP 工具调试入参：toolName 必填，arguments 必须是 JSON 对象。
   *
   * <p>{@code arguments} 用 {@link Object} 承载再由 Service 强校验类型，是为了在参数不是对象时 返回可读的中文错误，而不是让 Jackson
   * 抛泛型异常。
   */
  public record McpToolCallRequest(
      @NotBlank(message = "工具名不能为空")
          @Size(max = 256, message = "工具名长度不能超过 256")
          @JsonProperty("tool_name")
          String toolName,
      @JsonProperty("arguments") Object arguments) {}

  // ==================== 出参 ====================

  /** 单个 MCP server 的展示视图（apiKey 已脱敏）。 */
  public record McpServerView(
      @JsonProperty("name") String name,
      @JsonProperty("enabled") boolean enabled,
      @JsonProperty("transport_type") String transportType,
      @JsonProperty("url") String url,
      @JsonProperty("command") String command,
      @JsonProperty("args") List<String> args,
      @JsonProperty("env") Map<String, String> env,
      @JsonProperty("auth_header") String authHeader,
      @JsonProperty("auth_prefix") String authPrefix,
      @JsonProperty("api_key_configured") boolean apiKeyConfigured,
      @JsonProperty("api_key_masked") String apiKeyMasked,
      @JsonProperty("allowed_agents") List<String> allowedAgents,
      @JsonProperty("request_timeout_ms") int requestTimeoutMs,
      @JsonProperty("connect_timeout_ms") int connectTimeoutMs,
      @JsonProperty("connected") boolean connected,
      @JsonProperty("tool_count") int toolCount,
      @JsonProperty("tools") List<String> tools,
      @JsonProperty("tool_schemas") Map<String, Map<String, Object>> toolSchemas,
      @JsonProperty("config_source") String configSource) {}

  /** 工具调试出参：{@code content} 为工具返回文本。 */
  public record McpToolCallResponse(
      @JsonProperty("server") String server,
      @JsonProperty("tool_name") String toolName,
      @JsonProperty("content") String content,
      @JsonProperty("is_error") boolean isError,
      @JsonProperty("elapsed_ms") long elapsedMs) {}

  // ==================== 工具方法 ====================

  /** DTO -> McpProperties.McpServerConfig（null 字段保留配置类默认值）。 */
  public static McpProperties.McpServerConfig toConfig(McpServerSaveRequest req) {
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    if (req.enabled() != null) {
      cfg.setEnabled(req.enabled());
    }
    if (req.transportType() != null && !req.transportType().isBlank()) {
      cfg.setTransportType(req.transportType().trim().toLowerCase());
    }
    if (req.url() != null) {
      cfg.setUrl(req.url().trim());
    }
    if (req.command() != null) {
      cfg.setCommand(req.command().trim());
    }
    if (req.args() != null) {
      cfg.setArgs(new ArrayList<>(req.args()));
    }
    if (req.env() != null) {
      cfg.setEnv(new HashMap<>(req.env()));
    }
    // apiKey 只有显式传值才覆盖：传 null 表示「不改动已保存的密钥」
    if (req.apiKey() != null) {
      cfg.setApiKey(req.apiKey().trim());
    }
    if (req.authHeader() != null) {
      cfg.setAuthHeader(req.authHeader());
    }
    if (req.authPrefix() != null) {
      cfg.setAuthPrefix(req.authPrefix());
    }
    if (req.allowedAgents() != null) {
      cfg.setAllowedAgents(new ArrayList<>(req.allowedAgents()));
    }
    if (req.requestTimeoutMs() != null) {
      cfg.setRequestTimeoutMs(req.requestTimeoutMs());
    }
    if (req.connectTimeoutMs() != null) {
      cfg.setConnectTimeoutMs(req.connectTimeoutMs());
    }
    return cfg;
  }

  /** apiKey 是否已配置（非空）。 */
  public static boolean isApiKeyConfigured(String apiKey) {
    return apiKey != null && !apiKey.isBlank();
  }

  /** arguments 是否为合法 JSON 对象（null 视为无参，合法）。 */
  public static boolean isJsonObject(Object arguments) {
    return arguments == null || arguments instanceof Map;
  }
}
