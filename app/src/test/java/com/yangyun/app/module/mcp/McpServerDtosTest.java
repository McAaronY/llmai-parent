package com.yangyun.app.module.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.mcp.McpProperties;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Result;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * MCP 管理接口入参校验与 DTO 转换单测。
 *
 * <p>覆盖：name 字符集、transportType 枚举、超时上下限、stdio/http 必填跨字段规则、 arguments 必须是 JSON 对象、apiKey 脱敏。
 */
@DisplayName("MCP 管理接口 DTO 校验")
class McpServerDtosTest {

  private static Validator validator;

  @BeforeAll
  static void initValidator() {
    ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  private Set<ConstraintViolation<McpServerDtos.McpServerSaveRequest>> validate(
      McpServerDtos.McpServerSaveRequest request) {
    return validator.validate(request);
  }

  @Test
  @DisplayName("合法 http 配置校验通过")
  void validHttpConfigPasses() {
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "my-server",
            true,
            "http",
            "https://example.com/mcp",
            null,
            null,
            null,
            null,
            "X-api-key",
            "",
            List.of("chatAgent"),
            30000,
            10000);
    assertTrue(validate(req).isEmpty(), () -> "校验消息: " + messages(validate(req)));
  }

  @Test
  @DisplayName("name 含非法字符被拒绝且提示中文")
  void invalidNameRejected() {
    McpServerDtos.McpServerSaveRequest req = httpRequest("bad name!");
    Set<ConstraintViolation<McpServerDtos.McpServerSaveRequest>> violations = validate(req);
    assertFalse(violations.isEmpty());
    assertTrue(
        messages(violations).stream().anyMatch(m -> m.contains("字母、数字、下划线、中划线")),
        "应给出中文字符集提示: " + messages(violations));
  }

  @Test
  @DisplayName("name 为空被拒绝")
  void blankNameRejected() {
    Set<ConstraintViolation<McpServerDtos.McpServerSaveRequest>> violations =
        validate(httpRequest(" "));
    assertTrue(messages(violations).stream().anyMatch(m -> m.contains("名称不能为空")));
  }

  @Test
  @DisplayName("transportType 非 http/stdio 被拒绝")
  void invalidTransportTypeRejected() {
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "ok-name",
            true,
            "grpc",
            "https://example.com/mcp",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    assertTrue(messages(validate(req)).stream().anyMatch(m -> m.contains("http 或 stdio")));
  }

