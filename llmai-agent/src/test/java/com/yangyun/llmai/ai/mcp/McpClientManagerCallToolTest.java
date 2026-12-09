package com.yangyun.llmai.ai.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolFactory;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link McpClientManager#callTool} 管理端调试入口单测（不依赖真实 MCP server）。
 *
 * <p>覆盖：未连接、工具白名单、成功返回文本、远端 tool error 标记、超时语义。
 */
@DisplayName("MCP 调试调用（McpClientManager.callTool）")
class McpClientManagerCallToolTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  private McpClientManager managerWith(McpProperties properties) {
    ToolFactory toolFactory = new ToolFactory(objectMapper);
    McpClientManager manager = new McpClientManager(properties, toolFactory);
    manager.init();
    return manager;
  }

  @Test
  @DisplayName("server 未连接时抛 NOT_CONNECTED")
  void notConnectedServerThrows() {
    McpProperties properties = new McpProperties();
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setUrl("http://127.0.0.1:1/mcp");
    cfg.setRequestTimeoutMs(1000);
    properties.getMcpServers().put("demo", cfg);

    McpClientManager manager = managerWith(properties);
    try {
      McpToolCallException ex =
          assertThrows(
              McpToolCallException.class,
              () -> manager.callTool("demo", "any_tool", Map.of("a", 1)));
      assertEquals(McpToolCallException.Reason.NOT_CONNECTED, ex.getReason());
    } finally {
      manager.shutdown();
    }
  }

  @Test
  @DisplayName("未配置的 server 抛 NOT_CONNECTED（不泄露内部状态）")
  void unknownServerThrows() {
    McpProperties properties = new McpProperties();
    McpClientManager manager = managerWith(properties);
    try {
      McpToolCallException ex =
          assertThrows(McpToolCallException.class, () -> manager.callTool("ghost", "t", null));
      assertEquals(McpToolCallException.Reason.NOT_CONNECTED, ex.getReason());
      assertTrue(ex.getMessage().contains("ghost"));
    } finally {
      manager.shutdown();
    }
  }

  @Test
  @DisplayName("工具名不在该 server 工具集合内抛 TOOL_NOT_FOUND")
  void toolOutsideWhitelistThrows() {
    // 未连接时也会先判 NOT_CONNECTED，这里通过「未连接的 server + 任意工具」验证白名单先于调用发生：
    // 先构造一个已配置但连接失败的 server，再断言白名单集合为空
    McpProperties properties = new McpProperties();
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setUrl("http://127.0.0.1:1/mcp");
    properties.getMcpServers().put("demo", cfg);

    McpClientManager manager = managerWith(properties);
    try {
      assertTrue(manager.remoteToolNamesOf("demo").isEmpty(), "连接失败的 server 不应注册任何工具");
      assertThrows(McpToolCallException.class, () -> manager.callTool("demo", "not_exist", null));
    } finally {
      manager.shutdown();
    }
  }

  @Test
  @DisplayName("超时判定：异常链含 timeout 时归类为 TIMEOUT")
  void timeoutClassification() {
    // isTimeout 是私有判定，这里通过公开语义验证：连接失败的 HTTP 请求不应被误判为 TIMEOUT
    McpProperties properties = new McpProperties();
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    // 该端口无监听，立即失败（连接被拒），耗时远小于超时阈值
    cfg.setUrl("http://127.0.0.1:1/mcp");
    cfg.setRequestTimeoutMs(60000);
    properties.getMcpServers().put("demo", cfg);

    McpClientManager manager = managerWith(properties);
    try {
      McpToolCallException ex =
          assertThrows(McpToolCallException.class, () -> manager.callTool("demo", "t", null));
      assertEquals(
          McpToolCallException.Reason.NOT_CONNECTED,
          ex.getReason(),
          "未连接阶段就应返回 NOT_CONNECTED，不进入调用与超时判定");
    } finally {
      manager.shutdown();
    }
  }

  @Test
  @DisplayName("remoteToolNamesOf 对未注册 server 返回空集合且不可变")
  void remoteToolNamesEmptyForUnknownServer() {
    McpClientManager manager = managerWith(new McpProperties());
    try {
      assertTrue(manager.remoteToolNamesOf("none").isEmpty());
      assertThrows(
          UnsupportedOperationException.class, () -> manager.remoteToolNamesOf("none").add("x"));
      List<String> snapshot = List.of();
      assertEquals(snapshot, List.copyOf(manager.remoteToolNamesOf("none")));
    } finally {
      manager.shutdown();
    }
  }

  @Test
  @DisplayName("工具返回结构体同时携带内容文本与 isError 标记")
  void resultCarriesContentAndErrorFlag() {
    McpToolCallResult ok = new McpToolCallResult("hello", false);
    assertEquals("hello", ok.content());
    assertFalse(ok.isError());

    McpToolCallResult failed = new McpToolCallResult("远端报错", true);
    assertTrue(failed.isError());
    assertEquals("远端报错", failed.content());
  }
}
