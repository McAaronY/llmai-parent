package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 文件上传记录表 file_records。
 *
 * <p>记录所有写入对象存储（MinIO）/ 本地文件服务的文件，便于审计与追踪：
 * 谁（uploader_id）、什么时间、从哪个业务入口（source）上传了什么对象（object_key）、多大。 删除采用逻辑删除（status=deleted），保留审计痕迹。
 */
@Data
@TableName("file_records")
public class FileRecordEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 对象键（存储内唯一相对路径，如 ai_image_files/img_xxx.png） */
  private String objectKey;

  /** 原始文件名（用户视角，不含路径） */
  private String fileName;

  /** 字节大小 */
  private Long size;

  /** MIME 类型 */
  private String contentType;

  /** 桶名（local 模式存 local） */
  private String bucket;

  /**
   * 来源入口： ai_chat_upload（/api/ai/chat 附件）/ ai_image_generate（出图工具）/ api_upload（/api/storage/upload
   * 管理接口）/ legacy_local（本地存量迁移）
   */
  private String source;

  /** 上传人用户ID（未登录入口为 0） */
  private Long uploaderId;

  /** 上传人用户名快照 */
  private String uploaderName;

  /** 状态：active / deleted */
  private String status;

  /** 备注（如会话 ID） */
  private String remark;

  private Date createdAt;

  private Date updatedAt;
}
