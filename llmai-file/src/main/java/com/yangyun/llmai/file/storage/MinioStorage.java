package com.yangyun.llmai.file.storage;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.Item;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MinIO 对象存储实现（S3 协议）。
 *
 * <p>与本地磁盘的语义对齐：同 key 覆盖写、不存在读返回 null、删除幂等。 桶在首次装配时确保存在，避免运行期才暴露桶缺失。
 *
 * <p>对象键由 {@link StorageProperties#normalizeKey} 校验后传入，这里不再重复做路径防御。
 */
public class MinioStorage implements FileStorage {

  private static final Logger log = LoggerFactory.getLogger(MinioStorage.class);

  private final MinioClient client;
  private final String bucket;
  private final String defaultContentType;

  public MinioStorage(MinioClient client, String bucket, String defaultContentType) {
    this.client = client;
    this.bucket = bucket;
    this.defaultContentType =
        defaultContentType == null || defaultContentType.isBlank()
            ? "application/octet-stream"
            : defaultContentType;
  }

  /** 确保桶存在。装配时调用一次（region 已在 MinioClient 构建时设置）。 */
  public void ensureBucket() {
    try {
      boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
      if (!exists) {
        client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        log.info("📦 MinIO 桶已自动创建: {}", bucket);
      }
      log.info("📦 MinIO 桶就绪: bucket={}", bucket);
    } catch (Exception e) {
      throw new IllegalStateException("MinIO 桶初始化失败（bucket=" + bucket + "）: " + e.getMessage(), e);
    }
  }

  @Override
  public String type() {
    return "minio";
  }

  @Override
  public long put(String key, byte[] data, String contentType) {
    String type = contentType == null || contentType.isBlank() ? defaultContentType : contentType;
    try (InputStream in = new ByteArrayInputStream(data)) {
      client.putObject(
          PutObjectArgs.builder().bucket(bucket).object(key).stream(in, data.length, -1)
              .contentType(type)
              .build());
      log.info("📤 对象写入 MinIO: {} ({}B, {})", key, data.length, type);
      return data.length;
    } catch (Exception e) {
      throw new StorageAccessException("写入对象失败: " + key, e);
    }
  }

  @Override
  public byte[] get(String key) {
    try (GetObjectResponse response =
        client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build())) {
      byte[] bytes = response.readAllBytes();
      log.debug("📥 对象读取 MinIO: {} ({}B)", key, bytes.length);
      return bytes;
    } catch (ErrorResponseException e) {
      if (e.errorResponse().code().equals("NoSuchKey")) {
        return null;
      }
      throw new StorageAccessException("读取对象失败: " + key, e);
    } catch (Exception e) {
      throw new StorageAccessException("读取对象失败: " + key, e);
    }
  }

  @Override
  public boolean exists(String key) {
    try {
      client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
      return true;
    } catch (ErrorResponseException e) {
      return !e.errorResponse().code().equals("NoSuchKey");
    } catch (Exception e) {
      log.warn("查询对象状态失败: {} ({})", key, e.toString());
      return false;
    }
  }

  @Override
  public void delete(String key) {
    try {
      client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
      log.info("🗑️ 对象已删除: {}", key);
    } catch (Exception e) {
      // 删除幂等：对象本就不存在也算成功；其他异常才算失败
      if (e instanceof ErrorResponseException resp
          && resp.errorResponse().code().equals("NoSuchKey")) {
        return;
      }
      throw new StorageAccessException("删除对象失败: " + key, e);
    }
  }

  @Override
  public ObjectMeta metadata(String key) {
    try {
      StatObjectResponse stat =
          client.statObject(StatObjectArgs.builder().bucket(bucket).object(key).build());
      return new ObjectMeta(
          key, stat.size(), stat.contentType(), parseInstant(stat.lastModified()));
    } catch (ErrorResponseException e) {
      if (e.errorResponse().code().equals("NoSuchKey")) {
        return null;
      }
      throw new StorageAccessException("查询对象元信息失败: " + key, e);
    } catch (Exception e) {
      throw new StorageAccessException("查询对象元信息失败: " + key, e);
    }
  }

  @Override
  public List<ObjectMeta> list(String prefix, int maxKeys) {
    String cleanPrefix = prefix == null ? "" : prefix;
    List<ObjectMeta> items = new ArrayList<>();
    try {
      Iterable<Result<Item>> results =
          client.listObjects(
              ListObjectsArgs.builder().bucket(bucket).prefix(cleanPrefix).recursive(true).build());
      for (Result<Item> result : results) {
        if (items.size() >= maxKeys) {
          break;
        }
        Item item = result.get();
        if (item.size() <= 0) {
          continue; // 跳过“目录占位”对象
        }
        items.add(
            new ObjectMeta(
                item.objectName(),
                item.size(),
                contentTypeOf(item),
                parseInstant(item.lastModified())));
      }
      return items;
    } catch (Exception e) {
      throw new StorageAccessException("列举对象失败: " + cleanPrefix, e);
    }
  }

  /** 把 MinIO 返回的 ZonedDateTime 转成 Instant（null 安全）。 */
  private static Instant parseInstant(ZonedDateTime zdt) {
    return zdt == null ? Instant.EPOCH : zdt.toInstant();
  }

  private static String contentTypeOf(Item item) {
    // list 结果不带 contentType，按扩展名兜底
    String name = item.objectName().toLowerCase(Locale.ROOT);
    if (name.endsWith(".png")) return "image/png";
    if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
    if (name.endsWith(".gif")) return "image/gif";
    if (name.endsWith(".webp")) return "image/webp";
    return "application/octet-stream";
  }

  /** 存储访问异常（MinIO 连接失败 / 权限错误 / 桶缺失等）。 由调用方决定降级策略（如图片读取回退本地磁盘）。 */
  public static class StorageAccessException extends RuntimeException {
    public StorageAccessException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
