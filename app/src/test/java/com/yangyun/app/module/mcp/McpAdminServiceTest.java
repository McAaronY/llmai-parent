package com.yangyun.app.module.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.yangyun.llmai.ai.mcp.McpClientManager;
import com.yangyun.llmai.ai.mcp.McpProperties;
import com.yangyun.llmai.ai.mcp.McpToolCallException;
import com.yangyun.llmai.ai.mcp.McpToolCallResult;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Result;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** MCP 管理服务单测：工具白名单校验、调试调用成功/失败码、保存/删除对配置与连接的影响。 */
@DisplayName("MCP 管理服务")
class McpAdminServiceTest {

  private McpProperties properties;
  private McpClientManager manager;
  private McpServerConfigStore store;
  private McpAdminService service;

  /** 内存配置表，模拟 Store 的持久化结果。 */
  private final Map<String, McpProperties.McpServerConfig> configs = new LinkedHashMap<>();

  @BeforeEach
  void setUp() {
    properties = new McpProperties();
    manager = mock(McpClientManager.class);
    // 直接 mock Store：以内存 Map 模拟数据库 CRUD，避免无 MyBatis 环境里 lambda wrapper 的缓存依赖
    store = mock(McpServerConfigStore.class);
    when(store.load()).thenAnswer(inv -> Map.copyOf(configs));
    doAnswer(
            inv -> {
              configs.put(inv.getArgument(0), inv.getArgument(1));
              return null;
            })
        .when(store)
        .put(anyString(), any());
    doAnswer(
            inv -> {
              configs.remove(inv.getArgument(0));
              return null;
            })
        .when(store)
        .remove(anyString());
    when(store.names()).thenAnswer(inv -> Set.copyOf(configs.keySet()));

    service = new McpAdminService(properties, store, manager);
  }

  private McpServerDtos.McpServerSaveRequest httpSave(String name, String url) {
    return new McpServerDtos.McpServerSaveRequest(
        name, true, "http", url, null, null, null, null, "X-api-key", "", List.of(), 30000, 10000);
  }

  @Test
  @DisplayName("保存配置：写入数据库、进入运行时配置并重连")
  void savePersistsAndReloads() {
    service.save(httpSave("demo", "https://example.com/mcp"));

    assertTrue(properties.getMcpServers().containsKey("demo"), "运行时配置应包含新 server");
    verify(store).put(eq("demo"), any());
    verify(manager).reload("demo");
  }

  @Test
  @DisplayName("删除配置：先断开连接，再从数据库与运行时配置移除")
  void deleteDisconnectsAndRemoves() {
    service.save(httpSave("demo", "https://example.com/mcp"));

    Result<Map<String, Object>> result = service.delete("demo");

    assertEquals(200, result.getCode());
    verify(manager).disconnect("demo");
    assertFalse(properties.getMcpServers().containsKey("demo"));
    verify(store).remove("demo");
  }

  @Test
  @DisplayName("删除未配置的 server 返回 404")
  void deleteUnknownServerReturns404() {
    BusinessException ex = assertThrows(BusinessException.class, () -> service.delete("nope"));
    assertEquals(404, ex.getCode());
    verify(manager, never()).disconnect(any());
  }

  @Test
  @DisplayName("未启用（enabled=false）的 server 保存后执行断开而不是重连")
  void saveDisabledServerDisconnects() {
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "demo",
            false,
            "http",
            "https://example.com/mcp",
            null,
            null,
            null,
            null,
            null,
            null,
            List.of(),
            30000,
            10000);
    service.save(req);

