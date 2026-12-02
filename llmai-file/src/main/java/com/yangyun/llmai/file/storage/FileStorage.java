package com.yangyun.llmai.file.storage;

import java.time.Instant;

/**
 * 文件存储抽象：本地磁盘与 MinIO（S3 协议）共用这一套接口。
 *
 * <p><b>为什么有这一层</b>：业务侧（AI 出图、聊天上传、文件管理接口）只依赖接口，不关心底层是本地盘 还是对象存储；存储类型由 {@code storage.type}
 * 配置切换（{@code local} / {@code minio}）。
 *
 * <p><b>可替换性</b>：MinioStorage 走的是 S3 协议，以后换 Cloudflare R2 / AWS S3 等 S3 兼容服务 只需改 endpoint
 * 配置、零代码；换阿里云 OSS 等非 S3 服务时按本接口新增一个实现类即可， 业务代码不动。
 *
 * <p>对象键（key）统一为「相对路径」风格，如 {@code ai_image_files/img_xxx.png}，禁止包含 {@code ..}。
 */
public interface FileStorage {

  /** 存储类型标识，用于日志与接口展示：local / minio */
  String type();

  /**
   * 写入对象（同 key 覆盖写）。
   *
   * @param key 对象键（相对路径）
   * @param data 文件字节
   * @param contentType MIME 类型，可为空（按默认值处理）
   * @return 写入字节数
   */
  long put(String key, byte[] data, String contentType);

  /** 读取对象全文；不存在返回 null。 */
  byte[] get(String key);

  /** 对象是否存在。 */
  boolean exists(String key);

  /** 删除对象；不存在时静默成功（幂等）。 */
  void delete(String key);

  /** 对象元信息（不存在返回 null）。 */
  ObjectMeta metadata(String key);

  /**
   * 列出指定前缀下的对象（递归）。
   *
   * @param prefix 前缀（空串 = 全部）
   * @param maxKeys 数量上限（防御性约束，超出截断）
   */
  java.util.List<ObjectMeta> list(String prefix, int maxKeys);

  /** 对象元信息。 */
  record ObjectMeta(String key, long size, String contentType, Instant lastModified) {}
}
