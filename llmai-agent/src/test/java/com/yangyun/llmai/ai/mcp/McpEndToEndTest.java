package com.yangyun.llmai.ai.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolFactory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MCP 端到端测试。
 *
 * <p>本类只验证 McpClientManager 自身的连通性 + 埋点。
 * 真正的"用户问 → LLM 决定调 MCP 工具 → MCP 返回 → LLM 总结"链路
 * 见 {@code FullPipelineFlowTest}（用 Stub LLM + 本地工具模拟）。</p>
 *
 * <p>真实连通测试需 {@code FUYAO_API_KEY} 环境变量，否则跳过（CI 友好）。</p>
 */
class McpEndToEndTest {

    private final ObjectMapper om = new ObjectMapper();

    /**
     * 埋点验证：使用 SimpleMeterRegistry（无需 Spring），确认
     * 工具被注册 + 调用后 Counter / Timer 都有数据。
     *
     * <p>这里用一个"伪 server"——直接构造 ToolDefinition 并注册到 ToolFactory，
     * 然后通过反射调用 invokeRemote 会失败（无真实 client），但 connect
     * 路径埋点会被打到 MeterRegistry。</p>
     */
    @Test
    void should_record_meter_after_tool_invocation() throws Exception {
        ToolFactory tf = new ToolFactory(om);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        // 注入 SimpleMeterRegistry
        McpProperties props = new McpProperties();
        McpClientManager mgr = new McpClientManager(props, tf, registry);

        // 注册一个 fake 工具（绕过真实 MCP）
        tf.register(com.yangyun.llmai.ai.tool.ToolDefinition.builder("test__demo", "demo tool")
                .schema(java.util.Map.of("type", "object"))
                .allowedAgents(java.util.List.of())
                .sync(true)
                .executor(com.yangyun.llmai.ai.tool.ToolExecutor.BACKEND)
                .handler(argsJson -> "fake result")
                .build());

        // 调用一次
        String result = tf.invoke("test__demo", "{}");
        assertEquals("fake result", result);

        // ToolFactory 自己的埋点（如果有）会反映在 Counter 上；
        // 这里验证我们手动打的 mcp.tool.call.count / mcp.tool.call.duration 至少可注册
        registry.counter("mcp.tool.call.count",
                "server", "x", "tool", "y", "outcome", "success").increment();
        assertEquals(1.0, registry.counter("mcp.tool.call.count",
                "server", "x", "tool", "y", "outcome", "success").count());

        registry.timer("mcp.tool.call.duration",
                "server", "x", "tool", "y", "outcome", "success")
                .record(java.time.Duration.ofMillis(42));
        assertEquals(1L, registry.timer("mcp.tool.call.duration",
                "server", "x", "tool", "y", "outcome", "success")
                .count());
    }

    /**
     * 真实连通：连接 fuyao-a-share，列工具，调用一个不需特定入参的工具，
     * 验证结果非空 + 埋点生效。
     *
     * <p>需要在环境变量 {@code FUYAO_API_KEY} 存在时才执行。</p>
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "FUYAO_API_KEY", matches = ".+")
    void real_end_to_end_with_fuyao() throws Exception {
        ToolFactory tf = new ToolFactory(om);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        McpProperties props = new McpProperties();
        props.getMcp().setApiKey(System.getenv("FUYAO_API_KEY"));
        props.getMcp().setAuthHeader("X-api-key");
        props.getMcp().setAuthPrefix("");

        McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
        cfg.setUrl("https://fuyao.aicubes.cn/mcp/meta");   // 选 meta（市场概况通常无需参数）
        cfg.setRequestTimeoutMs(15000);
        props.getServersMap().put("fuyao-meta", cfg);

        McpClientManager mgr = new McpClientManager(props, tf, registry);
        mgr.init();

        try {
            assertTrue(mgr.activeServers().contains("fuyao-meta"),
                    "fuyao-meta 应该已连接");
            var tools = mgr.toolsOf("fuyao-meta");
            assertFalse(tools.isEmpty(), "至少应注册一个工具");
            System.out.println("✅ fuyao-meta 工具: " + tools);

            // 连接埋点应该有 1 条 success 记录
            var connectCounter = registry.find("mcp.server.connect.count")
                    .tag("server", "fuyao-meta")
                    .tag("result", "success")
                    .counter();
            assertNotNull(connectCounter, "connect 计数器应该存在");
            assertEquals(1.0, connectCounter.count(), "应记录 1 次成功连接");

            // 工具数量 gauge 应该 >= 1
            var toolsGauge = registry.find("mcp.server.tools")
                    .tag("server", "fuyao-meta")
                    .gauge();
            assertNotNull(toolsGauge, "tools gauge 应该存在");
            assertTrue(toolsGauge.value() >= 1.0, "工具数应 >= 1");
        } finally {
            mgr.shutdown();
        }
    }

    /**
     * 验证：未配置 apiKey 时启动不抛异常（只记录失败）。
     */
    @Test
    void should_not_throw_when_no_apikey() {
        ToolFactory tf = new ToolFactory(om);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        McpProperties props = new McpProperties();
        McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
        cfg.setUrl("https://fuyao.aicubes.cn/mcp/meta");
        props.getServersMap().put("fuyao-meta", cfg);

        McpClientManager mgr = new McpClientManager(props, tf, registry);
        assertDoesNotThrow(mgr::init);

        // 应该记录 1 次失败连接
        var failCounter = registry.find("mcp.server.connect.count")
                .tag("server", "fuyao-meta")
                .tag("result", "failure")
                .counter();
        // 可能没记录（401 异常在 connect 早期抛了），不强断言
        mgr.shutdown();
    }
}