    verify(manager).disconnect("demo");
    verify(manager, never()).reload("demo");
    assertFalse(properties.getMcpServers().get("demo").isEnabled());
  }

  @Test
  @DisplayName("调试调用：工具在白名单内则透传参数并返回 content")
  void callToolSuccess() {
    service.save(httpSave("demo", "https://example.com/mcp"));
    when(manager.activeServers()).thenReturn(Set.of("demo"));
    when(manager.remoteToolNamesOf("demo")).thenReturn(Set.of("get_price", "get_news"));
    when(manager.callTool(eq("demo"), eq("get_price"), anyMap()))
        .thenReturn(new McpToolCallResult("{\"price\":12.3}", false));

    Result<McpServerDtos.McpToolCallResponse> result =
        service.callTool(
            "demo", new McpServerDtos.McpToolCallRequest("get_price", Map.of("code", "sh000001")));

    assertEquals(200, result.getCode());
    assertEquals("demo", result.getData().server());
    assertEquals("get_price", result.getData().toolName());
    assertEquals("{\"price\":12.3}", result.getData().content());
    assertFalse(result.getData().isError());
    verify(manager).callTool("demo", "get_price", Map.of("code", "sh000001"));
  }

  @Test
  @DisplayName("调试调用：工具不在 server 工具集合内返回 400，且不发起调用")
  void callToolRejectsToolOutsideWhitelist() {
    service.save(httpSave("demo", "https://example.com/mcp"));
    when(manager.activeServers()).thenReturn(Set.of("demo"));
    when(manager.remoteToolNamesOf("demo")).thenReturn(Set.of("get_price"));

    BusinessException ex =
        assertThrows(
            BusinessException.class,
            () ->
                service.callTool(
                    "demo", new McpServerDtos.McpToolCallRequest("drop_table", Map.of("x", 1))));

    assertEquals(400, ex.getCode());
    assertTrue(ex.getMessage().contains("工具集合"), ex.getMessage());
    verify(manager, never()).callTool(any(), any(), anyMap());
  }

  @Test
  @DisplayName("调试调用：server 未连接返回 400 提示先重连")
  void callToolRequiresConnectedServer() {
    service.save(httpSave("demo", "https://example.com/mcp"));
    when(manager.activeServers()).thenReturn(Set.of());

    BusinessException ex =
        assertThrows(
            BusinessException.class,
            () ->
                service.callTool("demo", new McpServerDtos.McpToolCallRequest("get_price", null)));

    assertEquals(400, ex.getCode());
    assertTrue(ex.getMessage().contains("未连接"));
  }

  @Test
  @DisplayName("调试调用：超时异常映射为 504")
  void callToolTimeoutMapsTo504() {
    service.save(httpSave("demo", "https://example.com/mcp"));
    when(manager.activeServers()).thenReturn(Set.of("demo"));
    when(manager.remoteToolNamesOf("demo")).thenReturn(Set.of("slow_tool"));
    when(manager.callTool(any(), any(), any()))
        .thenThrow(
            new McpToolCallException(
                McpToolCallException.Reason.TIMEOUT, "调用超时（已超过 30000ms 配置阈值）", null));

    BusinessException ex =
        assertThrows(
            BusinessException.class,
            () ->
                service.callTool("demo", new McpServerDtos.McpToolCallRequest("slow_tool", null)));

    assertEquals(504, ex.getCode());
    assertTrue(ex.getMessage().contains("超时"));
  }

  @Test
  @DisplayName("调试调用：远端失败映射为 502，且不泄露底层敏感串")
  void callToolFailureMapsTo502() {
    service.save(httpSave("demo", "https://example.com/mcp"));
    when(manager.activeServers()).thenReturn(Set.of("demo"));
    when(manager.remoteToolNamesOf("demo")).thenReturn(Set.of("boom"));
    when(manager.callTool(any(), any(), any()))
        .thenThrow(new McpToolCallException(McpToolCallException.Reason.FAILURE, "远端返回 500", null));

    BusinessException ex =
        assertThrows(
            BusinessException.class,
            () -> service.callTool("demo", new McpServerDtos.McpToolCallRequest("boom", null)));

    assertEquals(502, ex.getCode());
    assertThat(ex.getMessage()).contains("远端返回 500");
  }

  @Test
  @DisplayName("调试调用：未配置的 server 返回 404")
  void callToolUnknownServerReturns404() {
    when(manager.activeServers()).thenReturn(Set.of());
    BusinessException ex =
        assertThrows(
            BusinessException.class,
            () -> service.callTool("ghost", new McpServerDtos.McpToolCallRequest("t", null)));
    assertEquals(404, ex.getCode());
  }

  @Test
  @DisplayName("列表接口标注配置来源为数据库且不回显 apiKey 明文")
  void listMarksConfigSourceAndMasksApiKey() {
    service.save(
        new McpServerDtos.McpServerSaveRequest(
            "demo",
            true,
            "http",
            "https://example.com/mcp",
            null,
            null,
            null,
            "sk-plain-secret",
            null,
            null,
            List.of(),
            30000,
            10000));

    McpServerDtos.McpServerView view = service.listServers().getData().get(0);

    assertEquals(McpServerDtos.CONFIG_SOURCE_DATABASE, view.configSource());
    assertTrue(view.apiKeyConfigured());
    assertEquals(McpServerDtos.API_KEY_MASKED, view.apiKeyMasked());
    assertThat(newJson().valueToTree(view).toString()).doesNotContain("sk-plain-secret");
  }

  @Test
  @DisplayName("保存时未提交 apiKey 则保留已有密钥（不会把密钥清掉）")
  void saveWithoutApiKeyKeepsExistingSecret() {
    service.save(
        new McpServerDtos.McpServerSaveRequest(
            "demo",
            true,
            "http",
            "https://example.com/mcp",
            null,
            null,
            null,
            "sk-plain-secret",
            null,
            null,
            List.of(),
            30000,
            10000));
    service.save(httpSave("demo", "https://example.com/v2"));

    assertEquals("sk-plain-secret", properties.getMcpServers().get("demo").getApiKey());
    assertEquals("https://example.com/v2", properties.getMcpServers().get("demo").getUrl());
  }

  @Test
  @DisplayName("启动加载：数据库配置覆盖运行时视图（清空旧配置），幂等")
  void loadDatabaseConfigReplacesProperties() {
    // 预置启动时 yml 残留配置
    McpProperties.McpServerConfig stale = new McpProperties.McpServerConfig();
    stale.setUrl("https://stale.example.com/mcp");
    properties.getMcpServers().put("stale", stale);

    configs.put("from-db", rowConfig("https://db.example.com/mcp"));

    service.loadDatabaseConfigOnce();

    assertFalse(properties.getMcpServers().containsKey("stale"));
    assertEquals("https://db.example.com/mcp", properties.getMcpServers().get("from-db").getUrl());
    verify(manager).reloadAll();

    // 幂等：重复调用不再重复加载
    service.loadDatabaseConfigOnce();
    verify(manager).reloadAll();
  }

  private static McpProperties.McpServerConfig rowConfig(String url) {
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setEnabled(true);
    cfg.setTransportType("http");
    cfg.setUrl(url);
    return cfg;
  }

  private static ObjectMapper newJson() {
    ObjectMapper mapper = new ObjectMapper();
    mapper.setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    return mapper;
  }
}
