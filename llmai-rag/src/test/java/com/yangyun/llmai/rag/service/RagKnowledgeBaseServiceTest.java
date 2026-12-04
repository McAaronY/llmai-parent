package com.yangyun.llmai.rag.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.RagDocumentEntity;
import com.yangyun.llmai.common.db.entity.RagKnowledgeBaseEntity;
import com.yangyun.llmai.common.db.mapper.RagDocumentMapper;
import com.yangyun.llmai.common.db.mapper.RagKnowledgeBaseMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.embedding.EmbeddingClient;
import com.yangyun.llmai.rag.vector.QdrantClient;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 知识库管理：编码唯一、集合命名、状态校验与删除联动。 */
@ExtendWith(MockitoExtension.class)
class RagKnowledgeBaseServiceTest {

  @Mock private RagKnowledgeBaseMapper knowledgeBaseMapper;
  @Mock private RagDocumentMapper documentMapper;
  @Mock private QdrantClient qdrantClient;
  @Mock private EmbeddingClient embeddingClient;

  private RagProperties properties;
  private RagKnowledgeBaseService service;

  @BeforeEach
  void setUp() {
    properties = new RagProperties();
    service =
        new RagKnowledgeBaseService(
            knowledgeBaseMapper, documentMapper, qdrantClient, embeddingClient, properties);
  }

  @Test
  @DisplayName("集合名 = 前缀 + code（非法字符转下划线）")
  void collectionNameUsesPrefix() {
    assertThat(service.collectionName("finance-glossary")).isEqualTo("llmai_kb_finance-glossary");
    assertThat(service.collectionName("Bad.Code")).isEqualTo("llmai_kb_bad_code");
  }

  @Test
  @DisplayName("新建知识库：建 Qdrant 集合 + 记录 embedding 模型与维度")
  void createEnsuresCollection() {
    when(knowledgeBaseMapper.selectOne(any())).thenReturn(null);
    when(embeddingClient.dimension()).thenReturn(512);
    when(embeddingClient.modelName()).thenReturn("local-hash-512");
    doAnswer(
            invocation -> {
              RagKnowledgeBaseEntity entity = invocation.getArgument(0);
              entity.setId(10L);
              return 1;
            })
        .when(knowledgeBaseMapper)
        .insert(any(RagKnowledgeBaseEntity.class));
    when(documentMapper.selectCount(any())).thenReturn(0L);
    when(qdrantClient.count(anyString())).thenReturn(0L);

    RagDtos.KnowledgeBaseResponse response =
        service.create(new RagDtos.CreateKnowledgeBaseRequest("demo", "演示知识库", "说明"));

    verify(qdrantClient).ensureCollection("llmai_kb_demo", 512);
    assertThat(response.code()).isEqualTo("demo");
    assertThat(response.collection()).isEqualTo("llmai_kb_demo");
    assertThat(response.vectorSize()).isEqualTo(512);
    assertThat(response.embeddingModel()).isEqualTo("local-hash-512");
    assertThat(response.status()).isEqualTo("active");
  }

  @Test
  @DisplayName("编码重复直接拒绝，不建集合")
  void createRejectsDuplicateCode() {
    when(knowledgeBaseMapper.selectOne(any())).thenReturn(existing("demo"));

    assertThatThrownBy(
            () -> service.create(new RagDtos.CreateKnowledgeBaseRequest("demo", "重复", null)))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已存在");
    verify(qdrantClient, never()).ensureCollection(anyString(), anyInt());
  }

  @Test
  @DisplayName("逻辑删除后重建同名知识库：复用历史行，不撞唯一键")
  void createRevivesSoftDeletedKnowledgeBase() {
    RagKnowledgeBaseEntity deleted = existing("demo");
    deleted.setDeleted(1);
    deleted.setStatus("disabled");
    when(knowledgeBaseMapper.selectOne(any())).thenReturn(deleted);
    when(embeddingClient.dimension()).thenReturn(512);
    when(embeddingClient.modelName()).thenReturn("local-hash-512");
    when(documentMapper.selectCount(any())).thenReturn(0L);
    when(qdrantClient.count(anyString())).thenReturn(0L);

    RagDtos.KnowledgeBaseResponse response =
        service.create(new RagDtos.CreateKnowledgeBaseRequest("demo", "重建知识库", "说明"));

    verify(knowledgeBaseMapper, never()).insert(any(RagKnowledgeBaseEntity.class));
    verify(knowledgeBaseMapper).updateById(any(RagKnowledgeBaseEntity.class));
    assertThat(response.name()).isEqualTo("重建知识库");
    assertThat(response.status()).isEqualTo("active");
    assertThat(deleted.getDeleted()).isZero();
  }

  @Test
  @DisplayName("禁用/不存在的知识库不能写入")
  void requireWritableChecksStatus() {
    when(knowledgeBaseMapper.selectOne(any())).thenReturn(null);
    assertThatThrownBy(() -> service.requireWritable("missing"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不存在");

    RagKnowledgeBaseEntity disabled = existing("demo");
    disabled.setStatus("disabled");
    when(knowledgeBaseMapper.selectOne(any())).thenReturn(disabled);
    assertThatThrownBy(() -> service.requireWritable("demo"))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已禁用");
  }

  @Test
  @DisplayName("删除知识库：删 Qdrant 集合 + 逻辑删文档和知识库")
  void deleteRemovesCollectionAndSoftDeletes() {
    when(knowledgeBaseMapper.selectOne(any())).thenReturn(existing("demo"));

    service.delete("demo");

    verify(qdrantClient).deleteCollection("llmai_kb_demo");
    verify(documentMapper).update(any(RagDocumentEntity.class), any());
    verify(knowledgeBaseMapper).updateById(any(RagKnowledgeBaseEntity.class));
  }

  @Test
  @DisplayName("列表接口在 Qdrant 不可用时仍返回知识库（向量数记 0）")
  void listSurvivesQdrantOutage() {
    when(knowledgeBaseMapper.selectList(any())).thenReturn(List.of(existing("demo")));
    when(documentMapper.selectCount(any())).thenReturn(2L);
    when(qdrantClient.count(anyString())).thenThrow(new IllegalStateException("Qdrant 不可用"));

    List<RagDtos.KnowledgeBaseResponse> list = service.list();

    assertThat(list).hasSize(1);
    assertThat(list.get(0).documentCount()).isEqualTo(2);
    assertThat(list.get(0).vectorCount()).isZero();
  }

  private static RagKnowledgeBaseEntity existing(String code) {
    RagKnowledgeBaseEntity entity = new RagKnowledgeBaseEntity();
    entity.setId(10L);
    entity.setCode(code);
    entity.setName("演示");
    entity.setDescription("");
    entity.setCollection("llmai_kb_" + code);
    entity.setEmbeddingModel("local-hash-512");
    entity.setVectorSize(512);
    entity.setStatus("active");
    entity.setDeleted(0);
    return entity;
  }
}
