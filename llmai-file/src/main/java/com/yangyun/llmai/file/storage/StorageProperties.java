package com.yangyun.llmai.file.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 存储配置，前缀 {@code storage}。
 *
 * <p>{@code type=local} 时对象键直接拼在 {@code root} 下（默认进程工作目录，与 FILE_ROOT 同口径）； {@code type=minio} 时
 * {@code minio.*} 必填。所有项都可用环境变量覆盖 （{@code STORAGE_TYPE} / {@code MINIO_ENDPOINT} 等，Spring 宽松绑定）。
 */
@ConfigurationProperties(prefix = "storage")
public class StorageProperties {

  /** 存储类型：local（本地磁盘，默认）/ minio（S3 协议对象存储） */
  private String type = "local";

  /** local 类型的根目录（相对进程工作目录），与 FILE_ROOT 同口径 */
  private String root = "./";

  /** MinIO（S3 协议）连接配置，type=minio 时 endpoint/accessKey/secretKey/bucket 必填 */
  private Minio minio = new Minio();

  public String getType() {
    return type;
  }

  public void setType(String type) {
    this.type = type;
  }

  public String getRoot() {
    return root;
  }

  public void setRoot(String root) {
    this.root = root;
  }

  public Minio getMinio() {
    return minio;
  }

  public void setMinio(Minio minio) {
    this.minio = minio;
  }

  /** 是否启用了 MinIO。 */
  public boolean minioEnabled() {
    return "minio".equalsIgnoreCase(type == null ? "" : type.trim());
  }

  public static class Minio {
    /** 服务地址，如 http://host.docker.internal:9000（容器内连宿主机用 host.docker.internal） */
    private String endpoint = "";

    /** S3 访问密钥（Access Key） */
    private String accessKey = "";

    /** S3 私有密钥（Secret Key） */
    private String secretKey = "";

    /** 桶名；启动时不存在则自动创建（含 region 配置） */
    private String bucket = "llmai-files";

    /** region，默认 us-east-1（MinIO 单节点场景用默认值即可） */
    private String region = "us-east-1";

    /** 是否走 HTTPS（endpoint 已是 https:// 前缀时可不设） */
    private boolean secure = false;

    /** 默认内容类型（未提供时兜底，如图片目录的 text/plain 场景） */
    private String defaultContentType = "application/octet-stream";

    public String getEndpoint() {
      return endpoint;
    }

    public void setEndpoint(String endpoint) {
      this.endpoint = endpoint;
    }

    public String getAccessKey() {
      return accessKey;
    }

    public void setAccessKey(String accessKey) {
      this.accessKey = accessKey;
    }

    public String getSecretKey() {
      return secretKey;
    }

    public void setSecretKey(String secretKey) {
      this.secretKey = secretKey;
    }

    public String getBucket() {
      return bucket;
    }

    public void setBucket(String bucket) {
      this.bucket = bucket;
    }

    public String getRegion() {
      return region;
    }

    public void setRegion(String region) {
      this.region = region;
    }

    public boolean isSecure() {
      return secure;
    }

    public void setSecure(boolean secure) {
      this.secure = secure;
    }

    public String getDefaultContentType() {
      return defaultContentType;
    }

    public void setDefaultContentType(String defaultContentType) {
      this.defaultContentType = defaultContentType;
    }
  }

  /**
   * 校验对象键：只允许「相对路径」风格，拒绝空键、绝对路径、Windows 盘符与 {@code ..} 逃逸。
   *
   * @return 归一化后的 key（统一 / 分隔、去前导 /）
   * @throws IllegalArgumentException 非法键
   */
  public static String normalizeKey(String key) {
    String clean = key == null ? "" : key.trim().replace('\\', '/');
    while (clean.startsWith("/")) {
      clean = clean.substring(1);
    }
    if (clean.isEmpty()) {
      throw new IllegalArgumentException("对象键不能为空");
    }
    // 盘符写法（C:/xxx）拒绝
    if (clean.length() >= 2 && Character.isLetter(clean.charAt(0)) && clean.charAt(1) == ':') {
      throw new IllegalArgumentException("对象键不允许盘符前缀: " + key);
    }
    // 主要防线：.. 段逃逸
    for (String segment : clean.split("/")) {
      if (segment.equals("..")) {
        throw new IllegalArgumentException("对象键不允许包含 .. : " + key);
      }
    }
    return clean;
  }
}
