package com.yangyun.llmai.file.storage;

import io.minio.MinioClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 存储装配：按 {@code storage.type} 选择实现。
 *
 * <p>{@code local}（默认）：直接返回 {@link #localFileStorage}； {@code minio}：创建 {@link MinioStorage} 并标
 * {@code @Primary}， 注入 {@code FileStorage} 处一律拿到 MinIO 实现；{@link LocalFileStorage} Bean 始终存在，
 * 供需要「MinIO 读不到时回退本地存量」的调用方显式按类型注入（如 AI 图片兼容 32 张存量图）。
 */
@Configuration
@EnableConfigurationProperties(StorageProperties.class)
public class StorageConfig {

  private static final Logger log = LoggerFactory.getLogger(StorageConfig.class);

  /** 本地磁盘实现：始终创建。local 模式下它就是主存储；minio 模式下供存量文件回退读取。 */
  @Bean
  public LocalFileStorage localFileStorage(StorageProperties props) {
    return new LocalFileStorage(props);
  }

  /** 主存储：按 storage.type 选择。 */
  @Bean
  @Primary
  public FileStorage fileStorage(StorageProperties props, LocalFileStorage localFileStorage) {
    if (!props.minioEnabled()) {
      log.info("📦 文件存储模式: local（root={}）", props.getRoot());
      return localFileStorage;
    }
    StorageProperties.Minio minio = props.getMinio();
    if (minio.getEndpoint() == null
        || minio.getEndpoint().isBlank()
        || minio.getAccessKey() == null
        || minio.getAccessKey().isBlank()
        || minio.getSecretKey() == null
        || minio.getSecretKey().isBlank()
        || minio.getBucket() == null
        || minio.getBucket().isBlank()) {
      throw new IllegalStateException(
          "storage.type=minio 时 storage.minio.endpoint/accessKey/secretKey/bucket 均必填");
    }
    MinioClient.Builder clientBuilder =
        MinioClient.builder()
            .endpoint(minio.getEndpoint().trim())
            .credentials(minio.getAccessKey().trim(), minio.getSecretKey().trim());
    if (minio.getRegion() != null && !minio.getRegion().isBlank()) {
      clientBuilder.region(minio.getRegion().trim());
    }
    MinioClient client = clientBuilder.build();
    MinioStorage storage =
        new MinioStorage(client, minio.getBucket().trim(), minio.getDefaultContentType());
    storage.ensureBucket();
    log.info("📦 文件存储模式: minio（endpoint={} bucket={}）", minio.getEndpoint(), minio.getBucket());
    return storage;
  }
}
