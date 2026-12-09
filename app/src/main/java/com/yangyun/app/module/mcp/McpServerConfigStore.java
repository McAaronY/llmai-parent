package com.yangyun.app.module.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.yangyun.llmai.ai.mcp.McpProperties;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * MCP server 配置文件存储（运行目录下的 {@code config/mcp-servers.json}）。
 *
 * <p>职责：
 *
 * <ul>
 *   <li>读：{@link #load()} 把配置文件解析成 {@code name -> McpServerConfig}，文件不存在/损坏时返回空 Map 并打日志（不阻断启动）；
 *   <li>写：{@link #put}/{@link #remove} 更新内存视图并**原子落盘**（写临时文件 → chmod 600 → 原子 move 覆盖）， 避免并发写坏文件；
 *   <li>权限：文件内含 apiKey 明文，因此文件权限强制 600（仅属主可读写），非 POSIX 文件系统自动跳过。
 * </ul>
 *
 * <p>并发：所有内存 Map 的写与文件落盘都在同一把 {@link ReentrantLock} 内完成，配置读写与 reload 不会看到半写状态。
 */
@Component
public class McpServerConfigStore {

  private static final Logger log = LoggerFactory.getLogger(McpServerConfigStore.class);

  /** 配置文件默认相对路径（相对应用运行目录，容器内为 /opt/llmai/config/mcp-servers.json）。 */
  public static final String DEFAULT_RELATIVE_PATH = "config/mcp-servers.json";

  /** 单文件最多保存的 server 数（与 DTO 常量保持一致，防止被灌爆）。 */
  private static final int MAX_SERVER_COUNT = McpServerDtos.MAX_SERVER_COUNT;

  /** 仅属主可读写（文件内含 apiKey）。 */
  private static final Set<PosixFilePermission> OWNER_READ_WRITE =
      PosixFilePermissions.fromString("rw-------");

  private final ObjectMapper fileMapper;
  private final Path filePath;
  private final ReentrantLock lock = new ReentrantLock();

  /** name -> 配置（与文件内容一致）。 */
  private final Map<String, McpProperties.McpServerConfig> servers = new LinkedHashMap<>();

  public McpServerConfigStore(
      ObjectMapper objectMapper,
      @Value("${mcp.config-file:" + DEFAULT_RELATIVE_PATH + "}") String configFile) {
    // 文件序列化必须用 snake_case + 不因未知字段失败，避免受全局 ObjectMapper 策略变化影响
    this.fileMapper = objectMapper.copy();
    this.fileMapper.setPropertyNamingStrategy(
        com.fasterxml.jackson.databind.PropertyNamingStrategies.SNAKE_CASE);
    this.fileMapper.configure(
        com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    this.fileMapper.disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);
    this.filePath = Path.of(configFile).toAbsolutePath().normalize();
  }

  /** 把 {@code config/} 目录与配置文件权限准备好（Spring 单例构造后调用，只做本地文件操作）。 */
  @PostConstruct
  void prepareFile() {
    try {
      Path dir = filePath.getParent();
      if (dir != null) {
        Files.createDirectories(dir);
      }
    } catch (IOException e) {
      log.warn("⚠ MCP 配置文件目录创建失败（保存配置时会再次尝试）: {}", e.getMessage());
    }
  }

  /** 当前配置文件绝对路径（仅用于日志/排查，不暴露给接口）。 */
  public Path filePath() {
    return filePath;
  }

  /** 读取配置文件；文件不存在返回空 Map，解析失败只告警不抛异常（保证应用可启动）。 */
  public Map<String, McpProperties.McpServerConfig> load() {
    lock.lock();
    try {
      if (!Files.exists(filePath)) {
        log.info("📄 MCP 配置文件不存在，仅使用 yml 配置: {}", filePath);
        return Map.of();
      }
      String json = Files.readString(filePath);
      if (json.isBlank()) {
        log.info("📄 MCP 配置文件为空，仅使用 yml 配置: {}", filePath);
        return Map.of();
      }
      Map<String, McpProperties.McpServerConfig> parsed =
          fileMapper.readValue(
              json, new TypeReference<LinkedHashMap<String, McpProperties.McpServerConfig>>() {});
      servers.clear();
      if (parsed != null) {
        servers.putAll(parsed);
      }
      log.info("📄 已加载 MCP 配置文件 {}，共 {} 个 server: {}", filePath, servers.size(), servers.keySet());
      return Map.copyOf(servers);
    } catch (Exception e) {
      log.warn("⚠ MCP 配置文件读取/解析失败，已忽略（不影响 yml 配置）: {}，原因: {}", filePath, e.getMessage());
      return Map.of();
    }
  }

  /** 新增/更新一个 server 配置并落盘（写盘失败抛 IOException，由调用方转业务错误）。 */
  public void put(String name, McpProperties.McpServerConfig config) throws IOException {
    lock.lock();
    try {
      if (servers.size() >= MAX_SERVER_COUNT && !servers.containsKey(name)) {
        throw new IllegalStateException("MCP server 配置数量已达上限 " + MAX_SERVER_COUNT);
      }
      servers.put(name, config);
      persist();
    } finally {
      lock.unlock();
    }
  }

  /** 删除一个 server 配置并落盘。 */
  public void remove(String name) throws IOException {
    lock.lock();
    try {
      if (servers.remove(name) != null) {
        persist();
      }
    } finally {
      lock.unlock();
    }
  }

  /** 当前文件中的 server 名集合（不可变快照）。 */
  public Set<String> names() {
    lock.lock();
    try {
      return Set.copyOf(servers.keySet());
    } finally {
      lock.unlock();
    }
  }

  /** 取指定 server 的文件配置（不存在返回 null）。 */
  public McpProperties.McpServerConfig get(String name) {
    lock.lock();
    try {
      return servers.get(name);
    } finally {
      lock.unlock();
    }
  }

  /**
   * 原子落盘：写临时文件 → 设 600 权限 → 原子移动覆盖目标文件。
   *
   * <p>同一时刻只有一个线程能进入（lock 已持有），临时文件名带线程 ID 避免互相覆盖。
   */
  private void persist() throws IOException {
    String json = fileMapper.writerWithDefaultPrettyPrinter().writeValueAsString(servers);
    Path dir = filePath.getParent();
    if (dir != null) {
      Files.createDirectories(dir);
    }
    Path temp =
        filePath.resolveSibling(filePath.getFileName() + ".tmp-" + ProcessHandle.current().pid());
    try {
      Files.writeString(temp, json);
      chmod600(temp);
      try {
        Files.move(
            temp, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (IOException atomicUnsupported) {
        // 少数文件系统不支持 ATOMIC_MOVE：退化为普通替换
        Files.move(temp, filePath, StandardCopyOption.REPLACE_EXISTING);
      }
      log.info("📄 MCP 配置已落盘: {}（共 {} 个 server）", filePath, servers.size());
    } finally {
      Files.deleteIfExists(temp);
    }
  }

  /** 设置文件权限为 600；非 POSIX 文件系统（如 Windows）跳过。 */
  private static void chmod600(Path file) {
    try {
      Files.setPosixFilePermissions(file, OWNER_READ_WRITE);
    } catch (UnsupportedOperationException | IOException e) {
      log.debug("跳过 POSIX 权限设置（{}）: {}", file, e.getMessage());
    }
  }
}
