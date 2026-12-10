package com.yangyun.llmai.ai.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import com.yangyun.llmai.ai.tool.ToolFactory;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 统一管理所有 MCP Server。
 *
 * <p>使用两种传输：
 *
 * <ul>
 *   <li>{@code transport-type: http}（默认）—— {@link HttpClientStreamableHttpTransport}，对应 MCP
 *       Streamable HTTP 传输，协议版本 {@code 2025-06-18}；
 *   <li>{@code transport-type: stdio} —— {@link StdioClientTransport}，拉本地子进程（npx / node / python
 *       等）通过 标准输入输出通信。
 * </ul>
 *
 * <p>HTTP 传输的 4 个关键调优（详见 {@link #createHttpTransport}）：
 *
 * <ul>
 *   <li><b>endpoint(baseUri)</b>：SDK 默认 endpoint="/mcp"，拼接后会丢掉 URL 里的子路径， 导致 reconnect 阶段 GET 到错误的
 *       301 重定向页面。把 endpoint 设成与 baseUri 完全相同的绝对 URL 后，resolveUri 会原样返回，POST/GET 都打到完整子路径。
 *   <li><b>openConnectionOnStartup(false)</b>：fuyao 服务端不接受 SSE 长连接， 主动 GET 会被返回 405 + JSON
 *       错误。关掉后只在明确需要时升级。
 *   <li><b>supportedProtocolVersions(...)</b>：注意 SDK 实际拿 list 的<b>最后一个</b>元素 作为 initialize
 *       请求的协议版本，所以把 2024-11-05 放最后（保持原行为）。
 *   <li><b>{@link SseTolerantTransport}</b>：包一层传输，把 fuyao 不支持 SSE 通道引起的 {@code
 *       McpTransportException: Invalid SSE response. Status code: 405 ...} 只打一行 日志然后跳过，不再让 SDK 打印
 *       "Handling exception" + 几十行 reactor 堆栈。
 * </ul>
 *
 * <ul>
 *   <li>启动时遍历 {@code llm.mcp-servers}，对每个启用的 server 建立同步连接并握手
 *   <li>读取远端 {@code tools/list}，把每个工具按 {@code serverName__toolName} 命名注册到 {@link ToolFactory}
 *   <li>工具执行时透传到 MCP server 的 {@code tools/call}，结果拼接文本内容返回
 *   <li>支持热重启：{@link #reload(String)} / {@link #reloadAll()}
 * </ul>
 */
@Component
public class McpClientManager {

  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(McpClientManager.class);

  private final McpProperties properties;
  private final ToolFactory toolFactory;
  private final ObjectMapper objectMapper = new ObjectMapper();

  /**
   * MeterRegistry 使用 ObjectProvider 注入，避免测试环境无 Spring 容器时报错 （生产环境 Spring Boot Actuator 自动装配
   * SimpleMeterRegistry）。
   */
  private final MeterRegistry meterRegistry;

  /** serverName -> 已连接客户端 */
  private final Map<String, McpSyncClient> clients = new ConcurrentHashMap<>();

  /** serverName -> 传输包装（用于统计被跳过的 SSE 异常次数） */
  private final Map<String, SseTolerantTransport> transports = new ConcurrentHashMap<>();

  /** 注册到 ToolFactory 的工具名（serverName__toolName）集合，用于反注册 */
  private final Map<String, Set<String>> serverTools = new ConcurrentHashMap<>();

  /** 工具名 -> 远端真实工具名（去掉 serverName 前缀） */
  private final Map<String, String> fullToRemoteName = new ConcurrentHashMap<>();

  /** serverName -> (远端工具名 -> inputSchema)，供管理端「函数调试」按 schema 生成入参示例。 */
  private final Map<String, Map<String, Map<String, Object>>> toolSchemas =
      new ConcurrentHashMap<>();

  /**
   * Spring 主构造器。
   *
   * <p>用 {@code @Autowired(required = false)} 配合 {@link ObjectProvider}， 避免测试 / 非 Web 环境下 {@code
   * MeterRegistry} 缺失时构造失败。
   */
  @Autowired
  public McpClientManager(
      McpProperties properties,
      ToolFactory toolFactory,
      ObjectProvider<MeterRegistry> meterRegistryProvider) {
    this.properties = properties;
    this.toolFactory = toolFactory;
    this.meterRegistry = meterRegistryProvider.getIfAvailable();
  }

  /** 供测试用的简化构造器：直接传入 MeterRegistry（可为 null）。包内可见，避免被 Spring 当成候选构造器。 */
  McpClientManager(McpProperties properties, ToolFactory toolFactory, MeterRegistry meterRegistry) {
    this.properties = properties;
    this.toolFactory = toolFactory;
    this.meterRegistry = meterRegistry;
  }

  /** 供测试用的简化构造器（无 Spring 容器、无埋点）。包内可见，避免被 Spring 当成候选构造器。 */
  McpClientManager(McpProperties properties, ToolFactory toolFactory) {
    this(properties, toolFactory, (MeterRegistry) null);
  }

  /** 启动时自动连接所有启用的 MCP server */
  @PostConstruct
  public void init() {
    log.info("🔌 开始连接 MCP servers: {}", properties.getMcpServers().keySet());
    properties.getMcpServers().forEach(this::connect);
  }

  /** 应用关闭时清理所有连接 */
  @PreDestroy
  public void shutdown() {
    log.info("🔌 关闭所有 MCP 连接...");
    clients.forEach(
        (name, c) -> {
          try {
            c.close();
          } catch (Exception ignored) {
          }
        });
    clients.clear();
    transports.clear();
    serverTools.clear();
    fullToRemoteName.clear();
    toolSchemas.clear();
  }

  // ==================== 公开方法（供 Admin / 测试用） ====================

  /** 重新连接并注册指定 server（先断开旧连接） */
  public synchronized void reload(String serverName) {
    McpProperties.McpServerConfig cfg = properties.getMcpServers().get(serverName);
    if (cfg == null) {
      throw new IllegalArgumentException("未配置的 MCP server: " + serverName);
    }
    disconnect(serverName);
    if (cfg.isEnabled()) {
      connect(serverName, cfg);
    } else {
      log.info("⏭ MCP server [{}] 未启用，跳过 reload", serverName);
    }
  }

  /** 全部重连 */
  public synchronized void reloadAll() {
    properties.getMcpServers().keySet().forEach(this::reload);
  }

  /** 断开指定 server，移除其所有工具 */
  public synchronized void disconnect(String serverName) {
    McpSyncClient old = clients.remove(serverName);
    transports.remove(serverName);
    if (old != null) {
      try {
        old.close();
      } catch (Exception ignored) {
      }
    }
    Set<String> tools = serverTools.remove(serverName);
    toolSchemas.remove(serverName);
    if (tools != null) {
      tools.forEach(
          name -> {
            toolFactory.remove(name);
            fullToRemoteName.remove(name);
          });
    }
    log.info("🔌 已断开 MCP [{}]，注销工具 {} 个", serverName, tools == null ? 0 : tools.size());
  }

  /** 当前已连接的 server 名列表 */
  public Set<String> activeServers() {
    return Collections.unmodifiableSet(clients.keySet());
  }

  /** 指定 server 已注册的工具名列表（含 serverName__ 前缀） */
  public Set<String> toolsOf(String serverName) {
    return Collections.unmodifiableSet(serverTools.getOrDefault(serverName, Set.of()));
  }

  /**
   * 当前已注册到 {@link ToolFactory} 的全部 MCP 工具名（含 {@code serverName__} 前缀）。
   *
   * <p>「工具管理」页展示的是本地函数工厂里手写的工具；MCP 远端工具已在「MCP 管理」页独立管理， 因此该列表供 {@code GET /api/tools} 过滤掉 MCP
   * 工具，避免同一批能力在两个页面重复出现。
   *
   * @return 所有 server 已注册 MCP 工具的全名集合；未连接任何 server 时为空集合
   */
  public Set<String> allRegisteredToolNames() {
    Set<String> fullNames = new LinkedHashSet<>();
    serverTools.values().forEach(fullNames::addAll);
    return Collections.unmodifiableSet(fullNames);
  }

  /** 指定 server 的工具 inputSchema（key 为远端真实工具名，不含前缀），供管理端生成入参示例。 */
  public Map<String, Map<String, Object>> toolSchemasOf(String serverName) {
    return Collections.unmodifiableMap(toolSchemas.getOrDefault(serverName, Map.of()));
  }

  /** 指定 server 远端真实工具名集合（不含 {@code serverName__} 前缀）， 供管理端「函数调试」做白名单校验，防止调用未在该 server 上声明的工具。 */
  public Set<String> remoteToolNamesOf(String serverName) {
    Set<String> remote = new LinkedHashSet<>();
    for (String fullName : serverTools.getOrDefault(serverName, Set.of())) {
      String mapped = fullToRemoteName.get(fullName);
      remote.add(mapped != null ? mapped : fullName);
    }
    return Collections.unmodifiableSet(remote);
  }

  /**
   * 直接调用指定 server 的 MCP 工具（管理端「函数调试」用）。
   *
   * <p>与 Agent 侧的 {@link #invokeRemote} 相比，本方法：
   *
   * <ul>
   *   <li>不做工具注册表查询，因此不受 ToolFactory 生命周期影响；
   *   <li>工具名必须是 MCP 协议里的远端名（不带 serverName 前缀）；
   *   <li>超时取该 server 配置里的 {@code requestTimeoutMs}（建连时已按此值配置 MCP 客户端），
   *       调用结束后再按配置耗时做一次超时判定，保证返回给调用方的语义一致。
   * </ul>
   *
   * @param serverName MCP server 名
   * @param toolName 远端真实工具名
   * @param arguments 工具入参（JSON 对象反序列化后的 Map），可为 null 表示无参
   * @return 结构化结果（文本内容 + isError 标记），调用失败/超时抛 {@link McpToolCallException}
   */
  public McpToolCallResult callTool(
      String serverName, String toolName, Map<String, Object> arguments) {
    long timeoutMs = effectiveRequestTimeoutMs(serverName);
    McpSyncClient client = clients.get(serverName);
    if (client == null) {
      throw new McpToolCallException(
          McpToolCallException.Reason.NOT_CONNECTED, "MCP server 未连接: " + serverName, null);
    }
    if (!remoteToolNamesOf(serverName).contains(toolName)) {
      throw new McpToolCallException(
          McpToolCallException.Reason.TOOL_NOT_FOUND,
          "工具不存在于 server [" + serverName + "]: " + toolName,
          null);
    }

    long startNanos = System.nanoTime();
    String outcome = "success";
    try {
      McpSchema.CallToolRequest request =
          new McpSchema.CallToolRequest(toolName, arguments == null ? Map.of() : arguments);
      McpSchema.CallToolResult result = client.callTool(request);
      long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
      if (elapsedMs >= timeoutMs) {
        throw new McpToolCallException(
            McpToolCallException.Reason.TIMEOUT, "调用超时（已超过 " + timeoutMs + "ms 配置阈值）", null);
      }
      return new McpToolCallResult(joinContent(result), Boolean.TRUE.equals(result.isError()));
    } catch (Exception e) {
      outcome = isTimeout(e) ? "timeout" : "failure";
      log.warn(
          "⚠ MCP 调试调用失败 server={} tool={} 耗时={}ms 原因={}",
          serverName,
          toolName,
          (System.nanoTime() - startNanos) / 1_000_000L,
          McpSseErrors.rootCauseMessages(e));
      throw new McpToolCallException(
          isTimeout(e) ? McpToolCallException.Reason.TIMEOUT : McpToolCallException.Reason.FAILURE,
          e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(),
          e);
    } finally {
      recordInvokeMetric(serverName, toolName, outcome, System.nanoTime() - startNanos);
    }
  }

  /** 把 MCP 返回的 content 列表拼成纯文本（图片只标注类型，避免把 base64 打进日志/响应）。 */
  private String joinContent(McpSchema.CallToolResult result) {
    if (result == null || result.content() == null || result.content().isEmpty()) {
      return Boolean.TRUE.equals(result == null ? null : result.isError())
          ? "工具返回为空（error）"
          : "工具执行完成，无文本内容";
    }
    StringBuilder sb = new StringBuilder();
    result
        .content()
        .forEach(
            c -> {
              if (c instanceof McpSchema.TextContent tc) {
                sb.append(tc.text());
              } else if (c instanceof McpSchema.ImageContent ic) {
                sb.append("[图片 data=").append(ic.data()).append("]\n");
              } else {
                sb.append(c.toString());
              }
            });
    return sb.toString();
  }

  /** 取该 server 生效的调用超时（毫秒）；未配置或非法时回退到全局 readTimeoutMs。 */
  private long effectiveRequestTimeoutMs(String serverName) {
    McpProperties.McpServerConfig cfg = properties.getMcpServers().get(serverName);
    if (cfg != null && cfg.getRequestTimeoutMs() > 0) {
      return cfg.getRequestTimeoutMs();
    }
    return Math.max(properties.getReadTimeoutMs(), 1000L);
  }

  /** 判断异常链是否为调用超时（SDK 超时异常 message 含 timeout/超时）。 */
  private static boolean isTimeout(Throwable e) {
    for (Throwable t = e; t != null && t != t.getCause(); t = t.getCause()) {
      String msg = t.getMessage();
      if (msg == null) {
        continue;
      }
      String lower = msg.toLowerCase(Locale.ROOT);
      if (lower.contains("timeout") || lower.contains("timed out") || msg.contains("超时")) {
        return true;
      }
    }
    return false;
  }

  // ==================== 私有方法 ====================

  private void connect(String serverName, McpProperties.McpServerConfig cfg) {
    if (!cfg.isEnabled()) {
      log.info("⏭ MCP server [{}] 未启用，跳过", serverName);
      return;
    }
    // 两种传输的必填项不同：缺配置只跳过该 server，不能影响应用启动
    if (cfg.isStdio()) {
      if (cfg.getCommand() == null || cfg.getCommand().isBlank()) {
        log.warn("⚠ MCP server [{}] transport-type=stdio 但未配置 command，跳过启动", serverName);
        return;
      }
    } else if (cfg.getUrl() == null || cfg.getUrl().isBlank()) {
      log.warn("⚠ MCP server [{}] transport-type=http 但未配置 url，跳过启动", serverName);
      return;
    }

    boolean stdio = cfg.isStdio();
    long startNanos = System.nanoTime();
    try {
      // 1. 按传输类型构造传输层（stdio = 本地子进程，http = Streamable HTTP）
      McpClientTransport transport =
          stdio ? createStdioTransport(serverName, cfg) : createHttpTransport(serverName, cfg);

      // 2. 构造同步客户端 + 握手
      McpSyncClient client =
          McpClient.sync(transport)
              .requestTimeout(Duration.ofMillis(cfg.getRequestTimeoutMs()))
              .build();

      // 尝试初始化。HTTP 模式下 POST initialize 完成后 SDK 会异步去开 SSE 通道（失败也不影响使用）；
      // 极端情况下该异常会冒到 initialize() 这里。由于 POST 握手已成功、协议已协商、
      // sessionId 已分配，fuyao 又不需要 SSE（一次性 POST/响应足够），
      // 这里把 405 / 非法 SSE 异常归为可忽略：只打一行日志，继续使用 session。
      // stdio 模式不存在 SSE 问题，初始化失败一律按真错误处理。
      try {
        client.initialize();
      } catch (Exception initEx) {
        if (!stdio && McpSseErrors.isIgnorable(initEx)) {
          log.info(
              "⏭ MCP [{}] initialize 阶段开 SSE 通道失败（服务端不支持 SSE），已跳过，" + "POST 握手已完成、可正常调用工具: {}",
              serverName,
              McpSseErrors.summary(initEx));
        } else {
          throw initEx; // 其他真正的错误往上抛
        }
      }
      clients.put(serverName, client);

      // 3. 拉远端工具列表，注册到 ToolFactory
      List<McpSchema.Tool> remoteTools = client.listTools().tools();
      Set<String> registered = new HashSet<>();
      Map<String, Map<String, Object>> schemas = new LinkedHashMap<>();
      for (McpSchema.Tool remoteTool : remoteTools) {
        String fullName = serverName + "__" + remoteTool.name();
        registerRemoteTool(serverName, cfg, remoteTool, fullName);
        registered.add(fullName);
        @SuppressWarnings("unchecked")
        Map<String, Object> schema =
            objectMapper.convertValue(
                remoteTool.inputSchema(), new TypeReference<Map<String, Object>>() {});
        schemas.put(remoteTool.name(), schema);
      }
      serverTools.put(serverName, registered);
      toolSchemas.put(serverName, schemas);

      long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
      // ===== 埋点：连接成功 =====
      recordConnectMetric(serverName, "success", elapsedMs, remoteTools.size());
      log.info(
          "✅ MCP [{}] 连接成功（{} 传输，{} 个工具已注册，耗时 {}ms）: {}",
          serverName,
          cfg.isStdio() ? "stdio" : "http",
          remoteTools.size(),
          elapsedMs,
          remoteTools.stream().map(McpSchema.Tool::name).toList());
    } catch (Exception e) {
      long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
      recordConnectMetric(serverName, "failure", elapsedMs, 0);
      if (!stdio && McpSseErrors.isIgnorable(e)) {
        // 服务端不支持 SSE（405 / 非法 SSE 帧）：只输出一行日志，不打堆栈
        log.warn(
            "❌ MCP [{}] 连接未完成（服务端 SSE 不可用，耗时 {}ms），已跳过: {}",
            serverName,
            elapsedMs,
            McpSseErrors.rootCauseMessages(e));
      } else {
        log.error("❌ MCP [{}] 连接失败: {}", serverName, e.getMessage(), e);
      }
      // 连接失败时清掉可能已创建的 transport 引用，避免统计污染
      if (!clients.containsKey(serverName)) {
        transports.remove(serverName);
      }
    }
  }

  /**
   * 构造 stdio 传输：把配置的 command / args / env 变成子进程启动参数。
   *
   * <p>SDK 用 {@code ProcessBuilder.environment().putAll()} 叠加环境变量，因此这里只需传差异项； 子进程 stderr
   * 必须消费，否则管道写满会把 MCP server 阻塞住。
   *
   * <p>包内可见，便于单元测试直接断言传输类型。
   */
  McpClientTransport createStdioTransport(String serverName, McpProperties.McpServerConfig cfg) {
    ServerParameters params =
        ServerParameters.builder(cfg.getCommand())
            .args(cfg.getArgs() == null ? List.of() : cfg.getArgs())
            .env(cfg.getEnv() == null ? Map.of() : cfg.getEnv())
            .build();
    StdioClientTransport transport =
        new StdioClientTransport(params, new JacksonMcpJsonMapper(objectMapper));
    transport.setStdErrorHandler(line -> log.warn("MCP [{}] stderr: {}", serverName, line));
    log.info("🧩 MCP [{}] 使用 stdio 传输，命令: {} {}", serverName, cfg.getCommand(), cfg.getArgs());
    return transport;
  }

  /**
   * 构造 Streamable HTTP 传输 + SSE 容错包装。
   *
   * <p>关键调优点 a/b/c 在 builder，d 是再包一层传输装饰器：
   *
   * <ul>
   *   <li>a) {@code .endpoint(cfg.getUrl())} —— SDK builder 默认 endpoint = "/mcp"， 与 baseUri =
   *       "https://fuyao.aicubes.cn/mcp/a-share" 用 URI.resolve() 拼接后会变成
   *       "https://fuyao.aicubes.cn/mcp"（子路径 /a-share 被丢掉）， reconnect 阶段 GET /mcp 会被 CDN 301
   *       重定向到文档站首页 &lt;html&gt;， SSE 解析器拿到 &lt;html&gt; 当非法响应抛 "Invalid SSE response. Status code:
   *       301"。 把 endpoint 设为与 baseUri 完全相同的绝对 URL 后， resolveUri 会原样返回（Utils.isUnderBaseUri
   *       校验通过），POST/GET 都打到 /mcp/&lt;server&gt;。
   *   <li>b) {@code .openConnectionOnStartup(false)} —— 不主动 GET SSE 长连接， fuyao 服务端不接受 SSE，GET 会被返回
   *       405 + JSON 错误。 关掉后 SDK 只在服务端明确说要用 SSE 时才升级通道。
   *   <li>c) {@code .supportedProtocolVersions(...)} —— 注意 SDK 取 list 的【最后一个】元素 作为 initialize
   *       里上报的协议版本 （LifecycleInitializer#doInitialize）， fuyao 当前回的是 2024-11-05，保持原有顺序不变。
   *   <li>d) 包一层 {@link SseTolerantTransport} —— fuyao 不支持 SSE 长连接，SDK 在拿到 Mcp-Session-Id 后会自己发一个
   *       GET 去开 SSE 通道，服务端返回 405 + JSON， SDK 会把它当非法 SSE 帧，并通过内部异常回调打出 "WARN Handling exception" +
   *       几十行 reactor 堆栈。 包装后：这类 405 / 非法 SSE 响应只打一行日志然后跳过，其他异常照旧交给 SDK。
   * </ul>
   *
   * <p>包内可见，便于单元测试直接断言传输类型。
   */
  McpClientTransport createHttpTransport(String serverName, McpProperties.McpServerConfig cfg) {
    // 解析鉴权信息（server 级别 > 全局）
    McpProperties.McpAuth auth = properties.getMcp();
    String apiKey =
        (cfg.getApiKey() != null && !cfg.getApiKey().isBlank())
            ? cfg.getApiKey()
            : auth.getApiKey();
    String authHeader =
        (cfg.getAuthHeader() != null && !cfg.getAuthHeader().isBlank())
            ? cfg.getAuthHeader()
            : auth.getAuthHeader();
    String authPrefix = (cfg.getAuthPrefix() != null) ? cfg.getAuthPrefix() : auth.getAuthPrefix();

    HttpClientStreamableHttpTransport httpTransport =
        HttpClientStreamableHttpTransport.builder(cfg.getUrl())
            .endpoint(cfg.getUrl())
            .openConnectionOnStartup(false)
            .supportedProtocolVersions(List.of("2025-06-18", "2025-03-26", "2024-11-05"))
            .customizeRequest(
                req -> {
                  if (apiKey != null && !apiKey.isBlank()) {
                    String value =
                        (authPrefix == null || authPrefix.isBlank())
                            ? apiKey
                            : authPrefix + " " + apiKey;
                    req.header(authHeader, value);
                  }
                })
            .build();

    SseTolerantTransport transport = new SseTolerantTransport(serverName, httpTransport);
    transports.put(serverName, transport);
    return transport;
  }

  /** 指定 server 被跳过的非法 SSE / 405 异常次数（未连接时返回 0） */
  public long sseSkippedCount(String serverName) {
    SseTolerantTransport t = transports.get(serverName);
    return t == null ? 0 : t.skippedCount();
  }

  private void registerRemoteTool(
      String serverName,
      McpProperties.McpServerConfig cfg,
      McpSchema.Tool remoteTool,
      String fullName) {
    fullToRemoteName.put(fullName, remoteTool.name());

    @SuppressWarnings("unchecked")
    Map<String, Object> schema =
        objectMapper.convertValue(
            remoteTool.inputSchema(), new TypeReference<Map<String, Object>>() {});

    ToolDefinition def =
        ToolDefinition.builder(fullName, remoteTool.description())
            .schema(schema)
            .allowedAgents(cfg.getAllowedAgents())
            .executor(ToolExecutor.BACKEND)
            .sync(false)
            .handler(argsJson -> invokeRemote(serverName, remoteTool.name(), argsJson))
            .build();

    toolFactory.register(def);
  }

  /** 实际转发到 MCP {@code tools/call}，把响应 Content 列表拼接成纯文本。 */
  private String invokeRemote(String serverName, String remoteToolName, String argsJson)
      throws Exception {
    McpSyncClient client = clients.get(serverName);
    if (client == null) {
      throw new IllegalStateException("MCP 未连接: " + serverName);
    }

    Map<String, Object> args =
        (argsJson == null || argsJson.isBlank())
            ? Map.of()
            : objectMapper.readValue(argsJson, new TypeReference<Map<String, Object>>() {});

    long startNanos = System.nanoTime();
    String outcome = "success";
    try {
      McpSchema.CallToolRequest req = new McpSchema.CallToolRequest(remoteToolName, args);
      McpSchema.CallToolResult res = client.callTool(req);

      if (res.content() == null || res.content().isEmpty()) {
        return res.isError() == Boolean.TRUE ? "工具返回为空（error）" : "工具执行完成，无文本内容";
      }
      StringBuilder sb = new StringBuilder();
      res.content()
          .forEach(
              c -> {
                if (c instanceof McpSchema.TextContent tc) {
                  sb.append(tc.text());
                } else if (c instanceof McpSchema.ImageContent ic) {
                  sb.append("[图片 data=").append(ic.data()).append("]\n");
                } else {
                  sb.append(c.toString());
                }
              });
      String text = sb.toString();
      if (res.isError() == Boolean.TRUE) {
        outcome = "tool_error";
        throw new RuntimeException("MCP 工具返回错误: " + text);
      }
      return text;
    } catch (Exception e) {
      if ("success".equals(outcome)) {
        outcome = "failure";
      }
      throw e;
    } finally {
      long elapsedNanos = System.nanoTime() - startNanos;
      recordInvokeMetric(serverName, remoteToolName, outcome, elapsedNanos);
    }
  }

  // ==================== 埋点 ====================

  private void recordConnectMetric(
      String serverName, String result, long elapsedMs, int toolCount) {
    if (meterRegistry == null) return;
    Tags tags = Tags.of("server", serverName, "result", result);
    meterRegistry.counter("mcp.server.connect.count", tags).increment();
    meterRegistry.timer("mcp.server.connect.duration", tags).record(Duration.ofMillis(elapsedMs));
    meterRegistry.gauge(
        "mcp.server.tools",
        Tags.of("server", serverName),
        clients.get(serverName),
        c -> c == null ? 0 : serverTools.getOrDefault(serverName, Set.of()).size());
  }

  private void recordInvokeMetric(
      String serverName, String toolName, String outcome, long elapsedNanos) {
    if (meterRegistry == null) return;
    Tags tags = Tags.of("server", serverName, "tool", toolName, "outcome", outcome);
    meterRegistry.counter("mcp.tool.call.count", tags).increment();
    meterRegistry.timer("mcp.tool.call.duration", tags).record(elapsedNanos, TimeUnit.NANOSECONDS);
  }
}
