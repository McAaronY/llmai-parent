package com.yangyun.llmai.ai.mcp;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolFactory;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * MCP ClientManager 基础测试。
 *
 * <p>真实连通性测试需要在环境变量 {@code FUYAO_API_KEY} 存在时才执行， 默认跑的是异常路径（坏 URL 不应污染 Spring 启动）。
 */
class McpClientManagerTest {

  private final ObjectMapper om = new ObjectMapper();

  @Test
  void should_not_throw_when_init_with_empty_config() {
    // 空配置：不应抛异常，只是没连接任何 server
    ToolFactory tf = new ToolFactory(om);
    McpProperties props = new McpProperties();
    assertDoesNotThrow(
        () -> {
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

    IllegalArgumentException ex =
        assertThrows(IllegalArgumentException.class, () -> mgr.reload("not-configured"));
    assertTrue(ex.getMessage().contains("未配置"));
  }

  @Test
  void stdio_server_without_command_should_be_skipped() {
    ToolFactory tf = new ToolFactory(om);
    McpProperties props = new McpProperties();

    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setTransportType(McpProperties.TRANSPORT_STDIO);
    // 故意不配 command：只跳过该 server，不影响应用启动
    props.getMcpServers().put("local-no-command", cfg);

    McpClientManager mgr = new McpClientManager(props, tf);
    assertDoesNotThrow(mgr::init);
    assertTrue(mgr.activeServers().isEmpty(), "缺 command 的 stdio server 不应被启动");
    mgr.shutdown();
  }

  @Test
  void stdio_transport_should_be_created_from_command_and_args() {
    ToolFactory tf = new ToolFactory(om);
    McpProperties props = new McpProperties();
    McpClientManager mgr = new McpClientManager(props, tf);

    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setTransportType(McpProperties.TRANSPORT_STDIO);
    cfg.setCommand("npx");
    cfg.setArgs(List.of("-y", "@modelcontextprotocol/server-filesystem", "/tmp"));

    McpClientTransport transport = mgr.createStdioTransport("local-filesystem", cfg);
    assertInstanceOf(StdioClientTransport.class, transport, "stdio 配置应创建 StdioClientTransport");
    // 仅创建 transport，不拉起子进程，所以这里直接关闭即可
    assertDoesNotThrow(transport::close);
  }

  @Test
  void http_transport_should_be_created_by_default() {
    ToolFactory tf = new ToolFactory(om);
    McpProperties props = new McpProperties();
    McpClientManager mgr = new McpClientManager(props, tf);

    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setUrl("https://fuyao.aicubes.cn/mcp/a-share");

    McpClientTransport transport = mgr.createHttpTransport("fuyao-a-share", cfg);
    assertInstanceOf(SseTolerantTransport.class, transport, "未指定 transport-type 时应走 HTTP 传输");
    assertFalse(cfg.isStdio());
    assertDoesNotThrow(transport::close);
  }

  /**
   * 真实 stdio 联通测试：需 {@code SHOTCUT_MCP_E2E=1} 且本机已装 uvx + shotcut-mcp 时才执行。
   *
   * <p>验证连接器能把 uvx 拉起来、完成 MCP 握手并拿到工具列表。
   */
  @Test
  @EnabledIfEnvironmentVariable(named = "SHOTCUT_MCP_E2E", matches = "1")
  void real_stdio_connect_to_shotcut() {
    ToolFactory tf = new ToolFactory(om);
    McpProperties props = new McpProperties();

    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setTransportType(McpProperties.TRANSPORT_STDIO);
    cfg.setCommand("/usr/local/bin/uvx");
    cfg.setArgs(List.of("--with", "cryptography<50", "shotcut-mcp"));
    cfg.setRequestTimeoutMs(120000);
    props.getMcpServers().put("shotcut", cfg);

    McpClientManager mgr = new McpClientManager(props, tf);
    try {
      mgr.init();
      assertTrue(mgr.activeServers().contains("shotcut"), "shotcut 应该已通过 stdio 连上");
      assertFalse(mgr.toolsOf("shotcut").isEmpty(), "至少应注册一个工具");
      System.out.println("✅ 已注册 shotcut 工具: " + mgr.toolsOf("shotcut"));
    } finally {
      mgr.shutdown();
    }
  }

  /** 真实连通性测试：需设置 FUYAO_API_KEY 环境变量才会执行。 跳过时（默认）也算通过 —— CI 环境通常没有 key。 */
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

    assertTrue(mgr.activeServers().contains("fuyao-a-share"), "fuyao-a-share 应该已连接");
    assertFalse(mgr.toolsOf("fuyao-a-share").isEmpty(), "至少应注册一个工具");
    System.out.println("✅ 已注册 fuyao-a-share 工具: " + mgr.toolsOf("fuyao-a-share"));

    mgr.shutdown();
  }
}
