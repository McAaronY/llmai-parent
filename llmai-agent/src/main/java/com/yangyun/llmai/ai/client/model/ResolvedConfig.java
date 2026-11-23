package com.yangyun.llmai.ai.client.model;

public record ResolvedConfig(
    String baseUrl,
    String apiKey,
    String model,
    double temperature,
    int maxTokens,
    boolean memoryEnabled,
    int contextWindow) {
  public ResolvedConfig(
      String baseUrl,
      String apiKey,
      String model,
      double temperature,
      int maxTokens,
      boolean memoryEnabled) {
    this(baseUrl, apiKey, model, temperature, maxTokens, memoryEnabled, 32768);
  }
}
