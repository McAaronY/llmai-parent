package com.yangyun.llmai.file.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 本地文件存储与对象键归一化的边界测试。
 *
 * <p>重点：{@code ..} 与绝对路径的键必须被拒绝（防路径穿越）， 同 key 覆盖写、不存在读返回 null、删除幂等。
 */
@DisplayName("本地文件存储：读写删与路径穿越防线")
class LocalFileStorageTest {

  @TempDir Path tempDir;

  private LocalFileStorage storage;

  @BeforeEach
  void setUp() {
    StorageProperties props = new StorageProperties();
    props.setRoot(tempDir.toString());
    storage = new LocalFileStorage(props);
  }

  @Test
  @DisplayName("写入后读回一致，元信息带大小")
  void putAndGetRoundTrip() {
    byte[] data = "hello".getBytes();
    long size = storage.put("docs/a.txt", data, "text/plain");

    assertThat(size).isEqualTo(5);
    assertThat(storage.get("docs/a.txt")).isEqualTo(data);
    assertThat(storage.exists("docs/a.txt")).isTrue();
    assertThat(storage.metadata("docs/a.txt").size()).isEqualTo(5);
  }

  @Test
  @DisplayName("同 key 覆盖写：内容被替换")
  void putOverwritesSameKey() {
    storage.put("x.txt", "v1".getBytes(), null);
    storage.put("x.txt", "v2".getBytes(), null);
    assertThat(storage.get("x.txt")).isEqualTo("v2".getBytes());
  }

  @Test
  @DisplayName("不存在的 key：get 返回 null、exists 为 false、metadata 为 null")
  void missingKeyReturnsNull() {
    assertThat(storage.get("nope.txt")).isNull();
    assertThat(storage.exists("nope.txt")).isFalse();
    assertThat(storage.metadata("nope.txt")).isNull();
  }

  @Test
  @DisplayName("删除幂等：存在删掉、不存在不抛")
  void deleteIsIdempotent() {
    storage.put("d.txt", "x".getBytes(), null);
    storage.delete("d.txt");
    assertThat(storage.exists("d.txt")).isFalse();
    storage.delete("d.txt"); // 再删一次也不抛
  }

  @Test
  @DisplayName("list 按前缀递归收集，跳过目录")
  void listByPrefix() {
    storage.put("a/1.txt", "1".getBytes(), null);
    storage.put("a/sub/2.txt", "22".getBytes(), null);
    storage.put("b/3.txt", "333".getBytes(), null);

    List<FileStorage.ObjectMeta> items = storage.list("a/", 100);
    assertThat(items).hasSize(2);
    assertThat(items).extracting(FileStorage.ObjectMeta::key).contains("a/1.txt", "a/sub/2.txt");
  }

  @Test
  @DisplayName("list 达到 maxKeys 后截断")
  void listRespectsMaxKeys() {
    storage.put("p/1.txt", "1".getBytes(), null);
    storage.put("p/2.txt", "2".getBytes(), null);
    storage.put("p/3.txt", "3".getBytes(), null);
    assertThat(storage.list("p/", 2)).hasSize(2);
  }

  @Test
  @DisplayName("对象键越界（../）：put/get 都拒绝，防止写出根目录")
  void pathTraversalRejected() {
    assertThatThrownBy(() -> storage.put("../escape.txt", "x".getBytes(), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> storage.get("../../etc/passwd"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  // ==================== 对象键归一化 ====================

  @Test
  @DisplayName("normalizeKey：去首尾斜杠、反斜杠归一、拒绝 .. 与盘符")
  void normalizeKeyRules() {
    assertThat(StorageProperties.normalizeKey("a/b.txt")).isEqualTo("a/b.txt");
    assertThat(StorageProperties.normalizeKey("/a/b.txt")).isEqualTo("a/b.txt");
    assertThat(StorageProperties.normalizeKey("a\\b.txt")).isEqualTo("a/b.txt");

    assertThatThrownBy(() -> StorageProperties.normalizeKey("a/../b"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StorageProperties.normalizeKey("../a"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StorageProperties.normalizeKey("C:/x"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StorageProperties.normalizeKey(""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StorageProperties.normalizeKey("   "))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
