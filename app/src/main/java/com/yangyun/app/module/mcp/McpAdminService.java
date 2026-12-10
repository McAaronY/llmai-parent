package com.yangyun.app.module.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.mcp.McpClientManager;
import com.yangyun.llmai.ai.mcp.McpProperties;
import com.yangyun.llmai.ai.mcp.McpToolCallException;
import com.yangyun.llmai.ai.mcp.McpToolCallResult;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * MCP server 配置管理与工具调试服务。
 *
 * <h3>配置模型</h3>
 *
 * <ul>
 *   <li>yml（{@code llm.mcp-servers}）为基线配置；
 *   <li>运行目录 {@code config/mcp-servers.json} 为管理员维护的增量配置，同名 server **以文件为准覆盖 yml**；
 *   <li>运行时 {@link McpProperties#getMcpServers()} 始终是「yml 基线 + 文件覆盖」的合并结果， MCP 客户端与工具注册都读这份合并视图。
 * </ul>
 *
 * <h3>并发</h3>
 *
 * 所有会改动运行时配置的入口（保存/删除/启动加载）都在同一把锁内完成「改配置 → 落盘 → 重连」， 因此 reload 与配置写入不会交叉出半更新状态。
 *
 * <h3>安全</h3>
 *
 * 出参永不回显 apiKey，只给 {@code apiKeyConfigured} 与 {@code apiKeyMasked}； 日志与异常信息不含密钥。
 */
@Service
public class McpAdminService {

  private static final Logger log = LoggerFactory.getLogger(McpAdminService.class);

  /** 保存配置时对 yml 同名 server 的提示语。 */
  private static final String OVERRIDE_YML_HINT = "该 server 在 yml 中已配置，保存后以本配置为准";

  private final McpProperties properties;
  private final McpServerConfigStore store;
  private final ObjectMapper objectMapper;
  private final ObjectProvider<McpClientManager> clientManagerProvider;

  /** 配置写操作锁（与 reload 串行化）。 */
  private final Object configLock = new Object();

  /** 启动时是否已从配置文件加载完成（保证只加载一次）。 */
  private volatile boolean fileLoaded = false;

  /** yml 基线中的 server 名（容器刷新后填充，用于区分配置来源与提示覆盖）。 */
  private final Set<String> ymlConfiguredNames = new LinkedHashSet<>();

  /**
   * Spring 主构造器。
   *
   * <p>{@link McpClientManager} 用 {@link ObjectProvider} 延迟获取：本服务在容器刷新事件里就要操作 MCP 客户端，
   * 构造期直接注入会把客户端创建提前，可能与 MCP 自身初始化顺序冲突。
   */
  @Autowired
  public McpAdminService(
      McpProperties properties,
      McpServerConfigStore store,
      ObjectMapper objectMapper,
      ObjectProvider<McpClientManager> clientManagerProvider) {
    this.properties = properties;
    this.store = store;
    this.objectMapper = objectMapper;
    this.clientManagerProvider = clientManagerProvider;
  }

  /** 测试用构造器（直接给定客户端管理器，可为 null 表示无客户端环境）。 */
  McpAdminService(
      McpProperties properties,
      McpServerConfigStore store,
      ObjectMapper objectMapper,
      McpClientManager clientManager) {
    this.properties = properties;
    this.store = store;
    this.objectMapper = objectMapper;
    this.clientManagerProvider = clientManager == null ? null : fixedProvider(clientManager);
  }

  private static ObjectProvider<McpClientManager> fixedProvider(McpClientManager manager) {
    return new ObjectProvider<>() {
      @Override
      public McpClientManager getObject() {
        return manager;
      }

      @Override
      public McpClientManager getObject(Object... args) {
        return manager;
      }

      @Override
      public McpClientManager getIfAvailable() {
        return manager;
      }

      @Override
      public McpClientManager getIfUnique() {
        return manager;
      }
    };
  }

  /** MCP 客户端管理器（可能为 null，例如工具模块未启用）。 */
  private McpClientManager clientManager() {
    return clientManagerProvider == null ? null : clientManagerProvider.getIfAvailable();
  }

  // ==================== 启动加载 ====================

  /**
   * 启动时把 {@code config/mcp-servers.json} 合并进运行时配置。
   *
   * <p>由容器刷新事件触发（不用 {@code @PostConstruct}，避免依赖尚未完成的 Bean）。 幂等：重复调用不会重复加载。
   */
  public void loadFileConfigOnce() {
    if (fileLoaded) {
      return;
    }
    synchronized (configLock) {
      if (fileLoaded) {
        return;
      }
      Map<String, McpProperties.McpServerConfig> fromFile = store.load();
      // 记录 yml 基线中已有的 server（文件合并后 properties 已无法区分来源）
      ymlConfiguredNames.addAll(properties.getMcpServers().keySet());
      if (!fromFile.isEmpty()) {
        int overridden = 0;
        for (Map.Entry<String, McpProperties.McpServerConfig> entry : fromFile.entrySet()) {
          if (properties.getMcpServers().containsKey(entry.getKey())) {
            overridden++;
          }
          properties.getMcpServers().put(entry.getKey(), entry.getValue());
        }
        log.info("📄 MCP 配置文件已合并进运行时配置：文件 {} 个 server，覆盖 yml 同名 {} 个", fromFile.size(), overridden);
      }
      fileLoaded = true;
    }
    reconnectAll();
  }

  /** 按当前运行时配置重连所有 server（启动加载与保存/删除后复用）。 */
  private void reconnectAll() {
    McpClientManager manager = clientManager();
    if (manager == null) {
      return;
    }
    try {
      manager.reloadAll();
    } catch (Exception e) {
      // 单个 server 连接失败由 McpClientManager 内部消化，这里只兜底日志
      log.error("❌ MCP 全量重连失败: {}", e.getMessage(), e);
    }
  }

  // ==================== 配置 CRUD ====================

  /**
   * 新增或更新 MCP server 配置。
   *
   * @param request 已通过的 DTO 校验
   * @return 保存后的 server 视图（apiKey 脱敏）
   */
  public Result<McpServerDtos.McpServerView> save(McpServerDtos.McpServerSaveRequest request) {
    String name = request.name().trim();
    validateTransportRequiredFields(request);

    McpProperties.McpServerConfig previous = properties.getMcpServers().get(name);
    McpProperties.McpServerConfig config = McpServerDtos.toConfig(request);
    if (previous != null && !McpServerDtos.isApiKeyConfigured(config.getApiKey())) {
      // 未提交新密钥时保留原值，避免保存其它字段把已有密钥清掉
      config.setApiKey(previous.getApiKey());
    }

    synchronized (configLock) {
      boolean fromYmlBaseline = ymlConfiguredNames.contains(name);
      try {
        store.put(name, config);
      } catch (IOException e) {
        log.error("❌ MCP server [{}] 配置落盘失败: {}", name, e.getMessage(), e);
        throw new BusinessException(500, "配置保存失败（写入配置文件出错）");
      }
      properties.getMcpServers().put(name, config);
      ymlConfiguredNames.add(name);
      log.info(
          "✅ 保存 MCP server 配置 [{}]（enabled={}, transport={}）",
          name,
          config.isEnabled(),
          config.getTransportType());
      applyAndReconnect(name, config);
      if (fromYmlBaseline) {
        log.info("ℹ MCP server [{}] {}：已写入配置文件", name, OVERRIDE_YML_HINT);
      }
    }
    return Resp.ok(toView(name, config, true));
  }

  /**
   * 删除 MCP server 配置（同时断开连接、注销其工具）。
   *
   * @return 被删除的 server 名
   */
  public Result<Map<String, Object>> delete(String name) {
    String serverName = requireName(name);
    boolean existed = properties.getMcpServers().containsKey(serverName);
    if (!existed) {
      throw BusinessException.notFound("未配置的 MCP server: " + serverName);
    }
    synchronized (configLock) {
      McpClientManager manager = clientManager();
      if (manager != null) {
        try {
          // 先断开，避免残留连接与已注销的工具
          manager.disconnect(serverName);
        } catch (Exception e) {
          log.warn("⚠ 删除 MCP server [{}] 时断开连接失败: {}", serverName, e.getMessage());
        }
      }
      try {
        store.remove(serverName);
      } catch (IOException e) {
        log.error("❌ MCP server [{}] 配置文件更新失败: {}", serverName, e.getMessage(), e);
        throw new BusinessException(500, "配置删除失败（更新配置文件出错）");
      }
      properties.getMcpServers().remove(serverName);
      log.info("🗑 已删除 MCP server 配置 [{}]（配置文件与运行时配置均已移除）", serverName);
    }
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("name", serverName);
    data.put("deleted", true);
    return Resp.ok(data);
  }

  /** 列出所有 server（yml + 文件），apiKey 脱敏，附带连接状态与工具清单。 */
  public Result<List<McpServerDtos.McpServerView>> listServers() {
    Set<String> active = activeServers();
    List<McpServerDtos.McpServerView> rows = new ArrayList<>();
    properties
        .getMcpServers()
        .forEach((name, cfg) -> rows.add(toView(name, cfg, active.contains(name))));
    return Resp.ok(rows);
  }

  // ==================== 工具调试 ====================

  /**
   * 调用指定 server 的某个工具（管理端调试）。
   *
   * <p>校验顺序：server 存在 → server 已连接 → 工具名在该 server 工具集合内（白名单）→ 参数是 JSON 对象 → 发起调用。
   */
  public Result<McpServerDtos.McpToolCallResponse> callTool(
      String name, McpServerDtos.McpToolCallRequest request) {
    String serverName = requireName(name);
    if (!properties.getMcpServers().containsKey(serverName)) {
      throw BusinessException.notFound("未配置的 MCP server: " + serverName);
    }
    // 先校参数格式（客户端错误优先于「未连接」），避免调试时先被连接状态题住
    if (!McpServerDtos.isJsonObject(request.arguments())) {
      throw BusinessException.badRequest("arguments 必须是 JSON 对象");
    }
    @SuppressWarnings("unchecked")
    Map<String, Object> arguments =
        request.arguments() == null ? Map.of() : (Map<String, Object>) request.arguments();

    McpClientManager manager = clientManager();
    if (manager == null) {
      throw new BusinessException(502, "MCP 客户端未启用，无法调试工具");
    }
    if (!manager.activeServers().contains(serverName)) {
      throw new BusinessException(400, "MCP server 未连接: " + serverName + "，请先执行重连");
    }
    if (!manager.remoteToolNamesOf(serverName).contains(request.toolName())) {
      throw BusinessException.badRequest(
          "工具不在 server [" + serverName + "] 的工具集合内: " + request.toolName());
    }

    long start = System.currentTimeMillis();
    try {
      McpToolCallResult result = manager.callTool(serverName, request.toolName(), arguments);
      long elapsed = System.currentTimeMillis() - start;
      // 只记录工具名与耗时，不打印 arguments（可能含敏感数据）
      log.info(
          "🔧 MCP 调试调用 server={} tool={} isError={} 耗时={}ms",
          serverName,
          request.toolName(),
          result.isError(),
          elapsed);
      return Resp.ok(
          new McpServerDtos.McpToolCallResponse(
              serverName, request.toolName(), result.content(), result.isError(), elapsed));
    } catch (McpToolCallException e) {
      throw switch (e.getReason()) {
        case TOOL_NOT_FOUND -> BusinessException.badRequest("工具不存在: " + request.toolName());
        case NOT_CONNECTED ->
            new BusinessException(400, "MCP server 未连接: " + serverName + "，请先执行重连");
        case TIMEOUT ->
            new BusinessException(504, "工具调用超时（已超过 server 配置的请求超时）: " + request.toolName());
        case FAILURE -> new BusinessException(502, "工具调用失败: " + safeReason(e));
      };
    } catch (Exception e) {
      log.error("❌ MCP 调试调用异常 server={} tool={}", serverName, request.toolName(), e);
      throw new BusinessException(502, "工具调用失败: " + safeReason(e));
    }
  }

  // ==================== 私有方法 ====================

  /** 按传输类型校验必填项（DTO 注解只能约束格式，跨字段规则在这里做）。 */
  private void validateTransportRequiredFields(McpServerDtos.McpServerSaveRequest request) {
    String transport =
        request.transportType() == null || request.transportType().isBlank()
            ? McpProperties.TRANSPORT_HTTP
            : request.transportType().trim().toLowerCase();
    if (McpProperties.TRANSPORT_STDIO.equals(transport)) {
      if (request.command() == null || request.command().isBlank()) {
        throw BusinessException.badRequest("transportType=stdio 时 command 不能为空");
      }
    } else {
      if (request.url() == null || request.url().isBlank()) {
        throw BusinessException.badRequest("transportType=http 时 url 不能为空");
      }
    }
  }

  /** 配置变更后应用并让指定 server 生效（enabled 则重连，disabled 则断开）。 */
  private void applyAndReconnect(String name, McpProperties.McpServerConfig config) {
    McpClientManager manager = clientManager();
    if (manager == null) {
      return;
    }
    try {
      if (config.isEnabled()) {
        manager.reload(name);
      } else {
        manager.disconnect(name);
      }
    } catch (IllegalArgumentException e) {
      log.warn("⚠ MCP server [{}] 生效失败: {}", name, e.getMessage());
    } catch (Exception e) {
      log.error("❌ MCP server [{}] 生效（重连/断开）失败: {}", name, e.getMessage(), e);
    }
  }

  private Set<String> activeServers() {
    McpClientManager manager = clientManager();
    return manager == null ? Set.of() : manager.activeServers();
  }

  private String requireName(String name) {
    if (name == null || name.isBlank()) {
      throw BusinessException.badRequest("server 名称不能为空");
    }
    String trimmed = name.trim();
    if (!trimmed.matches(McpServerDtos.NAME_PATTERN)) {
      throw BusinessException.badRequest("server 名称只能包含字母、数字、下划线、中划线: " + name);
    }
    return trimmed;
  }

  /** 组装展示视图：apiKey 脱敏、补连接状态与工具清单、标注配置来源。 */
  private McpServerDtos.McpServerView toView(
      String name, McpProperties.McpServerConfig cfg, boolean connected) {
    Set<String> tools = toolsOf(name);
    boolean inFile = store.names().contains(name);
    String configSource =
        inFile ? McpServerDtos.CONFIG_SOURCE_FILE : McpServerDtos.CONFIG_SOURCE_YML;
    // schema 的 key 与 tools 列表对齐（都是 serverName__remoteName），前端选中即可取到 schema
    Map<String, Map<String, Object>> schemas = toolSchemasAsFullName(name);
    return new McpServerDtos.McpServerView(
        name,
        cfg.isEnabled(),
        cfg.isStdio() ? McpServerDtos.TRANSPORT_STDIO : McpServerDtos.TRANSPORT_HTTP,
        cfg.getUrl(),
        cfg.getCommand(),
        cfg.getArgs() == null ? List.of() : List.copyOf(cfg.getArgs()),
        cfg.getEnv() == null ? Map.of() : Map.copyOf(cfg.getEnv()),
        cfg.getAuthHeader(),
        cfg.getAuthPrefix(),
        McpServerDtos.isApiKeyConfigured(cfg.getApiKey()),
        McpServerDtos.isApiKeyConfigured(cfg.getApiKey()) ? McpServerDtos.API_KEY_MASKED : null,
        cfg.getAllowedAgents() == null ? List.of() : List.copyOf(cfg.getAllowedAgents()),
        cfg.getRequestTimeoutMs(),
        cfg.getConnectTimeoutMs(),
        connected,
        tools.size(),
        new ArrayList<>(tools),
        schemas,
        configSource);
  }

  /** 把 McpClientManager 以远端工具名为 key 的 schema 重新按 serverName__remoteName 组织，与 tools 列表对齐。 */
  private Map<String, Map<String, Object>> toolSchemasAsFullName(String serverName) {
    McpClientManager manager = clientManager();
    Map<String, Map<String, Object>> raw =
        manager == null ? Map.of() : manager.toolSchemasOf(serverName);
    Map<String, Map<String, Object>> mapped = new LinkedHashMap<>();
    for (Map.Entry<String, Map<String, Object>> entry : raw.entrySet()) {
      mapped.put(serverName + "__" + entry.getKey(), entry.getValue());
    }
    return mapped;
  }

  private Set<String> toolsOf(String name) {
    McpClientManager manager = clientManager();
    return manager == null ? Set.of() : manager.toolsOf(name);
  }

  /** 把异常原因压成一行可读文本，避免把堆栈/敏感信息带给前端。 */
  private static String safeReason(Exception e) {
    String msg = e.getMessage();
    if (msg == null || msg.isBlank()) {
      return e.getClass().getSimpleName();
    }
    String oneLine = msg.replaceAll("\\s+", " ").trim();
    return oneLine.length() > 300 ? oneLine.substring(0, 300) + "..." : oneLine;
  }
}
