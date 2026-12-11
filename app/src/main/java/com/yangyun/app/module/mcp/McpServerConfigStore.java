package com.yangyun.app.module.mcp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.mcp.McpProperties;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.entity.McpServerEntity;
import com.yangyun.llmai.common.db.mapper.McpServerMapper;
import com.yangyun.llmai.common.web.BusinessException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * MCP server 配置的数据库存储（表 {@code mcp_servers}）。
 *
 * <p>职责：
 *
 * <ul>
 *   <li>读：{@link #load()} 从数据库加载全部未删除配置，apiKey 解密后交给运行时；
 *   <li>写：{@link #put}/{@link #remove} 新增/更新/逻辑删除记录；
 *   <li>安全：apiKey 列存 AES 密文（{@link AesCipher}），明文禁止入库；出参由 Service 脱敏。
 * </ul>
 *
 * <p>不再使用 {@code config/mcp-servers.json}：所有用户新增/修改的 MCP 配置以本表为准。
 */
@Component
public class McpServerConfigStore {

  private static final Logger log = LoggerFactory.getLogger(McpServerConfigStore.class);

  /** 逻辑删除正常值。 */
  private static final int NOT_DELETED = 0;

  /** 逻辑删除标记值。 */
  private static final int DELETED = 1;

  private final McpServerMapper mapper;
  private final AesCipher aesCipher;
  private final ObjectMapper jsonMapper;

  @Autowired
  public McpServerConfigStore(
      McpServerMapper mapper, AesCipher aesCipher, ObjectMapper objectMapper) {
    this.mapper = mapper;
    this.aesCipher = aesCipher;
    this.jsonMapper = objectMapper;
  }

  /** 测试用构造器（直接给定依赖）。 */
  McpServerConfigStore(McpServerMapper mapper, AesCipher aesCipher) {
    this(mapper, aesCipher, new ObjectMapper());
  }

  /** 从数据库加载全部未删除配置，name -> 运行时配置（apiKey 已解密为明文，仅供内部使用）。 */
  public synchronized Map<String, McpProperties.McpServerConfig> load() {
    List<McpServerEntity> rows =
        mapper.selectList(
            new LambdaQueryWrapper<McpServerEntity>().eq(McpServerEntity::getDeleted, NOT_DELETED));
    Map<String, McpProperties.McpServerConfig> result = new LinkedHashMap<>();
    for (McpServerEntity row : rows) {
      try {
        result.put(row.getName(), toConfig(row));
      } catch (RuntimeException e) {
        // 单条配置损坏（如密钥被换、JSON 字段非法）只跳过该条，不能阻断整个应用启动
        log.warn("⚠ 跳过损坏的 MCP 配置 [{}]: {}", row.getName(), e.getMessage());
      }
    }
    log.info("💾 已从数据库加载 MCP 配置，共 {} 个 server", result.size());
    return result;
  }

  /** 新增或更新一个 server 配置（apiKey 加密后入库；同名历史删除记录会被复活）。 */
  public synchronized void put(String name, McpProperties.McpServerConfig config) {
    McpServerEntity existing = findAnyByName(name);
    McpServerEntity entity = toEntity(name, config);
    if (existing != null) {
      entity.setId(existing.getId());
      mapper.updateById(entity);
      log.info("💾 MCP 配置已更新: {}", name);
    } else {
      mapper.insert(entity);
      log.info("💾 MCP 配置已新增: {}", name);
    }
  }

  /** 逻辑删除一个 server 配置。 */
  public synchronized void remove(String name) {
    McpServerEntity existing = findAnyByName(name);
    if (existing == null || Integer.valueOf(DELETED).equals(existing.getDeleted())) {
      return;
    }
    McpServerEntity update = new McpServerEntity();
    update.setId(existing.getId());
    update.setDeleted(DELETED);
    mapper.updateById(update);
    log.info("💾 MCP 配置已逻辑删除: {}", name);
  }

  /** 当前数据库中的 server 名集合（未删除）。 */
  public Set<String> names() {
    return mapper
        .selectList(
            new LambdaQueryWrapper<McpServerEntity>().eq(McpServerEntity::getDeleted, NOT_DELETED))
        .stream()
        .map(McpServerEntity::getName)
        .collect(Collectors.toSet());
  }

  /** 取指定 server 的数据库配置（不存在返回 null）。 */
  public McpProperties.McpServerConfig get(String name) {
    McpServerEntity row = findActiveByName(name);
    return row == null ? null : toConfig(row);
  }

  // ==================== 私有方法 ====================

  private McpServerEntity findActiveByName(String name) {
    return mapper.selectOne(
        new LambdaQueryWrapper<McpServerEntity>()
            .eq(McpServerEntity::getName, name)
            .eq(McpServerEntity::getDeleted, NOT_DELETED)
            .last("LIMIT 1"));
  }

  /** 连逻辑删除记录一起查：重建同名 server 时复活历史行，避免撞唯一键。 */
  private McpServerEntity findAnyByName(String name) {
    return mapper.selectOne(
        new LambdaQueryWrapper<McpServerEntity>()
            .eq(McpServerEntity::getName, name)
            .last("LIMIT 1"));
  }

  private McpProperties.McpServerConfig toConfig(McpServerEntity row) {
    McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
    cfg.setEnabled(Boolean.TRUE.equals(row.getEnabled()));
    cfg.setTransportType(row.getTransportType());
    cfg.setUrl(row.getUrl());
    cfg.setCommand(row.getCommand());
    cfg.setArgs(parseList(row.getArgsJson()));
    cfg.setEnv(parseMap(row.getEnvJson()));
    cfg.setAllowedAgents(parseList(row.getAllowedAgentsJson()));
    cfg.setApiKey(decrypt(row.getApiKeyCipher()));
    cfg.setAuthHeader(row.getAuthHeader());
    cfg.setAuthPrefix(row.getAuthPrefix());
    if (row.getRequestTimeoutMs() != null) {
      cfg.setRequestTimeoutMs(row.getRequestTimeoutMs());
    }
    if (row.getConnectTimeoutMs() != null) {
      cfg.setConnectTimeoutMs(row.getConnectTimeoutMs());
    }
    return cfg;
  }

  private McpServerEntity toEntity(String name, McpProperties.McpServerConfig cfg) {
    McpServerEntity entity = new McpServerEntity();
    entity.setName(name);
    entity.setEnabled(cfg.isEnabled());
    entity.setTransportType(cfg.getTransportType());
    entity.setUrl(cfg.getUrl());
    entity.setCommand(cfg.getCommand());
    entity.setArgsJson(toJson(cfg.getArgs()));
    entity.setEnvJson(toJson(cfg.getEnv()));
    entity.setAllowedAgentsJson(toJson(cfg.getAllowedAgents()));
    entity.setApiKeyCipher(encrypt(cfg.getApiKey()));
    entity.setAuthHeader(cfg.getAuthHeader());
    entity.setAuthPrefix(cfg.getAuthPrefix());
    entity.setRequestTimeoutMs(cfg.getRequestTimeoutMs());
    entity.setConnectTimeoutMs(cfg.getConnectTimeoutMs());
    entity.setDeleted(NOT_DELETED);
    return entity;
  }

  private String encrypt(String plain) {
    if (plain == null || plain.isBlank()) {
      return null;
    }
    try {
      return aesCipher.encrypt(plain);
    } catch (Exception e) {
      log.error("❌ MCP apiKey 加密失败: {}", e.getMessage());
      throw new BusinessException(500, "API 密钥加密失败，配置未保存");
    }
  }

  private String decrypt(String cipherText) {
    if (cipherText == null || cipherText.isBlank()) {
      return null;
    }
    try {
      return aesCipher.decrypt(cipherText);
    } catch (Exception e) {
      log.error("❌ MCP apiKey 解密失败: {}", e.getMessage());
      throw new BusinessException(500, "API 密钥解密失败，无法加载 MCP 配置");
    }
  }

  private String toJson(Object value) {
    if (value == null) {
      return null;
    }
    try {
      return jsonMapper.writeValueAsString(value);
    } catch (Exception e) {
      throw new BusinessException(500, "MCP 配置序列化失败: " + e.getMessage());
    }
  }

  private List<String> parseList(String json) {
    if (json == null || json.isBlank()) {
      return List.of();
    }
    try {
      return jsonMapper.readValue(json, new TypeReference<List<String>>() {});
    } catch (Exception e) {
      log.warn("⚠ MCP 配置列表解析失败，已忽略: {}", e.getMessage());
      return List.of();
    }
  }

  private Map<String, String> parseMap(String json) {
    if (json == null || json.isBlank()) {
      return Map.of();
    }
    try {
      return jsonMapper.readValue(json, new TypeReference<Map<String, String>>() {});
    } catch (Exception e) {
      log.warn("⚠ MCP 配置映射解析失败，已忽略: {}", e.getMessage());
      return Map.of();
    }
  }
}
