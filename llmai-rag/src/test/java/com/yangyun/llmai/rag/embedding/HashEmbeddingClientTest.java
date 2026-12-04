package com.yangyun.llmai.rag.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 本地哈希向量：确定性、维度、归一化与「相关文本更相近」。 */
class HashEmbeddingClientTest {

  @Test
  @DisplayName("同一段文本永远得到同一个向量（确定性）")
  void deterministic() {
    HashEmbeddingClient client = new HashEmbeddingClient(128);
    assertThat(client.embed("年假有多少天")).isEqualTo(client.embed("年假有多少天"));
  }

  @Test
  @DisplayName("维度正确且向量已归一化")
  void dimensionAndNormalized() {
    HashEmbeddingClient client = new HashEmbeddingClient(64);
    float[] vector = client.embed("hello world 年假 制度");
    assertThat(vector).hasSize(64);
    double norm = 0;
    for (float v : vector) {
      norm += v * v;
    }
    assertThat(Math.sqrt(norm)).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-5));
  }

  @Test
  @DisplayName("共享词更多的文本相似度更高")
  void relatedTextIsCloser() {
    HashEmbeddingClient client = new HashEmbeddingClient(512);
    float[] query = client.embed("年假有多少天");
    float[] related = client.embed("公司年假制度：入职满一年年假 10 天");
    float[] unrelated = client.embed("今天珠海天气晴朗 29 度");
    double relatedScore = cosine(query, related);
    double unrelatedScore = cosine(query, unrelated);
    assertThat(relatedScore).isGreaterThan(unrelatedScore);
  }

  @Test
  @DisplayName("批量向量化顺序与入参一致")
  void batchKeepsOrder() {
    HashEmbeddingClient client = new HashEmbeddingClient(32);
    List<float[]> vectors = client.embedAll(List.of("a", "b"));
    assertThat(vectors).hasSize(2);
    assertThat(vectors.get(0)).isEqualTo(client.embed("a"));
    assertThat(vectors.get(1)).isEqualTo(client.embed("b"));
  }

  private static double cosine(float[] a, float[] b) {
    double dot = 0;
    for (int i = 0; i < a.length; i++) {
      dot += a[i] * b[i];
    }
    return dot;
  }
}
