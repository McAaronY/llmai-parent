package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 知识库文档表 rag_documents。
 *
 * <p>一行 = 一份入库文档。切片后的正文与向量存在 Qdrant 里，payload 通过 {@code doc_id} 关联本表； 删除文档时同时删向量 + 逻辑删本行。
 */
@Data
@TableName("rag_documents")
public class RagDocumentEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 归属知识库ID（rag_knowledge_bases.id） */
  private Long kbId;

  /** 知识库编码快照（便于检索链路直接按 code 定位集合） */
  private String kbCode;

  /** 文档标题（回喂给大模型时作为出处） */
  private String title;

  /** 来源类型：text / file / url */
  private String sourceType;

  /** 来源标识（文件对象键 / URL；纯文本入库为空串） */
  private String sourceKey;

  /** 切片数量 */
  private Integer chunkCount;

  /** 正文字符数 */
  private Integer charCount;

  /** 状态：active / deleted */
  private String status;

  /** 入库人用户ID（未登录/系统任务为 0） */
  private Long createdBy;

  private Date createdAt;

  private Date updatedAt;

  /** 逻辑删除：0 正常 / 1 已删除 */
  private Integer deleted;
}
