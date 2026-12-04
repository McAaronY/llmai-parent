package com.yangyun.llmai.rag.embedding;

import java.util.List;

/**
 * 向量化客户端：把一段文本变成定长浮点向量。
 *
 * <p>实现可切换（{@code llm.rag.embedding.type}）：
 *
 * <ul>
 *   <li>{@link OpenAiEmbeddingClient} —— 任意 OpenAI 兼容的 {@code /embeddings} 接口；
 *   <li>{@link HashEmbeddingClient} —— 本地哈希向量，零外部依赖，用于开发/测试跑通全链路。
 * </ul>
 *
 * <p>同一个知识库必须始终用同一个模型/维度：Qdrant 集合创建后维度不可更改，换模型只能新建集合重建。
 */
public interface EmbeddingClient {

  /** 向量化单条文本 */
  float[] embed(String text);

  /** 批量向量化（顺序与入参一致） */
  List<float[]> embedAll(List<String> texts);

  /** 向量维度（必须与 Qdrant 集合配置的 size 一致） */
  int dimension();

  /** 模型名（落到 rag_knowledge_bases.embedding_model 便于审计） */
  String modelName();

  /** 实现类型标识（openai / local），用于健康检查与日志 */
  String type();
}
