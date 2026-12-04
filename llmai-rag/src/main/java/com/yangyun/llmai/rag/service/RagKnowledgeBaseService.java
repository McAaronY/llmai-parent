package com.yangyun.llmai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.db.entity.RagDocumentEntity;
import com.yangyun.llmai.common.db.entity.RagKnowledgeBaseEntity;
import com.yangyun.llmai.common.db.mapper.RagDocumentMapper;
import com.yangyun.llmai.common.db.mapper.RagKnowledgeBaseMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.embedding.EmbeddingClient;
import com.yangyun.llmai.rag.vector.QdrantClient;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

/**
 * 知识库管理服务：知识库 = 一个 Qdrant 集合。
 *
 * <p>约定：
 *
 * <ul>
 *   <li>编码 {@code code} 是业务主键（Agent 的 {@code rag-metadata.knowledge-bases} 写它），创建后不可修改；
 *   <li>集合名 = {@code llm.rag.qdrant.collection-prefix} + code，由服务端生成，避免前端把 Qdrant 结构写乱；
 *   <li>删除知识库 = 删 Qdrant 集合 + 逻辑删文档 + 逻辑删知识库（保留审计痕迹）。
 * </ul>
 */
public class RagKnowledgeBaseService {

  private static final Logger log = LoggerFactory.getLogger(RagKnowledgeBaseService.class);

  private final RagKnowledgeBaseMapper knowledgeBaseMapper;
  private final RagDocumentMapper documentMapper;
  private final QdrantClient qdrantClient;
  private final EmbeddingClient embeddingClient;
  private final RagProperties properties;

  public RagKnowledgeBaseService(
      RagKnowledgeBaseMapper knowledgeBaseMapper,
      RagDocumentMapper documentMapper,
      QdrantClient qdrantClient,
      EmbeddingClient embeddingClient,
      RagProperties properties) {
    this.knowledgeBaseMapper = knowledgeBaseMapper;
    this.documentMapper = documentMapper;
    this.qdrantClient = qdrantClient;
    this.embeddingClient = embeddingClient;
    this.properties = properties;
  }

  /** 全部未删除知识库（按创建时间倒序） */
  public List<RagDtos.KnowledgeBaseResponse> list() {
    return knowledgeBaseMapper
        .selectList(
            new LambdaQueryWrapper<RagKnowledgeBaseEntity>()
                .eq(RagKnowledgeBaseEntity::getDeleted, 0)
                .orderByDesc(RagKnowledgeBaseEntity::getId))
        .stream()
        .map(this::toResponse)
        .toList();
  }

  /** 全部启用的知识库（检索用，禁用/删除的不参与） */
  public List<RagKnowledgeBaseEntity> listActive() {
    return knowledgeBaseMapper.selectList(
        new LambdaQueryWrapper<RagKnowledgeBaseEntity>()
            .eq(RagKnowledgeBaseEntity::getDeleted, 0)
            .eq(RagKnowledgeBaseEntity::getStatus, "active")
            .orderByAsc(RagKnowledgeBaseEntity::getId));
  }

  /** 按编码取未删除的知识库；不存在返回 null */
  public RagKnowledgeBaseEntity findByCode(String code) {
    if (code == null || code.isBlank()) {
      return null;
    }
    return knowledgeBaseMapper.selectOne(
        new LambdaQueryWrapper<RagKnowledgeBaseEntity>()
            .eq(RagKnowledgeBaseEntity::getCode, code.trim().toLowerCase(Locale.ROOT))
            .eq(RagKnowledgeBaseEntity::getDeleted, 0)
            .last("limit 1"));
  }

  /** 按编码取「可写入」的知识库：不存在/已删除/已禁用都报业务错误 */
  public RagKnowledgeBaseEntity requireWritable(String code) {
    RagKnowledgeBaseEntity entity = findByCode(code);
    if (entity == null) {
      throw BusinessException.notFound("知识库不存在: " + code);
    }
    if (!"active".equals(entity.getStatus())) {
      throw BusinessException.badRequest("知识库已禁用，不能写入: " + code);
    }
    return entity;
  }

  /** 详情 */
  public RagDtos.KnowledgeBaseResponse detail(String code) {
    RagKnowledgeBaseEntity entity = findByCode(code);
    if (entity == null) {
      throw BusinessException.notFound("知识库不存在: " + code);
    }
    return toResponse(entity);
  }

