package com.yangyun.llmai.ai.client.model;

public record ResolvedConfig(String baseUrl, String apiKey, String model, double temperature, int maxTokens, boolean memoryEnabled) {}
