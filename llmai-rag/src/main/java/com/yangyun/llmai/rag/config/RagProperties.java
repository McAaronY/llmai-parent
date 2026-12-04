package com.yangyun.llmai.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 向量 RAG 配置（{@code llm.rag.*}）。
 *
 * <p>默认值都是「安全侧」：功能开启但不阻塞对话——Qdrant 或 embedding 服务不可用时， 检索返回空、入库报可读错误，聊天链路不受影响。
 */
@ConfigurationProperties(prefix = "llm.rag")
public class RagProperties {

  /** 总开关：false 时不注册检索器/工具，聊天链路完全不受影响 */
  private boolean enabled = true;

  /** 是否把检索结果自动拼进 system 消息（false 时只保留 knowledgeSearch 工具手动检索） */
  private boolean autoInject = true;

  /** 检索结果拼进 prompt 的最大字符数（防 prompt 爆炸） */
  private int maxInjectChars = 2000;

  /** Qdrant 向量库 */
  private Qdrant qdrant = new Qdrant();

  /** 向量化模型 */
  private Embedding embedding = new Embedding();

  /** 文本切片 */
  private Chunk chunk = new Chunk();

  /** 检索参数 */
  private Retrieval retrieval = new Retrieval();

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public boolean isAutoInject() {
    return autoInject;
  }

  public void setAutoInject(boolean autoInject) {
    this.autoInject = autoInject;
  }

  public int getMaxInjectChars() {
    return maxInjectChars;
  }

  public void setMaxInjectChars(int maxInjectChars) {
    this.maxInjectChars = maxInjectChars;
  }

  public Qdrant getQdrant() {
    return qdrant;
  }

  public void setQdrant(Qdrant qdrant) {
    this.qdrant = qdrant;
  }

  public Embedding getEmbedding() {
    return embedding;
  }

  public void setEmbedding(Embedding embedding) {
    this.embedding = embedding;
  }

  public Chunk getChunk() {
    return chunk;
  }

  public void setChunk(Chunk chunk) {
    this.chunk = chunk;
  }

  public Retrieval getRetrieval() {
    return retrieval;
  }

  public void setRetrieval(Retrieval retrieval) {
    this.retrieval = retrieval;
  }

  /** Qdrant 连接配置 */
  public static class Qdrant {

    /** Qdrant HTTP 地址，如 http://127.0.0.1:6333 */
    private String baseUrl = "http://127.0.0.1:6333";

    /** API Key（Qdrant Cloud / 开启鉴权时使用），本地单机留空 */
    private String apiKey = "";

    /** 单次请求超时（秒） */
    private int timeoutSeconds = 10;

    /** 集合名前缀，最终集合名 = prefix + 知识库 code（统一小写替换非法字符） */
    private String collectionPrefix = "llmai_kb_";

    /** 写入是否同步等待 Qdrant 确认（true = 写完立即可检索，代价是慢一点） */
    private boolean waitOnWrite = true;

    public String getBaseUrl() {
      return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
      this.baseUrl = baseUrl;
    }

    public String getApiKey() {
      return apiKey;
    }

    public void setApiKey(String apiKey) {
      this.apiKey = apiKey;
    }

    public int getTimeoutSeconds() {
      return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
      this.timeoutSeconds = timeoutSeconds;
    }

    public String getCollectionPrefix() {
      return collectionPrefix;
    }

    public void setCollectionPrefix(String collectionPrefix) {
      this.collectionPrefix = collectionPrefix;
    }

    public boolean isWaitOnWrite() {
      return waitOnWrite;
    }

    public void setWaitOnWrite(boolean waitOnWrite) {
      this.waitOnWrite = waitOnWrite;
    }
  }

  /** 向量化模型配置（OpenAI 兼容 /v1/embeddings 接口） */
  public static class Embedding {

    /**
     * 实现类型：
     *
     * <ul>
     *   <li>{@code openai} —— 任意 OpenAI 兼容的 {@code /embeddings} 接口（OpenAI、硅基流动、通义、Ollama 等）；
     *   <li>{@code local} —— 本地哈希向量（零依赖、可离线跑通全流程，用于开发/测试； 语义效果有限，生产应切到 openai）。
     * </ul>
     */
    private String type = "openai";

