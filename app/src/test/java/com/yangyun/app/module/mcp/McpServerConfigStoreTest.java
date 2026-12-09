package com.yangyun.app.module.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.yangyun.llmai.ai.mcp.McpProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** MCP 配置文件读写单测：持久化、原子写、600 权限、损坏文件容错。 */
@DisplayName("MCP 配置文件存储")
class McpServerConfigStoreTest {

  private static ObjectMapper json() {
    ObjectMapper mapper = new ObjectMapper();
    mapper.setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
    return mapper;
  }

  @Test
  @DisplayName("put 后文件内容可被重新加载，字段一一对应")
  void putThenLoadRoundTrip(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("config").resolve("mcp-servers.json");
    McpServerConfigStore store = new McpServerConfigStore(json(), file.toString());
    store.prepareFile();

    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setTransportType(McpProperties.TRANSPORT_STDIO);
    cfg.setCommand("/usr/local/bin/uvx");
    cfg.setArgs(java.util.List.of("--with", "shotcut-mcp"));
    cfg.setEnv(Map.of("LOG_LEVEL", "info"));
    cfg.setApiKey("top-secret");
    cfg.setRequestTimeoutMs(120000);
    cfg.setAllowedAgents(java.util.List.of("videoAgent"));
    store.put("shotcut", cfg);

    assertTrue(Files.exists(file), "配置文件应已落盘");
    assertEquals(Set.of("shotcut"), store.names());

    McpServerConfigStore reloaded = new McpServerConfigStore(json(), file.toString());
    Map<String, McpProperties.McpServerConfig> loaded = reloaded.load();
    assertThat(loaded).containsKey("shotcut");
    McpProperties.McpServerConfig back = loaded.get("shotcut");
    assertEquals("/usr/local/bin/uvx", back.getCommand());
    assertEquals(java.util.List.of("--with", "shotcut-mcp"), back.getArgs());
    assertEquals("top-secret", back.getApiKey(), "文件内需保留明文密钥才能重新建连");
    assertEquals(120000, back.getRequestTimeoutMs());
    assertEquals(java.util.List.of("videoAgent"), back.getAllowedAgents());
  }

  @Test
  @DisplayName("配置文件权限为 600（仅属主可读写）")
  void filePermissionsAre600(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("config").resolve("mcp-servers.json");
    McpServerConfigStore store = new McpServerConfigStore(json(), file.toString());
    store.prepareFile();
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setUrl("https://example.com/mcp");
    store.put("demo", cfg);

    try {
      Set<PosixFilePermission> perms = Files.getPosixFilePermissions(file);
      assertThat(perms)
          .containsExactlyInAnyOrder(
              PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
    } catch (UnsupportedOperationException ignored) {
      // 非 POSIX 文件系统（Windows）跳过权限断言
    }
  }

  @Test
  @DisplayName("落盘后不留临时文件（原子写）")
  void noTempFileLeftBehind(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("config").resolve("mcp-servers.json");
    McpServerConfigStore store = new McpServerConfigStore(json(), file.toString());
    store.prepareFile();
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setUrl("https://example.com/mcp");
    store.put("demo", cfg);
    store.remove("demo");

    try (var paths = Files.list(file.getParent())) {
      assertThat(paths.map(p -> p.getFileName().toString()).toList())
          .containsExactly("mcp-servers.json");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  @DisplayName("remove 后文件中不再包含该 server")
  void removeDeletesEntry(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("config").resolve("mcp-servers.json");
    McpServerConfigStore store = new McpServerConfigStore(json(), file.toString());
    store.prepareFile();
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setUrl("https://example.com/mcp");
    store.put("demo", cfg);
    store.put("demo2", cfg);
    store.remove("demo");

    Map<String, McpProperties.McpServerConfig> loaded = store.load();
    assertThat(loaded).containsOnlyKeys("demo2");
    assertFalse(Files.readString(file).contains("\"demo\""));
  }

  @Test
  @DisplayName("文件不存在时 load 返回空 Map 且不抛异常")
  void loadMissingFileReturnsEmpty(@TempDir Path dir) {
    McpServerConfigStore store =
        new McpServerConfigStore(json(), dir.resolve("nope/mcp-servers.json").toString());
    store.prepareFile();
    assertTrue(store.load().isEmpty());
  }

  @Test
  @DisplayName("文件损坏时 load 只告警不抛异常（不阻断应用启动）")
  void loadBrokenFileDoesNotThrow(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("mcp-servers.json");
    Files.writeString(file, "{ this is not json ");
    McpServerConfigStore store = new McpServerConfigStore(json(), file.toString());
    store.prepareFile();
    assertTrue(assertDoesNotThrow(store::load).isEmpty());
  }

  @Test
  @DisplayName("server 数量超上限时拒绝写入")
  void rejectsTooManyServers(@TempDir Path dir) throws Exception {
    McpServerConfigStore store =
        new McpServerConfigStore(json(), dir.resolve("mcp-servers.json").toString());
    store.prepareFile();
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setUrl("https://example.com/mcp");
    for (int i = 0; i < McpServerDtos.MAX_SERVER_COUNT; i++) {
      store.put("server-" + i, cfg);
    }
    assertEquals(McpServerDtos.MAX_SERVER_COUNT, store.names().size());
    IllegalStateException ex =
        assertThrows(IllegalStateException.class, () -> store.put("server-over-limit", cfg));
    assertTrue(ex.getMessage().contains("上限"));
  }

  @Test
  @DisplayName("配置写入的 JSON 使用 snake_case 字段名")
  void writesSnakeCaseFields(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("mcp-servers.json");
    McpServerConfigStore store = new McpServerConfigStore(json(), file.toString());
    store.prepareFile();
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setTransportType(McpProperties.TRANSPORT_HTTP);
    cfg.setUrl("https://example.com/mcp");
    cfg.setRequestTimeoutMs(15000);
    cfg.setConnectTimeoutMs(5000);
    store.put("demo", cfg);

    String content = Files.readString(file);
    assertThat(content)
        .contains("transport_type")
        .contains("request_timeout_ms")
        .contains("connect_timeout_ms");

    Map<String, Object> parsed = json().readValue(content, LinkedHashMap.class);
    assertThat(parsed).containsKey("demo");
  }
}