  /** 新建知识库：先确保 Qdrant 集合存在（维度取当前 embedding 模型） */
  public RagDtos.KnowledgeBaseResponse create(RagDtos.CreateKnowledgeBaseRequest request) {
    String code = request.code().trim().toLowerCase(Locale.ROOT);
    // 注意：逻辑删除过的知识库仍然占着 uk_rag_knowledge_bases_code 唯一索引，
    // 所以这里必须连 deleted=1 的历史行一起查——否则重建同名知识库会撞唯一键报 500。
    RagKnowledgeBaseEntity existing = selectByCodeIncludingDeleted(code);
    if (existing != null && (existing.getDeleted() == null || existing.getDeleted() == 0)) {
      throw BusinessException.badRequest("知识库编码已存在: " + code);
    }
    int dimension = embeddingClient.dimension();
    String collection = collectionName(code);
    qdrantClient.ensureCollection(collection, dimension);

    RagKnowledgeBaseEntity entity;
    if (existing != null) {
      // 复活历史行（复用同一个 id 与集合名，旧文档已逻辑删除，不会污染检索）
      entity = existing;
      entity.setName(request.name().trim());
      entity.setDescription(request.description() == null ? "" : request.description().trim());
      entity.setCollection(collection);
      entity.setEmbeddingModel(embeddingClient.modelName());
      entity.setVectorSize(dimension);
      entity.setStatus("active");
      entity.setDeleted(0);
      entity.setUpdatedAt(new Date());
      knowledgeBaseMapper.updateById(entity);
      log.info(
          "♻️ 重建知识库（复用历史记录）: code={} id={} collection={} dimension={}",
          code,
          entity.getId(),
          collection,
          dimension);
    } else {
      entity = new RagKnowledgeBaseEntity();
      entity.setCode(code);
      entity.setName(request.name().trim());
      entity.setDescription(request.description() == null ? "" : request.description().trim());
      entity.setCollection(collection);
      entity.setEmbeddingModel(embeddingClient.modelName());
      entity.setVectorSize(dimension);
      entity.setStatus("active");
      entity.setDeleted(0);
      entity.setCreatedAt(new Date());
      entity.setUpdatedAt(new Date());
      knowledgeBaseMapper.insert(entity);
      log.info(
          "📚 新建知识库: code={} collection={} embedding={} dimension={}",
          code,
          collection,
          embeddingClient.modelName(),
          dimension);
    }
    return toResponse(entity);
  }

  /** 按编码查「含已逻辑删除」的知识库（建号时碰唯一键用） */
  private RagKnowledgeBaseEntity selectByCodeIncludingDeleted(String code) {
    return knowledgeBaseMapper.selectOne(
        new LambdaQueryWrapper<RagKnowledgeBaseEntity>()
            .eq(RagKnowledgeBaseEntity::getCode, code)
            .last("limit 1"));
  }

  /** 更新知识库（编码、集合、维度不可改） */
  public RagDtos.KnowledgeBaseResponse update(
      String code, RagDtos.UpdateKnowledgeBaseRequest request) {
    RagKnowledgeBaseEntity entity = findByCode(code);
    if (entity == null) {
      throw BusinessException.notFound("知识库不存在: " + code);
    }
    if (request.name() != null && !request.name().isBlank()) {
      entity.setName(request.name().trim());
    }
    if (request.description() != null) {
      entity.setDescription(request.description().trim());
    }
    if (request.status() != null && !request.status().isBlank()) {
      entity.setStatus(request.status());
    }
    entity.setUpdatedAt(new Date());
    knowledgeBaseMapper.updateById(entity);
    log.info("✏️ 更新知识库: code={} status={} name={}", code, entity.getStatus(), entity.getName());
    return toResponse(entity);
  }

  /** 删除知识库：删 Qdrant 集合 → 逻辑删文档 → 逻辑删知识库 */
  @Transactional
  public void delete(String code) {
    RagKnowledgeBaseEntity entity = findByCode(code);
    if (entity == null) {
      throw BusinessException.notFound("知识库不存在: " + code);
    }
    qdrantClient.deleteCollection(entity.getCollection());

    RagDocumentEntity docUpdate = new RagDocumentEntity();
    docUpdate.setStatus("deleted");
    docUpdate.setDeleted(1);
    docUpdate.setUpdatedAt(new Date());
    documentMapper.update(
        docUpdate,
        new LambdaQueryWrapper<RagDocumentEntity>()
            .eq(RagDocumentEntity::getKbId, entity.getId())
            .eq(RagDocumentEntity::getDeleted, 0));

    entity.setStatus("disabled");
    entity.setDeleted(1);
    entity.setUpdatedAt(new Date());
    knowledgeBaseMapper.updateById(entity);
    log.info("🗑️ 删除知识库: code={} collection={}", code, entity.getCollection());
  }

  /** 编码 → Qdrant 集合名 */
  public String collectionName(String code) {
    String prefix = properties.getQdrant().getCollectionPrefix();
    if (prefix == null) {
      prefix = "";
    }
    return prefix + code.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
  }

  /** 文档数 / 向量数统计（Qdrant 不可用时向量数记 0，不把列表接口拖挂） */
  private RagDtos.KnowledgeBaseResponse toResponse(RagKnowledgeBaseEntity entity) {
    long documentCount =
        documentMapper.selectCount(
            new LambdaQueryWrapper<RagDocumentEntity>()
                .eq(RagDocumentEntity::getKbId, entity.getId())
                .eq(RagDocumentEntity::getDeleted, 0));
    long vectorCount = 0;
    if (properties.isEnabled()) {
      try {
        vectorCount = qdrantClient.count(entity.getCollection());
      } catch (Exception e) {
        log.warn("⚠️ 统计向量数失败（知识库 {}）：{}", entity.getCode(), e.toString());
      }
    }
    return new RagDtos.KnowledgeBaseResponse(
        entity.getId(),
        entity.getCode(),
        entity.getName(),
        entity.getDescription(),
        entity.getCollection(),
        entity.getEmbeddingModel(),
        entity.getVectorSize(),
        entity.getStatus(),
        documentCount,
        vectorCount,
        entity.getCreatedAt(),
        entity.getUpdatedAt());
  }
}