    /** 接口地址（含 /v1），留空则沿用 llm.base-url */
    private String baseUrl = "";

    /** API Key，留空则沿用 llm.api-key */
    private String apiKey = "";

    /** 模型名，如 text-embedding-3-small / bge-m3 / nvidia/nemotron-3.5-embed-1b */
    private String model = "text-embedding-3-small";

    /**
     * 检索输入类型标识（OpenAI 兼容网关兼容 {\@code input_type} 时透传）。 NVIDIA 的不对称模型（nemotron-3.5-embed-1b 等）必须显式传
     * {\@code passage}（入库）/ {\@code query}（检索）， 否则接口报 {@code input_type is required for asymmetric
     * models}。留空 = 不传该参数（兼容 OpenAI/硅基流动等）。
     */
    private String inputType = "";

    /** 期望维度；openai 类型传 0 表示以接口返回为准，local 类型必须是实际维度 */
    private int dimension = 0;

    /** 单次批量向量化的文本条数 */
    private int batchSize = 16;

    /** 向量化请求超时（秒） */
    private int timeoutSeconds = 30;

    public String getType() {
      return type;
    }

    public void setType(String type) {
      this.type = type;
    }

    public String getBaseUrl() {
      return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
      this.baseUrl = baseUrl;
    }

    public String getApiKey() {
      return apiKey;
    }

    public void setApiKey(String apiKey) {
      this.apiKey = apiKey;
    }

    public String getModel() {
      return model;
    }

    public void setModel(String model) {
      this.model = model;
    }

    public int getDimension() {
      return dimension;
    }

    public void setDimension(int dimension) {
      this.dimension = dimension;
    }

    public String getInputType() {
      return inputType;
    }

    public void setInputType(String inputType) {
      this.inputType = inputType;
    }

    public int getBatchSize() {
      return batchSize;
    }

    public void setBatchSize(int batchSize) {
      this.batchSize = batchSize;
    }

    public int getTimeoutSeconds() {
      return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
      this.timeoutSeconds = timeoutSeconds;
    }
  }

  /** 文本切片配置 */
  public static class Chunk {

    /** 单块目标字符数 */
    private int size = 500;

    /** 相邻块重叠字符数（缓解一句话被切断） */
    private int overlap = 80;

    /** 单文档最大切片数（防一次入库打爆向量库/额度） */
    private int maxChunksPerDoc = 500;

    /** 单文档最大正文字符数（防超大文件） */
    private int maxDocChars = 500_000;

    public int getSize() {
      return size;
    }

    public void setSize(int size) {
      this.size = size;
    }

    public int getOverlap() {
      return overlap;
    }

    public void setOverlap(int overlap) {
      this.overlap = overlap;
    }

    public int getMaxChunksPerDoc() {
      return maxChunksPerDoc;
    }

    public void setMaxChunksPerDoc(int maxChunksPerDoc) {
      this.maxChunksPerDoc = maxChunksPerDoc;
    }

    public int getMaxDocChars() {
      return maxDocChars;
    }

    public void setMaxDocChars(int maxDocChars) {
      this.maxDocChars = maxDocChars;
    }
  }

  /** 检索参数 */
  public static class Retrieval {

    /** 默认返回条数 */
    private int topK = 4;

    /** 相似度下限（0 = 不设阈值，只按 topK 截断） */
    private double scoreThreshold = 0.0;

    /** 单次检索最多覆盖几个知识库（防一次扫太多集合） */
    private int maxKnowledgeBases = 5;

    /** 检索服务不可用时是否抛出业务异常（工具场景用 false 更好：把失败原因交给模型转告） */
    private boolean failFast = false;

    public int getTopK() {
      return topK;
    }

    public void setTopK(int topK) {
      this.topK = topK;
    }

    public double getScoreThreshold() {
      return scoreThreshold;
    }

    public void setScoreThreshold(double scoreThreshold) {
      this.scoreThreshold = scoreThreshold;
    }

    public int getMaxKnowledgeBases() {
      return maxKnowledgeBases;
    }

    public void setMaxKnowledgeBases(int maxKnowledgeBases) {
      this.maxKnowledgeBases = maxKnowledgeBases;
    }

    public boolean isFailFast() {
      return failFast;
    }

    public void setFailFast(boolean failFast) {
      this.failFast = failFast;
    }
  }
}
