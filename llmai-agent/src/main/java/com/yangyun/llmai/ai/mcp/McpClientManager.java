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
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 统一管理所有 MCP Server。
 *
 * <p>使用 {@link HttpClientStreamableHttpTransport}（对应 MCP Streamable HTTP
 *    传输，协议版本 {@code 2025-06-18}）。</p>
 *
 * <p>3 个关键调优（详见 {@link #connect} 第 2 步）：</p>
 * <ul>
 *   <li><b>endpoint(baseUri)</b>：SDK 默认 endpoint="/mcp"，拼接后会丢掉 URL 里的子路径，
 *       导致 reconnect 阶段 GET 到错误的 301 重定向页面。把 endpoint 设成与 baseUri
 *       完全相同的绝对 URL 后，resolveUri 会原样返回，POST/GET 都打到完整子路径。</li>
 *   <li><b>openConnectionOnStartup(false)</b>：fuyao 服务端不接受 SSE 长连接，
 *       主动 GET 会被返回 405 + JSON 错误。关掉后只在明确需要时升级。</li>
 *   <li><b>supportedProtocolVersions(...)</b>：优先用 2025-06-18 协商，避免回退旧版。</li>
 * </ul>
 *
 * <ul>
 *   <li>启动时遍历 {@code llm.mcp-servers}，对每个启用的 server 建立同步连接并握手</li>
 *   <li>读取远端 {@code tools/list}，把每个工具按 {@code serverName__toolName} 命名注册到 {@link ToolFactory}</li>
 *   <li>工具执行时透传到 MCP server 的 {@code tools/call}，结果拼接文本内容返回</li>
 *   <li>支持热重启：{@link #reload(String)} / {@link #reloadAll()}</li>
 * </ul>
 */
@Slf4j
@Component
public class McpClientManager {

    private final McpProperties properties;
    private final ToolFactory toolFactory;
    private final ObjectMapper objectMapper = new ObjectMapper();
    /**
     * MeterRegistry 使用 ObjectProvider 注入，避免测试环境无 Spring 容器时报错
     * （生产环境 Spring Boot Actuator 自动装配 SimpleMeterRegistry）。
     */
    private final MeterRegistry meterRegistry;

    /** serverName -> 已连接客户端 */
    private final Map<String, McpSyncClient> clients = new ConcurrentHashMap<>();
    /** 注册到 ToolFactory 的工具名（serverName__toolName）集合，用于反注册 */
    private final Map<String, Set<String>> serverTools = new ConcurrentHashMap<>();
    /** 工具名 -> 远端真实工具名（去掉 serverName 前缀） */
    private final Map<String, String> fullToRemoteName = new ConcurrentHashMap<>();

    /**
     * Spring 主构造器。
     *
     * <p>用 {@code @Autowired(required = false)} 配合 {@link ObjectProvider}，
     * 避免测试 / 非 Web 环境下 {@code MeterRegistry} 缺失时构造失败。</p>
     */
    @Autowired
    public McpClientManager(McpProperties properties,
                            ToolFactory toolFactory,
                            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.properties = properties;
        this.toolFactory = toolFactory;
        this.meterRegistry = meterRegistryProvider.getIfAvailable();
    }

    /** 供测试用的简化构造器：直接传入 MeterRegistry（可为 null）。包内可见，避免被 Spring 当成候选构造器。 */
    McpClientManager(McpProperties properties,
                     ToolFactory toolFactory,
                     MeterRegistry meterRegistry) {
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
        clients.forEach((name, c) -> {
            try {
                c.close();
            } catch (Exception ignored) {
            }
        });
        clients.clear();
        serverTools.clear();
        fullToRemoteName.clear();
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

    /**
     * 判断 initialize 抛出的异常是否"可忽略"——即只是 SSE reconnect 通道失败，
     * 而非真正的协议握手失败。
     *
     * <p>fuyao 服务端典型表现：POST 响应是 200 + JSON-RPC，但 SDK 内部 trigger 了一个
     *    GET 请求重连 SSE，服务端返回 405 + JSON，第一行 {@code {"id":"..."}}
     *    被 SDK 当作非法 SSE 帧抛出 "Invalid SSE response. Status code: 405 Line: {...}"。</p>
     */
    private static boolean isIgnorableSseReconnectError(Throwable t) {
        Throwable cur = t;
        // 沿 cause 链往下找
        for (int i = 0; i < 8 && cur != null; i++, cur = cur.getCause()) {
            String msg = cur.getMessage();
            if (msg == null) continue;
            // 典型错误特征
            if (msg.contains("Invalid SSE response") || msg.contains("SSE protocol is Unsupported")) {
                return true;
            }
        }
        return false;
    }

    /** 断开指定 server，移除其所有工具 */
    public synchronized void disconnect(String serverName) {
        McpSyncClient old = clients.remove(serverName);
        if (old != null) {
            try {
                old.close();
            } catch (Exception ignored) {
            }
        }
        Set<String> tools = serverTools.remove(serverName);
        if (tools != null) {
            tools.forEach(name -> {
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

    /** 指定 server 已注册的工具名列表（含前缀） */
    public Set<String> toolsOf(String serverName) {
        return Collections.unmodifiableSet(serverTools.getOrDefault(serverName, Set.of()));
    }

    // ==================== 私有方法 ====================

    private void connect(String serverName, McpProperties.McpServerConfig cfg) {
        if (!cfg.isEnabled()) {
            log.info("⏭ MCP server [{}] 未启用，跳过", serverName);
            return;
        }
        if (cfg.getUrl() == null || cfg.getUrl().isBlank()) {
            log.warn("⚠ MCP server [{}] 缺少 url，跳过", serverName);
            return;
        }
        long startNanos = System.nanoTime();
        try {
            // 1. 解析鉴权信息（server 级别 > 全局）
            McpProperties.McpAuth auth = properties.getMcp();
            String apiKey = (cfg.getApiKey() != null && !cfg.getApiKey().isBlank())
                    ? cfg.getApiKey() : auth.getApiKey();
            String authHeader = (cfg.getAuthHeader() != null && !cfg.getAuthHeader().isBlank())
                    ? cfg.getAuthHeader() : auth.getAuthHeader();
            String authPrefix = (cfg.getAuthPrefix() != null)
                    ? cfg.getAuthPrefix() : auth.getAuthPrefix();

            // 2. 构造 Streamable HTTP 传输（协议版本 2025-06-18）。
            //
            //    关键调优点 3 个：
            //    a) .endpoint(cfg.getUrl()) —— SDK builder 默认 endpoint = "/mcp"，
            //       与 baseUri = "https://fuyao.aicubes.cn/mcp/a-share" 用 URI.resolve() 拼接后
            //       会变成 "https://fuyao.aicubes.cn/mcp"（子路径 /a-share 被丢掉），
            //       reconnect 阶段 GET /mcp 会被 CDN 301 重定向到文档站首页 <html>，
            //       SSE 解析器拿到 <html> 当非法响应抛 "Invalid SSE response. Status code: 301"。
            //       把 endpoint 设为与 baseUri 完全相同的绝对 URL 后，
            //       resolveUri 会原样返回（Utils.isUnderBaseUri 校验通过），POST/GET 都打到 /mcp/<server>。
            //    b) .openConnectionOnStartup(false) —— 不主动 GET SSE 长连接，
            //       fuyao 服务端不接受 SSE，GET 会被返回 405 + JSON 错误。
            //       关掉后 SDK 只在服务端明确说要用 SSE 时才升级通道。
            //    c) .supportedProtocolVersions(...) —— 优先协商 2025-06-18（fuyao 支持），
            //       避免回退到旧协议握手失败。
            HttpClientStreamableHttpTransport transport =
                    HttpClientStreamableHttpTransport.builder(cfg.getUrl())
                            .endpoint(cfg.getUrl())
                            .openConnectionOnStartup(false)
                            .supportedProtocolVersions(List.of(
                                    "2025-06-18",
                                    "2025-03-26",
                                    "2024-11-05"))
                            .customizeRequest(req -> {
                                if (apiKey != null && !apiKey.isBlank()) {
                                    String value = (authPrefix == null || authPrefix.isBlank())
                                            ? apiKey
                                            : authPrefix + " " + apiKey;
                                    req.header(authHeader, value);
                                }
                            })
                            .build();

            // 3. 构造同步客户端 + 握手
            McpSyncClient client = McpClient.sync(transport)
                    .requestTimeout(Duration.ofMillis(cfg.getRequestTimeoutMs()))
                    .build();

            // 尝试初始化。fuyao 服务端不接受 SSE 长连接，SDK 在拿到
            // Mcp-Session-Id 后会强制 reconnect 发起 GET 请求，服务端返回
            // 405 + JSON {"error":"SSE protocol is Unsupported"}，SDK 的
            // SseLineSubscriber 会把它当作非法 SSE 响应抛出，导致 initialize() 失败。
            //
            // 但实际上 POST initialize 已经成功、协议已协商、sessionId 已分配，
            // 只差一个 GET SSE 通道。fuyao 并不真的需要 SSE（一次性 POST/响应足够），
            // 所以这里吞掉 reconnect 引起的 "Invalid SSE response. Status code: 405" 错误，
            // 让 session 继续使用 listTools/callTool。
            try {
                client.initialize();
            } catch (Exception initEx) {
                if (isIgnorableSseReconnectError(initEx)) {
                    log.warn("⚠ MCP [{}] initialize 阶段 SSE reconnect 失败（fuyao 不支持 SSE 通道），" +
                            "但 POST 握手已完成、协议已协商，继续使用 session", serverName);
                } else {
                    throw initEx; // 其他真正的错误往上抛
                }
            }
            clients.put(serverName, client);

            // 4. 拉远端工具列表，注册到 ToolFactory
            List<McpSchema.Tool> remoteTools = client.listTools().tools();
            Set<String> registered = new HashSet<>();
            for (McpSchema.Tool remoteTool : remoteTools) {
                String fullName = serverName + "__" + remoteTool.name();
                registerRemoteTool(serverName, cfg, remoteTool, fullName);
                registered.add(fullName);
            }
            serverTools.put(serverName, registered);

            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            // ===== 埋点：连接成功 =====
            recordConnectMetric(serverName, "success", elapsedMs, remoteTools.size());
            log.info("✅ MCP [{}] 连接成功（{} 个工具已注册，耗时 {}ms）: {}",
                    serverName, remoteTools.size(), elapsedMs,
                    remoteTools.stream().map(McpSchema.Tool::name).toList());
        } catch (Exception e) {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            recordConnectMetric(serverName, "failure", elapsedMs, 0);
            log.error("❌ MCP [{}] 连接失败: {}", serverName, e.getMessage(), e);
        }
    }

    private void registerRemoteTool(String serverName,
                                    McpProperties.McpServerConfig cfg,
                                    McpSchema.Tool remoteTool,
                                    String fullName) {
        fullToRemoteName.put(fullName, remoteTool.name());

        @SuppressWarnings("unchecked")
        Map<String, Object> schema = objectMapper.convertValue(
                remoteTool.inputSchema(),
                new TypeReference<Map<String, Object>>() {});

        ToolDefinition def = ToolDefinition.builder(fullName, remoteTool.description())
                .schema(schema)
                .allowedAgents(cfg.getAllowedAgents())
                .executor(ToolExecutor.BACKEND)
                .sync(false)
                .handler(argsJson -> invokeRemote(serverName, remoteTool.name(), argsJson))
                .build();

        toolFactory.register(def);
    }

    /**
     * 实际转发到 MCP {@code tools/call}，把响应 Content 列表拼接成纯文本。
     */
    private String invokeRemote(String serverName, String remoteToolName, String argsJson)
            throws Exception {
        McpSyncClient client = clients.get(serverName);
        if (client == null) {
            throw new IllegalStateException("MCP 未连接: " + serverName);
        }

        Map<String, Object> args = (argsJson == null || argsJson.isBlank())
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
            res.content().forEach(c -> {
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

    private void recordConnectMetric(String serverName, String result, long elapsedMs, int toolCount) {
        if (meterRegistry == null) return;
        Tags tags = Tags.of("server", serverName, "result", result);
        meterRegistry.counter("mcp.server.connect.count", tags).increment();
        meterRegistry.timer("mcp.server.connect.duration", tags)
                .record(Duration.ofMillis(elapsedMs));
        meterRegistry.gauge("mcp.server.tools",
                Tags.of("server", serverName),
                clients.get(serverName),
                c -> c == null ? 0 : serverTools.getOrDefault(serverName, Set.of()).size());
    }

    private void recordInvokeMetric(String serverName, String toolName, String outcome, long elapsedNanos) {
        if (meterRegistry == null) return;
        Tags tags = Tags.of("server", serverName, "tool", toolName, "outcome", outcome);
        meterRegistry.counter("mcp.tool.call.count", tags).increment();
        meterRegistry.timer("mcp.tool.call.duration", tags)
                .record(elapsedNanos, TimeUnit.NANOSECONDS);
    }
}
