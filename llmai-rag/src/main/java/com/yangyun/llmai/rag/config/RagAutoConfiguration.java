package com.yangyun.llmai.rag.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.common.db.mapper.RagDocumentMapper;
import com.yangyun.llmai.common.db.mapper.RagKnowledgeBaseMapper;
import com.yangyun.llmai.file.storage.FileStorage;
import com.yangyun.llmai.rag.agent.RagAgentToolBinder;
import com.yangyun.llmai.rag.agent.RagContextAugmenter;
import com.yangyun.llmai.rag.agent.RagTools;
import com.yangyun.llmai.rag.chunk.TextChunker;
import com.yangyun.llmai.rag.embedding.EmbeddingClient;
import com.yangyun.llmai.rag.embedding.HashEmbeddingClient;
import com.yangyun.llmai.rag.embedding.OpenAiEmbeddingClient;
import com.yangyun.llmai.rag.service.RagDocumentService;
import com.yangyun.llmai.rag.service.RagKnowledgeBaseService;
import com.yangyun.llmai.rag.service.RagRetriever;
import com.yangyun.llmai.rag.vector.QdrantClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RAG 自动装配：Qdrant 客户端 + 向量化客户端 + 切片器 + 三个业务服务 + Agent 对接件。
 *
 * <p>装配原则：
 *
 * <ul>
 *   <li>「能跑起来」优先：embedding 配置不全时自动退化为本地哈希向量（只记 WARN），不因为 少一个 key 就让整个应用启动失败；
 *   <li>Agent 对接件（自动注入 / 检索工具 / 工具绑定）受 {@code llm.rag.enabled} 控制： 关掉之后 Agent 的 prompt
 *       与工具清单和接入前完全一致；
 *   <li>管理服务始终装配：管理员可以随时看知识库列表、排查 Qdrant 连通性。
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(RagProperties.class)
public class RagAutoConfiguration {

  private static final Logger log = LoggerFactory.getLogger(RagAutoConfiguration.class);

  /** 向量化客户端：openai（OpenAI 兼容接口）或 local（本地哈希向量） */
  @Bean
  @ConditionalOnMissingBean
  public EmbeddingClient embeddingClient(
      RagProperties rag, AgentConfigProperties agentProps, ObjectMapper objectMapper) {
    RagProperties.Embedding embedding = rag.getEmbedding();
    String type = embedding.getType() == null ? "openai" : embedding.getType().trim().toLowerCase();
    if ("local".equals(type)) {
      int dimension =
          embedding.getDimension() > 0
              ? embedding.getDimension()
              : HashEmbeddingClient.DEFAULT_DIMENSION;
      log.info("🧮 向量化实现: local（本地哈希，维度 {}，无外部依赖）", dimension);
      return new HashEmbeddingClient(dimension);
    }

    String baseUrl = firstNonBlank(embedding.getBaseUrl(), agentProps.getBaseUrl());
    String apiKey = firstNonBlank(embedding.getApiKey(), agentProps.getApiKey());
    if (baseUrl.isBlank() || embedding.getModel() == null || embedding.getModel().isBlank()) {
      log.warn(
          "⚠️ llm.rag.embedding 配置不完整（base-url/model 为空），已退化为本地哈希向量；"
              + "生产环境请在 llm.rag.embedding.* 配置 OpenAI 兼容的 embedding 服务");
      return new HashEmbeddingClient(
          embedding.getDimension() > 0
              ? embedding.getDimension()
              : HashEmbeddingClient.DEFAULT_DIMENSION);
    }
    log.info(
        "🧮 向量化实现: openai 兼容接口 baseUrl={} model={} 期望维度={}",
        baseUrl,
        embedding.getModel(),
        embedding.getDimension());
    return new OpenAiEmbeddingClient(
        objectMapper,
        baseUrl,
        apiKey,
        embedding.getModel(),
        embedding.getInputType(),
        embedding.getDimension(),
        embedding.getTimeoutSeconds(),
        embedding.getBatchSize());
  }

  /** Qdrant 客户端（不在启动时强制连库，避免向量库没起就启动失败） */
  @Bean
  @ConditionalOnMissingBean
  public QdrantClient qdrantClient(RagProperties rag, ObjectMapper objectMapper) {
    return new QdrantClient(objectMapper, rag.getQdrant());
  }

  /** 文本切片器 */
  @Bean
  @ConditionalOnMissingBean
  public TextChunker textChunker(RagProperties rag) {
    RagProperties.Chunk chunk = rag.getChunk();
    return new TextChunker(chunk.getSize(), chunk.getOverlap(), chunk.getMaxChunksPerDoc());
  }

  /** 知识库管理服务 */
  @Bean
  @ConditionalOnMissingBean
  public RagKnowledgeBaseService ragKnowledgeBaseService(
      RagKnowledgeBaseMapper knowledgeBaseMapper,
      RagDocumentMapper documentMapper,
      QdrantClient qdrantClient,
      EmbeddingClient embeddingClient,
      RagProperties rag) {
    return new RagKnowledgeBaseService(
        knowledgeBaseMapper, documentMapper, qdrantClient, embeddingClient, rag);
  }

  /** 文档入库服务 */
  @Bean
  @ConditionalOnMissingBean
  public RagDocumentService ragDocumentService(
      RagDocumentMapper documentMapper,
      RagKnowledgeBaseService knowledgeBaseService,
      QdrantClient qdrantClient,
      EmbeddingClient embeddingClient,
      TextChunker textChunker,
      RagProperties rag,
      ObjectProvider<FileStorage> fileStorageProvider) {
    return new RagDocumentService(
        documentMapper,
        knowledgeBaseService,
        qdrantClient,
        embeddingClient,
        textChunker,
        rag,
        fileStorageProvider);
  }

  /** 检索服务 */
  @Bean
  @ConditionalOnMissingBean
  public RagRetriever ragRetriever(
      RagKnowledgeBaseService knowledgeBaseService,
      QdrantClient qdrantClient,
      EmbeddingClient embeddingClient,
      RagProperties rag) {
    return new RagRetriever(knowledgeBaseService, qdrantClient, embeddingClient, rag);
  }

  /** Agent 自动注入（system 消息里追加知识片段） */
  @Bean
  @ConditionalOnMissingBean
  @ConditionalOnProperty(prefix = "llm.rag", name = "enabled", matchIfMissing = true)
  public RagContextAugmenter ragContextAugmenter(RagRetriever retriever, RagProperties rag) {
    return new RagContextAugmenter(retriever, rag);
  }

  /** knowledgeSearch 工具 */
  @Bean
  @ConditionalOnMissingBean
  @ConditionalOnProperty(prefix = "llm.rag", name = "enabled", matchIfMissing = true)
  public RagTools ragTools(RagRetriever retriever, RagProperties rag) {
    return new RagTools(retriever, rag);
  }

  /** 把 knowledgeSearch 绑到声明了知识库的 Agent 上 */
  @Bean
  @ConditionalOnMissingBean
  @ConditionalOnProperty(prefix = "llm.rag", name = "enabled", matchIfMissing = true)
  public RagAgentToolBinder ragAgentToolBinder(
      AgentRegistry agentRegistry, ToolFactory toolFactory, RagRetriever retriever) {
    return new RagAgentToolBinder(agentRegistry, toolFactory, retriever);
  }

  private static String firstNonBlank(String first, String second) {
    if (first != null && !first.isBlank()) {
      return first.trim();
    }
    return second == null ? "" : second.trim();
  }
}
