package com.yangyun.llmai.ai.config;

import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * 模型供应商配置。
 *
 * <p>一个 provider 表示一组可被 Agent 使用的 OpenAI 兼容模型配置：地址、密钥、默认模型、
 * 记忆与语义记忆等。运行时通过 {@code llm.model-providers.<provider-name>.*} 配置，
 * 也可通过后台接口在内存中新增 / 覆盖。</p>
 */
@Getter
@Setter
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
}
