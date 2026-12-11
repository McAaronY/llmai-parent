package com.yangyun.app.module.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.yangyun.llmai.ai.mcp.McpProperties;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.entity.McpServerEntity;
import com.yangyun.llmai.common.db.mapper.McpServerMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** MCP 数据库存储测试：加解密、JSON 字段序列化、逻辑删除、同名复活。 */
@DisplayName("MCP 配置数据库存储")
class McpServerConfigStoreTest {

  private McpServerMapper mapper;
  private AesCipher cipher;
  private McpServerConfigStore store;

  @BeforeEach
  void setUp() throws Exception {
    mapper = mock(McpServerMapper.class);
    // 测试用假加解密（只验证调用契约，真实 AES 由 AesCipher 单测覆盖）
    cipher =
        new AesCipher(
            new com.yangyun.llmai.common.config.AppProperties() {
              {
                setKey("0123456789abcdef0123456789abcdef");
              }
            });
    store = new McpServerConfigStore(mapper, cipher);
  }

  private McpProperties.McpServerConfig httpConfig(String url, String apiKey) {
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setUrl(url);
    cfg.setApiKey(apiKey);
    cfg.setArgs(List.of("--flag", "value"));
    cfg.setEnv(Map.of("LOG_LEVEL", "info"));
    cfg.setAllowedAgents(List.of("financeAgent"));
    return cfg;
  }

  @Test
  @DisplayName("put 新增：apiKey 加密入库，集合字段写 JSON")
  void putEncryptsApiKey() {
    when(mapper.selectOne(any(Wrapper.class))).thenReturn(null);
    store.put("demo", httpConfig("https://example.com/mcp", "sk-secret"));

    verify(mapper)
        .insert(
            argThat(
                (org.mockito.ArgumentMatcher<McpServerEntity>)
                    entity -> {
                      McpServerEntity row = entity;
                      return "demo".equals(row.getName())
                          && row.getApiKeyCipher() != null
                          && !row.getApiKeyCipher().contains("sk-secret")
                          && row.getArgsJson().contains("--flag")
                          && row.getEnvJson().contains("LOG_LEVEL")
                          && row.getAllowedAgentsJson().contains("financeAgent");
                    }));
  }

  @Test
  @DisplayName("load：密文解密回明文配置，JSON 字段还原为集合")
  void loadDecryptsApiKeyAndParsesJson() {
    McpServerEntity row = new McpServerEntity();
    row.setName("demo");
    row.setEnabled(true);
    row.setTransportType("http");
    row.setUrl("https://example.com/mcp");
    row.setArgsJson("[\"--flag\",\"value\"]");
    row.setEnvJson("{\"LOG_LEVEL\":\"info\"}");
    row.setAllowedAgentsJson("[\"financeAgent\"]");
    row.setApiKeyCipher(cipher.encrypt("sk-secret"));
    row.setDeleted(0);
    when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(row));

    Map<String, McpProperties.McpServerConfig> loaded = store.load();

    McpProperties.McpServerConfig cfg = loaded.get("demo");
    assertEquals("sk-secret", cfg.getApiKey());
    assertEquals("https://example.com/mcp", cfg.getUrl());
    assertEquals(List.of("--flag", "value"), cfg.getArgs());
    assertEquals(Map.of("LOG_LEVEL", "info"), cfg.getEnv());
    assertEquals(List.of("financeAgent"), cfg.getAllowedAgents());
  }

  @Test
  @DisplayName("load：apiKey 为空时不解密，不影响无认证 server")
  void loadWithoutApiKey() {
    McpServerEntity row = new McpServerEntity();
    row.setName("demo");
    row.setEnabled(true);
    row.setTransportType("http");
    row.setUrl("https://example.com/mcp");
    row.setDeleted(0);
    when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(row));

    assertNull(store.load().get("demo").getApiKey());
  }

  @Test
  @DisplayName("load：单条密钥损坏只跳过该条，不阻断其他配置加载")
  void loadSkipsCorruptedRow() {
    McpServerEntity bad = new McpServerEntity();
    bad.setName("bad");
    bad.setEnabled(true);
    bad.setTransportType("http");
    bad.setUrl("https://bad.example.com/mcp");
    bad.setApiKeyCipher("not-a-cipher");
    bad.setDeleted(0);
    McpServerEntity good = new McpServerEntity();
    good.setName("good");
    good.setEnabled(true);
    good.setTransportType("http");
    good.setUrl("https://good.example.com/mcp");
    good.setDeleted(0);
    when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(bad, good));

    Map<String, McpProperties.McpServerConfig> loaded = store.load();

    assertThat(loaded).containsOnlyKeys("good");
    assertEquals("https://good.example.com/mcp", loaded.get("good").getUrl());
  }

  @Test
  @DisplayName("remove：逻辑删除而非物理删除")
  void removeMarksDeleted() {
    McpServerEntity row = new McpServerEntity();
    row.setId(7L);
    row.setName("demo");
    row.setDeleted(0);
    when(mapper.selectOne(any(Wrapper.class))).thenReturn(row);

    store.remove("demo");

    verify(mapper)
        .updateById(
            argThat(
                (org.mockito.ArgumentMatcher<McpServerEntity>)
                    entity -> {
                      McpServerEntity update = entity;
                      return update.getId().equals(7L)
                          && Integer.valueOf(1).equals(update.getDeleted());
                    }));
  }

  @Test
  @DisplayName("remove：不存在的 server 不写库")
  void removeMissingDoesNothing() {
    when(mapper.selectOne(any(Wrapper.class))).thenReturn(null);
    store.remove("nope");
    verify(mapper, never()).updateById(org.mockito.ArgumentMatchers.<McpServerEntity>any());
  }

  @Test
  @DisplayName("put 同名已删除记录：复活历史行（保留 id）而不是新增")
  void putRevivesDeletedRow() {
    McpServerEntity deleted = new McpServerEntity();
    deleted.setId(9L);
    deleted.setName("demo");
    deleted.setDeleted(1);
    when(mapper.selectOne(any(Wrapper.class))).thenReturn(deleted);

    store.put("demo", httpConfig("https://example.com/mcp", null));

    verify(mapper)
        .updateById(
            argThat(
                (org.mockito.ArgumentMatcher<McpServerEntity>)
                    entity -> {
                      McpServerEntity update = entity;
                      return update.getId().equals(9L)
                          && Integer.valueOf(0).equals(update.getDeleted())
                          && "https://example.com/mcp".equals(update.getUrl());
                    }));
    verify(mapper, never()).insert(org.mockito.ArgumentMatchers.<McpServerEntity>any());
  }

  @Test
  @DisplayName("names/get：只读未删除记录")
  void namesAndGetOnlyActive() {
    McpServerEntity row = new McpServerEntity();
    row.setName("demo");
    row.setEnabled(true);
    row.setTransportType("http");
    row.setUrl("https://example.com/mcp");
    row.setDeleted(0);
    when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(row));
    when(mapper.selectOne(any(Wrapper.class))).thenReturn(row);

    assertThat(store.names()).containsExactly("demo");
    assertEquals("https://example.com/mcp", store.get("demo").getUrl());
    assertFalse(store.names().isEmpty());
  }
}
