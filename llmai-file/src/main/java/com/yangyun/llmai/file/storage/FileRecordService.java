package com.yangyun.llmai.file.storage;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.yangyun.llmai.common.db.entity.FileRecordEntity;
import com.yangyun.llmai.common.db.mapper.FileRecordMapper;
import java.util.Date;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 文件上传记录服务：每次写入 / 删除对象存储（或本地文件服务）后落一条 {@code file_records} 审计记录。
 *
 * <p><b>容错原则</b>：记录落库失败只记 ERROR 日志、不抛出——文件本体写入成功是主流程， 审计缺失不应把一次出图 / 聊天上传搞成失败。
 *
 * <p>唯一键 {@code object_key} 冲突（同名对象覆盖写）时更新原记录而不重复插入。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileRecordService {

  /** 来源：/api/ai/chat 附件上传 */
  public static final String SOURCE_AI_CHAT = "ai_chat_upload";

  /** 来源：出图工具生成 */
  public static final String SOURCE_AI_IMAGE = "ai_image_generate";

  /** 来源：/api/storage/upload 管理接口 */
  public static final String SOURCE_API_UPLOAD = "api_upload";

  /** 来源：本地存量迁移 */
  public static final String SOURCE_LEGACY = "legacy_local";

  private final FileRecordMapper fileRecordMapper;

  /**
   * 记录一次上传（object_key 冲突时更新原记录）。
   *
   * @param objectKey 对象键
   * @param fileName 原始文件名
   * @param size 字节大小
   * @param contentType MIME（可空）
   * @param bucket 桶名（local 模式传 local）
   * @param source 来源（见 SOURCE_* 常量）
   * @param uploaderId 上传人ID（未登录传 null，存 0）
   * @param uploaderName 上传人用户名（可空）
   * @param remark 备注（可空）
   */
  public void recordUpload(
      String objectKey,
      String fileName,
      long size,
      String contentType,
      String bucket,
      String source,
      Long uploaderId,
      String uploaderName,
      String remark) {
    FileRecordEntity entity = new FileRecordEntity();
    entity.setObjectKey(objectKey);
    entity.setFileName(fileName);
    entity.setSize(size);
    entity.setContentType(contentType);
    entity.setBucket(bucket);
    entity.setSource(source);
    entity.setUploaderId(uploaderId == null ? 0L : uploaderId);
    entity.setUploaderName(uploaderName);
    entity.setStatus("active");
    entity.setRemark(remark);
    try {
      fileRecordMapper.insert(entity);
    } catch (Exception first) {
      // 唯一键冲突（覆盖写同名对象）→ 更新原记录；其他异常直接放弃（不重试，避免掩盖真实错误）
      try {
        int updated =
            fileRecordMapper.update(
                null,
                new LambdaUpdateWrapper<FileRecordEntity>()
                    .eq(FileRecordEntity::getObjectKey, objectKey)
                    .set(FileRecordEntity::getFileName, fileName)
                    .set(FileRecordEntity::getSize, size)
                    .set(FileRecordEntity::getContentType, contentType)
                    .set(FileRecordEntity::getBucket, bucket)
                    .set(FileRecordEntity::getStatus, "active")
                    .set(FileRecordEntity::getUpdatedAt, new Date()));
        if (updated == 0) {
          log.error("⚠️ 上传记录写入失败（更新也失败）: {} {}", objectKey, first.toString());
        }
      } catch (Exception retry) {
        log.error("⚠️ 上传记录写入失败: {} {}", objectKey, retry.toString());
      }
    }
    log.info(
        "📝 上传记录已落库: key={} source={} uploader={} size={}",
        objectKey,
        source,
        uploaderName == null ? "anonymous" : uploaderName,
        size);
  }

  /** 逻辑删除（保留审计痕迹，status → deleted）。 */
  public void recordDeleted(String objectKey, Long operatorId, String operatorName) {
    try {
      fileRecordMapper.update(
          null,
          new LambdaUpdateWrapper<FileRecordEntity>()
              .eq(FileRecordEntity::getObjectKey, objectKey)
              .set(FileRecordEntity::getStatus, "deleted")
              .set(FileRecordEntity::getRemark, "deleted_by=" + safeName(operatorId, operatorName))
              .set(FileRecordEntity::getUpdatedAt, new Date()));
    } catch (Exception e) {
      log.error("⚠️ 删除记录更新失败: {} {}", objectKey, e.toString());
    }
  }

  private static String safeName(Long operatorId, String operatorName) {
    String name =
        operatorName == null || operatorName.isBlank()
            ? (operatorId == null ? "unknown" : "user_" + operatorId)
            : operatorName;
    return name.toLowerCase(Locale.ROOT);
  }

  /** 按对象键查活跃记录（不存在返回 null）。 */
  public FileRecordEntity findActive(String objectKey) {
    return fileRecordMapper.selectOne(
        new LambdaQueryWrapper<FileRecordEntity>()
            .eq(FileRecordEntity::getObjectKey, objectKey)
            .eq(FileRecordEntity::getStatus, "active"));
  }
}
