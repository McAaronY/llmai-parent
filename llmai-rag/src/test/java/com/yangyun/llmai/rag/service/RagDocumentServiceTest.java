package com.yangyun.llmai.rag.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.RagDocumentEntity;
import com.yangyun.llmai.common.db.entity.RagKnowledgeBaseEntity;
import com.yangyun.llmai.common.db.mapper.RagDocumentMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.file.storage.FileStorage;
import com.yangyun.llmai.rag.chunk.TextChunker;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.embedding.EmbeddingClient;
import com.yangyun.llmai.rag.vector.QdrantClient;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

/** 文档入库：切片→向量→写 Qdrant→落库，以及失败补偿。 */
@ExtendWith(MockitoExtension.class)
class RagDocumentServiceTest {

  @Mock private RagDocumentMapper documentMapper;
  @Mock private RagKnowledgeBaseService knowledgeBaseService;
  @Mock private QdrantClient qdrantClient;
  @Mock private EmbeddingClient embeddingClient;
  @Mock private ObjectProvider<FileStorage> fileStorageProvider;

  private RagProperties properties;
  private RagDocumentService service;

  @BeforeEach
  void setUp() {
    properties = new RagProperties();
    properties.getChunk().setSize(100);
    properties.getChunk().setOverlap(20);
    properties.getChunk().setMaxChunksPerDoc(50);
    properties.getEmbedding().setBatchSize(2);
    TextChunker chunker =
        new TextChunker(
            properties.getChunk().getSize(),
            properties.getChunk().getOverlap(),
            properties.getChunk().getMaxChunksPerDoc());
    service =
        new RagDocumentService(
            documentMapper,
            knowledgeBaseService,
            qdrantClient,
            embeddingClient,
            chunker,
            properties,
            fileStorageProvider);
  }

  @Test
  @DisplayName("入库成功：写入向量 + 返回切片数与字符数")
  void ingestWritesVectorsAndReturnsResult() {
    when(knowledgeBaseService.requireWritable("kb1")).thenReturn(kb());
    when(embeddingClient.dimension()).thenReturn(2);
    when(embeddingClient.embedAll(anyList()))
        .thenAnswer(
            invocation -> {
              List<String> batch = invocation.getArgument(0);
              return batch.stream().map(text -> new float[] {1f, 0f}).toList();
            });
    // insert 时模拟数据库自增回填
    doAnswer(
            invocation -> {
              RagDocumentEntity entity = invocation.getArgument(0);
              entity.setId(99L);
              return 1;
            })
        .when(documentMapper)
        .insert(any(RagDocumentEntity.class));

    String content = "第一段内容。".repeat(20) + "\n\n" + "第二段内容。".repeat(20);
    RagDtos.IngestResult result = service.ingestText("kb1", "员工手册", content, "text", "", 1L);

    assertThat(result.documentId()).isEqualTo(99L);
    assertThat(result.kbCode()).isEqualTo("kb1");
    // 两段各 120 字（>切片 100），按 80 步长硬切 → 每段 2 片，共 4 片
    assertThat(result.chunkCount()).isEqualTo(4);
    assertThat(result.charCount()).isEqualTo(content.length());

    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<QdrantClient.VectorPoint>> captor = ArgumentCaptor.forClass(List.class);
    verify(qdrantClient, org.mockito.Mockito.atLeastOnce())
        .upsert(eq("llmai_kb_kb1"), captor.capture());
    assertThat(captor.getAllValues()).isNotEmpty();
    QdrantClient.VectorPoint first = captor.getAllValues().getFirst().get(0);
    assertThat(first.payload()).containsEntry("doc_id", 99L).containsEntry("kb_code", "kb1");
    assertThat(first.payload()).containsKey("content");
  }

  @Test
  @DisplayName("写向量失败时回滚数据库记录，不留下空壳文档")
  void ingestCompensatesWhenVectorWriteFails() {
    when(knowledgeBaseService.requireWritable("kb1")).thenReturn(kb());
    when(embeddingClient.dimension()).thenReturn(2);
    when(embeddingClient.embedAll(anyList())).thenReturn(List.of(new float[] {1f, 0f}));
    doAnswer(
            invocation -> {
              RagDocumentEntity entity = invocation.getArgument(0);
              entity.setId(77L);
              return 1;
            })
        .when(documentMapper)
        .insert(any(RagDocumentEntity.class));
    org.mockito.Mockito.doThrow(new IllegalStateException("Qdrant 不可用"))
        .when(qdrantClient)
        .upsert(anyString(), anyList());

    assertThatThrownBy(() -> service.ingestText("kb1", "标题", "正文内容", "text", "", 1L))
        .isInstanceOf(IllegalStateException.class);
    verify(documentMapper).deleteById(77L);
  }

  @Test
  @DisplayName("正文为空 / 超过上限 / RAG 关闭都直接拒绝")
  void rejectsInvalidInput() {
    when(knowledgeBaseService.requireWritable("kb1")).thenReturn(kb());
    assertThatThrownBy(() -> service.ingestText("kb1", "标题", "  ", "text", "", 1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("正文不能为空");

    properties.getChunk().setMaxDocChars(10);
    assertThatThrownBy(() -> service.ingestText("kb1", "标题", "长".repeat(20), "text", "", 1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("超过上限");

    properties.setEnabled(false);
    assertThatThrownBy(() -> service.ingestText("kb1", "标题", "正文", "text", "", 1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("未启用");
  }

  @Test
  @DisplayName("删除文档：先删向量，再逻辑删记录")
  void deleteRemovesVectorsThenMarksDeleted() {
    RagDocumentEntity document = new RagDocumentEntity();
    document.setId(5L);
    document.setKbCode("kb1");
    document.setDeleted(0);
    when(documentMapper.selectById(5L)).thenReturn(document);
    when(knowledgeBaseService.findByCode("kb1")).thenReturn(kb());

    service.delete(5L);

    verify(qdrantClient).deleteByDocId("llmai_kb_kb1", 5L);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<RagDocumentEntity> captor = ArgumentCaptor.forClass(RagDocumentEntity.class);
    verify(documentMapper).updateById(captor.capture());
    assertThat(captor.getValue().getDeleted()).isEqualTo(1);
  }

  @Test
  @DisplayName("不存在的文档删除报 404")
  void deleteMissingDocument() {
    when(documentMapper.selectById(any())).thenReturn(null);
    assertThatThrownBy(() -> service.delete(1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("文档不存在");
  }

  @Test
  @DisplayName("非纯文本文件按文件键入库时给出可读提示")
  void rejectsBinaryFile() {
    assertThatThrownBy(() -> service.ingestFile("kb1", "简历", "uploads/a.pdf", 1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("暂不支持解析");
    verify(fileStorageProvider, never()).getIfAvailable();
  }

  private static RagKnowledgeBaseEntity kb() {
    RagKnowledgeBaseEntity entity = new RagKnowledgeBaseEntity();
    entity.setId(1L);
    entity.setCode("kb1");
    entity.setCollection("llmai_kb_kb1");
    entity.setStatus("active");
    entity.setDeleted(0);
    return entity;
  }
}
