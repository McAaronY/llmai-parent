package com.yangyun.llmai.ai.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MCP ClientManager 基础测试。
 *
 * <p>真实连通性测试需要在环境变量 {@code FUYAO_API_KEY} 存在时才执行，
 * 默认跑的是异常路径（坏 URL 不应污染 Spring 启动）。</p>
 */
class McpClientManagerTest {

    private final ObjectMapper om = new ObjectMapper();

    @Test
    void should_not_throw_when_init_with_empty_config() {
        // 空配置：不应抛异常，只是没连接任何 server
        ToolFactory tf = new ToolFactory(om);
        McpProperties props = new McpProperties();
        assertDoesNotThrow(() -> {
            McpClientManager mgr = new McpClientManager(props, tf);
            mgr.init();
            assertTrue(mgr.activeServers().isEmpty());
            mgr.shutdown();
        });
    }

    @Test
    void should_disconnect_unknown_server_safely() {
        ToolFactory tf = new ToolFactory(om);
        McpProperties props = new McpProperties();
        McpClientManager mgr = new McpClientManager(props, tf);
        mgr.init();

        // 未知 server 不应抛
        assertDoesNotThrow(() -> mgr.disconnect("never-existed"));
        mgr.shutdown();
    }

    @Test
    void reload_unknown_server_should_throw() {
        ToolFactory tf = new ToolFactory(om);
        McpProperties props = new McpProperties();
        McpClientManager mgr = new McpClientManager(props, tf);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> mgr.reload("not-configured"));
        assertTrue(ex.getMessage().contains("未配置"));
    }

    /**
     * 真实连通性测试：需设置 FUYAO_API_KEY 环境变量才会执行。
     * 跳过时（默认）也算通过 —— CI 环境通常没有 key。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "FUYAO_API_KEY", matches = ".+")
    void real_connect_to_fuyao_a_share() {
        ToolFactory tf = new ToolFactory(om);
        McpProperties props = new McpProperties();
        props.getMcp().setApiKey(System.getenv("FUYAO_API_KEY"));
        props.getMcp().setAuthHeader("X-api-key");
        props.getMcp().setAuthPrefix("");

        McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
        cfg.setUrl("https://fuyao.aicubes.cn/mcp/a-share");
        cfg.setRequestTimeoutMs(15000);
        props.getMcpServers().put("fuyao-a-share", cfg);

        McpClientManager mgr = new McpClientManager(props, tf);
        mgr.init();

        assertTrue(mgr.activeServers().contains("fuyao-a-share"),
                "fuyao-a-share 应该已连接");
        assertFalse(mgr.toolsOf("fuyao-a-share").isEmpty(),
                "至少应注册一个工具");
        System.out.println("✅ 已注册 fuyao-a-share 工具: " + mgr.toolsOf("fuyao-a-share"));

        mgr.shutdown();
    }
}
