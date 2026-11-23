package com.yangyun.llmai.ai.config;

import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import java.util.ArrayList;
import java.util.List;

/**
 * 模型供应商配置。
 *
 * <p>一个 provider 表示一组可被 Agent 使用的 OpenAI 兼容模型配置：地址、密钥、默认模型、 记忆与语义记忆等。运行时通过 {@code
 * llm.model-providers.<provider-name>.*} 配置， 也可通过后台接口在内存中新增 / 覆盖。
 */
public class ModelProvider {

  /** provider 键名，例如 aliyun、nvidia、default */
  private String name;

  private String baseUrl;
  private String apiKey;
  private String defaultModel;
  private Double defaultTemperature;
  private Integer defaultMaxTokens;

  private Boolean memoryEnabled;
  private Integer memoryMaxRounds;
  private String memoryStore;
  private Long memoryTtlSeconds;

  private List<String> fallbackModels = new ArrayList<>();
  private SemanticMemoryProperties semanticMemory;
  private String httpClientType;

  // ==================== 手动 getter/setter ====================

  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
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

  public String getDefaultModel() {
    return defaultModel;
  }

  public void setDefaultModel(String defaultModel) {
    this.defaultModel = defaultModel;
  }

  public Double getDefaultTemperature() {
    return defaultTemperature;
  }

  public void setDefaultTemperature(Double defaultTemperature) {
    this.defaultTemperature = defaultTemperature;
  }

  public Integer getDefaultMaxTokens() {
    return defaultMaxTokens;
  }

  public void setDefaultMaxTokens(Integer defaultMaxTokens) {
    this.defaultMaxTokens = defaultMaxTokens;
  }

  public Boolean getMemoryEnabled() {
    return memoryEnabled;
  }

  public void setMemoryEnabled(Boolean memoryEnabled) {
    this.memoryEnabled = memoryEnabled;
  }

  public Integer getMemoryMaxRounds() {
    return memoryMaxRounds;
  }

  public void setMemoryMaxRounds(Integer memoryMaxRounds) {
    this.memoryMaxRounds = memoryMaxRounds;
  }

  public String getMemoryStore() {
    return memoryStore;
  }

  public void setMemoryStore(String memoryStore) {
    this.memoryStore = memoryStore;
  }

  public Long getMemoryTtlSeconds() {
    return memoryTtlSeconds;
  }

  public void setMemoryTtlSeconds(Long memoryTtlSeconds) {
    this.memoryTtlSeconds = memoryTtlSeconds;
  }

  public List<String> getFallbackModels() {
    return fallbackModels;
  }

  public void setFallbackModels(List<String> fallbackModels) {
    this.fallbackModels = fallbackModels;
  }

  public SemanticMemoryProperties getSemanticMemory() {
    return semanticMemory;
  }

  public void setSemanticMemory(SemanticMemoryProperties semanticMemory) {
    this.semanticMemory = semanticMemory;
  }

  public String getHttpClientType() {
    return httpClientType;
  }

  public void setHttpClientType(String httpClientType) {
    this.httpClientType = httpClientType;
  }
}
