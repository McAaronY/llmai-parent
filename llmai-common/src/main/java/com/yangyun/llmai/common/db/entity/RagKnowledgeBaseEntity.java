package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 知识库表 rag_knowledge_bases。
 *
 * <p>一个知识库 = 一个 Qdrant collection：{@code code} 是业务唯一标识（Agent 的 {@code rag-metadata.knowledge-bases}
 * 里写的就是它），{@code collection} 是 Qdrant 里的集合名。 删除采用逻辑删除（{@code deleted=1}），保留审计痕迹。
 */
@Data
@TableName("rag_knowledge_bases")
public class RagKnowledgeBaseEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 业务唯一编码（小写字母/数字/中划线，如 finance-glossary） */
  private String code;

  /** 展示名 */
  private String name;

  /** 知识库说明（给管理员看） */
  private String description;

  /** Qdrant 集合名 */
  private String collection;

  /** 向量化使用的 embedding 模型名（审计用，切换模型需重建集合） */
  private String embeddingModel;

  /** 向量维度（必须与 embedding 模型一致） */
  private Integer vectorSize;

  /** 状态：active / disabled */
  private String status;

  private Date createdAt;

  private Date updatedAt;

  /** 逻辑删除：0 正常 / 1 已删除 */
  private Integer deleted;
}
