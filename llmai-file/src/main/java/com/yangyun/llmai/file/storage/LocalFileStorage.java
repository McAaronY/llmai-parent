package com.yangyun.llmai.file.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 本地磁盘文件存储（默认实现，{@code storage.type=local}）。
 *
 * <p>对象键拼在 {@code storage.root}（默认进程工作目录）下，与 FILE_ROOT 同口径。 路径安全：所有 key 先过 {@link
 * StorageProperties#normalizeKey} 拒绝 {@code ..} 逃逸， 再在 resolve 后二次校验仍在根目录内（防符号链接/规则放宽后失控，与
 * AiImageController 同款双闸）。
 *
 * <p>Bean 由 {@link StorageConfig} 统一创建（不再用 @Component，避免与主 FileStorage 重复）。
 */
public class LocalFileStorage implements FileStorage {

  private static final Logger log = LoggerFactory.getLogger(LocalFileStorage.class);

  private final Path root;

  public LocalFileStorage(StorageProperties props) {
    String root = props.getRoot() == null || props.getRoot().isBlank() ? "./" : props.getRoot();
    this.root = Paths.get(root).toAbsolutePath().normalize();
  }

  @Override
  public String type() {
    return "local";
  }

  @Override
  public long put(String key, byte[] data, String contentType) {
    Path file = resolve(key);
    try {
      if (file.getParent() != null) {
        Files.createDirectories(file.getParent());
      }
      Files.write(file, data);
      log.info("📤 对象写入本地: {} ({}B)", key, data.length);
      return data.length;
    } catch (IOException e) {
      throw new UncheckedIOException("写入本地对象失败: " + key, e);
    }
  }

  @Override
  public byte[] get(String key) {
    Path file = resolve(key);
    if (!Files.isRegularFile(file)) {
      return null;
    }
    try {
      return Files.readAllBytes(file);
    } catch (IOException e) {
      throw new UncheckedIOException("读取本地对象失败: " + key, e);
    }
  }

  @Override
  public boolean exists(String key) {
    return Files.isRegularFile(resolve(key));
  }

  @Override
  public void delete(String key) {
    Path file = resolve(key);
    try {
      Files.deleteIfExists(file);
      log.info("🗑️ 本地对象已删除: {}", key);
    } catch (IOException e) {
      throw new UncheckedIOException("删除本地对象失败: " + key, e);
    }
  }

  @Override
  public ObjectMeta metadata(String key) {
    Path file = resolve(key);
    if (!Files.isRegularFile(file)) {
      return null;
    }
    try {
      BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
      return new ObjectMeta(
          key, attrs.size(), "application/octet-stream", attrs.lastModifiedTime().toInstant());
    } catch (IOException e) {
      throw new UncheckedIOException("查询本地对象元信息失败: " + key, e);
    }
  }

  @Override
  public List<ObjectMeta> list(String prefix, int maxKeys) {
    String cleanPrefix = prefix == null ? "" : prefix;
    Path base = resolveOrRoot(cleanPrefix);
    if (!Files.isDirectory(base)) {
      return List.of();
    }
    List<ObjectMeta> items = new ArrayList<>();
    try (var walk = Files.walk(base)) {
      for (Path file : walk.filter(Files::isRegularFile).toList()) {
        if (items.size() >= maxKeys) {
          break;
        }
        String key = root.relativize(file).toString().replace('\\', '/');
        BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
        items.add(
            new ObjectMeta(
                key,
                attrs.size(),
                "application/octet-stream",
                attrs.lastModifiedTime().toInstant()));
      }
    } catch (IOException e) {
      throw new UncheckedIOException("列举本地对象失败: " + cleanPrefix, e);
    }
    return items;
  }

  /** 校验后的绝对路径：越界直接抛（key 已 normalize，这里是第二道闸）。 */
  private Path resolve(String key) {
    String clean = StorageProperties.normalizeKey(key);
    Path file = root.resolve(clean).normalize();
    if (!file.startsWith(root)) {
      throw new IllegalArgumentException("对象键越界，禁止访问: " + key);
    }
    return file;
  }

  /** 前缀解析：空前缀 = 根目录；前缀本身可以是文件（返回其自身，由调用方判 isDirectory）。 */
  private Path resolveOrRoot(String prefix) {
    if (prefix.isBlank()) {
      return root;
    }
    return resolve(prefix);
  }
}