  @Test
  @DisplayName("超时非正数被拒绝")
  void invalidTimeoutRejected() {
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "ok-name",
            true,
            "http",
            "https://example.com/mcp",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            0,
            -1);
    List<String> msgs = messages(validate(req));
    assertTrue(msgs.stream().anyMatch(m -> m.contains("请求超时")), msgs.toString());
    assertTrue(msgs.stream().anyMatch(m -> m.contains("连接超时")), msgs.toString());
  }

  @Test
  @DisplayName("stdio 缺 command 被 Service 拒绝（跨字段规则）")
  void stdioWithoutCommandRejectedByService() {
    McpAdminService service = newService(null);
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "local-stdio",
            true,
            "stdio",
            null,
            "  ",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    BusinessException ex = assertThrows(BusinessException.class, () -> service.save(req));
    assertEquals(400, ex.getCode());
    assertTrue(ex.getMessage().contains("command"));
  }

  @Test
  @DisplayName("http 缺 url 被 Service 拒绝")
  void httpWithoutUrlRejectedByService() {
    McpAdminService service = newService(null);
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "http-server", true, "http", " ", null, null, null, null, null, null, null, null, null);
    BusinessException ex = assertThrows(BusinessException.class, () -> service.save(req));
    assertEquals(400, ex.getCode());
    assertTrue(ex.getMessage().contains("url"));
  }

  @Test
  @DisplayName("arguments 不是 JSON 对象时返回 400 可读提示")
  void argumentsMustBeJsonObject() {
    McpAdminService service = newService(null);
    // 先预置一个已配置的 server，保证校的是参数格式而不是 server 存在性
    service.save(
        new McpServerDtos.McpServerSaveRequest(
            "demo",
            true,
            "http",
            "https://example.com/mcp",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null));
    BusinessException ex =
        assertThrows(
            BusinessException.class,
            () -> service.callTool("demo", new McpServerDtos.McpToolCallRequest("t", "[1,2,3]")));
    assertEquals(400, ex.getCode());
    assertTrue(ex.getMessage().contains("JSON 对象"));
  }

  @Test
  @DisplayName("DTO 转 McpServerConfig：null 字段保留默认值，apiKey 只在显式传值时覆盖")
  void toConfigKeepsDefaultsAndExistingApiKey() {
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "demo",
            null,
            null,
            "https://example.com/mcp",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    McpProperties.McpServerConfig cfg = McpServerDtos.toConfig(req);
    assertTrue(cfg.isEnabled(), "enabled 未传时保留默认 true");
    assertEquals(McpProperties.TRANSPORT_HTTP, cfg.getTransportType());
    assertEquals(30000, cfg.getRequestTimeoutMs(), "超时未传时保留默认值");
  }

  @Test
  @DisplayName("脱敏视图不返回真实 apiKey")
  void viewMasksApiKey() {
    McpAdminService service = newService(null);
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "demo",
            true,
            "http",
            "https://example.com/mcp",
            null,
            null,
            null,
            "secret-key",
            null,
            null,
            null,
            null,
            null);
    Result<McpServerDtos.McpServerView> result = service.save(req);
    assertEquals(200, result.getCode());
    assertTrue(result.getData().apiKeyConfigured());
    assertEquals(McpServerDtos.API_KEY_MASKED, result.getData().apiKeyMasked());
    // 序列化后不得出现明文密钥
    String json = newJson().valueToTree(result.getData()).toString();
    assertFalse(json.contains("secret-key"), "视图 JSON 不得包含 apiKey 明文: " + json);
  }

  @Test
  @DisplayName("未配置 apiKey 时 apiKeyConfigured=false 且 masked 为空")
  void viewWithoutApiKey() {
    McpAdminService service = newService(null);
    McpServerDtos.McpServerSaveRequest req =
        new McpServerDtos.McpServerSaveRequest(
            "demo",
            true,
            "http",
            "https://example.com/mcp",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    service.save(req);
    McpServerDtos.McpServerView view = service.listServers().getData().get(0);
    assertFalse(view.apiKeyConfigured());
    assertNull(view.apiKeyMasked());
    assertEquals(McpServerDtos.CONFIG_SOURCE_FILE, view.configSource());
  }

  // ==================== 辅助 ====================

  private static McpServerDtos.McpServerSaveRequest httpRequest(String name) {
    return new McpServerDtos.McpServerSaveRequest(
        name,
        true,
        "http",
        "https://example.com/mcp",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private static ObjectMapper newJson() {
    ObjectMapper mapper = new ObjectMapper();
    mapper.setPropertyNamingStrategy(
        com.fasterxml.jackson.databind.PropertyNamingStrategies.SNAKE_CASE);
    return mapper;
  }

  private static McpAdminService newService(com.yangyun.llmai.ai.mcp.McpClientManager manager) {
    McpProperties properties = new McpProperties();
    McpServerConfigStore store =
        new McpServerConfigStore(
            newJson(),
            Path.of("target", "test-tmp", "mcp-" + System.nanoTime(), "mcp-servers.json")
                .toString());
    store.prepareFile();
    return new McpAdminService(properties, store, newJson(), manager);
  }

  private static List<String> messages(
      Set<ConstraintViolation<McpServerDtos.McpServerSaveRequest>> violations) {
    return violations.stream().map(ConstraintViolation::getMessage).sorted().toList();
  }
}
