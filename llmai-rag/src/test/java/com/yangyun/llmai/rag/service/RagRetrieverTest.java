package com.yangyun.llmai.rag.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.RagKnowledgeBaseEntity;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.embedding.EmbeddingClient;
import com.yangyun.llmai.rag.vector.QdrantClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** 检索服务：知识库解析、结果合并排序、上下文拼装与失败降级。 */
@ExtendWith(MockitoExtension.class)
class RagRetrieverTest {

  @Mock private RagKnowledgeBaseService knowledgeBaseService;
  @Mock private QdrantClient qdrantClient;
  @Mock private EmbeddingClient embeddingClient;

  private RagProperties properties;
  private RagRetriever retriever;

  @BeforeEach
  void setUp() {
    properties = new RagProperties();
    retriever = new RagRetriever(knowledgeBaseService, qdrantClient, embeddingClient, properties);
  }

  @Test
  @DisplayName("从 rag-metadata 解析知识库编码：列表/逗号字符串/缺省")
  void parsesKnowledgeBasesFromMetadata() {
    assertThat(RagRetriever.knowledgeBasesOf(Map.of("knowledge-bases", List.of("KB1", " kb2 "))))
        .containsExactly("kb1", "kb2");
    assertThat(RagRetriever.knowledgeBasesOf(Map.of("knowledgeBases", "kb1, kb2;kB3")))
        .containsExactly("kb1", "kb2", "kb3");
    assertThat(RagRetriever.knowledgeBasesOf(Map.of("description", "无知识库"))).isEmpty();
    // YAML list 绑定到 Map<String,Object> 时会变成 {0=..., 1=...} 的索引键形式，也必须能解析
    assertThat(
            RagRetriever.knowledgeBasesOf(
                Map.of("knowledge-bases", Map.of("0", "kb1", "1", "KB2"))))
        .containsExactly("kb1", "kb2");
    assertThat(RagRetriever.knowledgeBasesOf(null)).isEmpty();
  }

  @Test
  @DisplayName("rag-metadata 里 auto-inject=false 表示该 Agent 不自动注入")
  void detectsAutoInjectDisabled() {
    assertThat(RagRetriever.autoInjectDisabled(Map.of("auto-inject", false))).isTrue();
    assertThat(RagRetriever.autoInjectDisabled(Map.of("autoInject", "false"))).isTrue();
    assertThat(RagRetriever.autoInjectDisabled(Map.of("autoInject", true))).isFalse();
    assertThat(RagRetriever.autoInjectDisabled(Map.of())).isFalse();
  }

  @Test
  @DisplayName("多知识库命中合并后按相似度倒序，并按 topK 截断")
  void searchMergesAndSortsHits() {
    when(knowledgeBaseService.findByCode("kb1")).thenReturn(kb("kb1"));
    when(knowledgeBaseService.findByCode("kb2")).thenReturn(kb("kb2"));
    when(embeddingClient.embed("年假")).thenReturn(new float[] {1f, 0f});
    when(qdrantClient.collectionExists("llmai_kb_kb1")).thenReturn(true);
    when(qdrantClient.collectionExists("llmai_kb_kb2")).thenReturn(true);
    when(qdrantClient.search(anyString(), any(), anyInt(), anyDouble()))
        .thenReturn(List.of(point("p1", 0.5, "kb1 命中")))
        .thenReturn(List.of(point("p2", 0.9, "kb2 命中")));

    List<RagDtos.SearchHit> hits = retriever.search(List.of("kb1", "kb2"), "年假", 2, 0.0);

    assertThat(hits).hasSize(2);
    assertThat(hits.get(0).id()).isEqualTo("p2");
    assertThat(hits.get(0).score()).isEqualTo(0.9);
    assertThat(hits.get(1).id()).isEqualTo("p1");
  }

  @Test
  @DisplayName("没有知识库/知识库禁用时不检索")
  void skipsWhenNoUsableKnowledgeBase() {
    when(knowledgeBaseService.findByCode("kb1")).thenReturn(null);

    assertThat(retriever.search(List.of("kb1"), "年假", null, null)).isEmpty();
  }

  @Test
  @DisplayName("RAG 关闭时直接返回空，不调用 embedding")
  void disabledReturnsEmpty() {
    properties.setEnabled(false);
    assertThat(retriever.search(List.of("kb1"), "年假", null, null)).isEmpty();
  }

  @Test
  @DisplayName("向量库不可用时检索返回空，不抛异常（默认 fail-fast=false）")
  void vectorStoreFailureIsSwallowed() {
    when(knowledgeBaseService.findByCode("kb1")).thenReturn(kb("kb1"));
    when(embeddingClient.embed(anyString()))
        .thenThrow(new IllegalStateException("embedding 服务不可用"));

    assertThat(retriever.search(List.of("kb1"), "年假", null, null)).isEmpty();
  }

  @Test
  @DisplayName("上下文块带出处与相似度，并按长度上限省略")
  void contextBlockFormatsAndTruncates() {
    properties.setMaxInjectChars(200);
    when(knowledgeBaseService.findByCode("kb1")).thenReturn(kb("kb1"));
    when(embeddingClient.embed(anyString())).thenReturn(new float[] {1f, 0f});
    when(qdrantClient.collectionExists("llmai_kb_kb1")).thenReturn(true);
    when(qdrantClient.search(anyString(), any(), anyInt(), anyDouble()))
        .thenReturn(
            List.of(
                new QdrantClient.ScoredPoint(
                    "p1",
                    0.91,
                    Map.of(
                        "doc_id",
                        1,
                        "title",
                        "员工手册",
                        "chunk_index",
                        0,
                        "content",
                        "年假：入职满一年 10 天。".repeat(20))),
                new QdrantClient.ScoredPoint(
                    "p2", 0.8, Map.of("doc_id", 2, "title", "考勤制度", "content", "内容 B"))));

    String block = retriever.contextBlock(List.of("kb1"), "年假");

    assertThat(block).contains("【知识库资料 · 向量检索结果】");
    assertThat(block).contains("员工手册");
    assertThat(block).contains("年假");
    assertThat(block).contains("省略");
    assertThat(block.length()).isLessThan(400);
  }

  private static RagKnowledgeBaseEntity kb(String code) {
    RagKnowledgeBaseEntity entity = new RagKnowledgeBaseEntity();
    entity.setId(1L);
    entity.setCode(code);
    entity.setCollection("llmai_kb_" + code);
    entity.setStatus("active");
    entity.setDeleted(0);
    return entity;
  }

  private static QdrantClient.ScoredPoint point(String id, double score, String content) {
    return new QdrantClient.ScoredPoint(
        id, score, Map.of("doc_id", 1, "title", "标题", "chunk_index", 0, "content", content));
  }
}
