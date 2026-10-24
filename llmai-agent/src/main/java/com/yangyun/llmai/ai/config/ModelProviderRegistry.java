package com.yangyun.llmai.ai.config;

import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 模型供应商注册中心。
 *
 * <p>启动时从全局配置和 {@code llm.model-providers} 生成 provider 列表；后台接口新增的
 * provider 会放入内存注册中心，供当前进程内模型切换使用。若需要重启后仍保留，
 * 必须把配置同步到 {@code llm.model-providers}。</p>
 */
@Component
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class ModelProviderRegistry {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ModelProviderRegistry.class);

    /** 全局默认供应商名称。 */
    public static final String DEFAULT_PROVIDER_NAME = "default";

    private final AgentConfigProperties globalProps;
    private final ModelProviderProperties providerProps;
    private final SemanticMemoryProperties globalSemantic;
    private final Map<String, ModelProvider> providers = new ConcurrentHashMap<>();

    public ModelProviderRegistry(AgentConfigProperties globalProps,
                                 ModelProviderProperties providerProps,
                                 SemanticMemoryProperties globalSemantic) {
        this.globalProps = globalProps;
        this.providerProps = providerProps;
        this.globalSemantic = globalSemantic;
        this.providers.put(DEFAULT_PROVIDER_NAME, fromGlobal());
        mergeConfiguredProviders();
        log.info("🧭 模型供应商注册完成: {}", listNames());
    }

    public String defaultProviderName() {
        return DEFAULT_PROVIDER_NAME;
    }

    public ModelProvider defaultProvider() {
        return providers.get(DEFAULT_PROVIDER_NAME);
    }

    public Optional<ModelProvider> find(String name) {
        if (name == null || name.isBlank()) {
            return Optional.of(defaultProvider());
        }
        return Optional.ofNullable(providers.get(name.trim()));
    }

    public boolean contains(String name) {
        return find(name).isPresent() && providers.containsKey(name == null ? null : name.trim());
    }

    public List<ModelProvider> list() {
        List<ModelProvider> values = new ArrayList<>(providers.values());
        values.sort(Comparator.comparing(ModelProvider::getName));
        return List.copyOf(values);
    }

    public List<String> listNames() {
        return list().stream().map(ModelProvider::getName).sorted().toList();
    }

    /**
     * 新增或覆盖一个 provider。
     *
     * <p>请求体可以只填差异字段：空字段继承全局配置；更新已有 provider 时，空 apiKey 会保留旧值。</p>
     */
    public ModelProvider upsert(String name, ModelProvider request) {
        String providerName = requireName(name);
        ModelProvider existing = providers.get(providerName);
        ModelProvider target = existing == null ? copy(defaultProvider()) : copy(existing);
        target.setName(providerName);
        applyNonNull(target, request);
        if (isBlank(target.getBaseUrl())) {
            throw new IllegalArgumentException("模型供应商 baseUrl 不能为空: " + providerName);
        }
        if (isBlank(target.getDefaultModel())) {
            throw new IllegalArgumentException("模型供应商 defaultModel 不能为空: " + providerName);
        }
        providers.put(providerName, target);
        log.info("🧭 模型供应商已更新: name={}, baseUrl={}, model={}, memoryStore={}, httpClientType={}",
                providerName, target.getBaseUrl(), target.getDefaultModel(),
                target.getMemoryStore(), target.getHttpClientType());
        return target;
    }

    public ResolvedConfig toResolvedConfig(ModelProvider provider) {
        ModelProvider p = provider == null ? defaultProvider() : provider;
        String baseUrl = firstNonBlank(p.getBaseUrl(), globalProps.getBaseUrl());
        String apiKey = firstNonBlank(p.getApiKey(), globalProps.getApiKey());
        String model = firstNonBlank(p.getDefaultModel(), globalProps.getDefaultModel());
        double temperature = p.getDefaultTemperature() == null ? globalProps.getDefaultTemperature() : p.getDefaultTemperature();
        int maxTokens = p.getDefaultMaxTokens() == null ? globalProps.getDefaultMaxTokens() : p.getDefaultMaxTokens();
        boolean memoryEnabled = p.getMemoryEnabled() == null ? globalProps.isMemoryEnabled() : p.getMemoryEnabled();
        int contextWindow = 32768; // 默认上下文窗口
        return new ResolvedConfig(baseUrl, apiKey, model, temperature, maxTokens, memoryEnabled, contextWindow);
    }

    /** 按 provider 名称解析运行配置；不存在时继承默认供应商。 */
    public ResolvedConfig resolve(String providerName) {
        return toResolvedConfig(find(providerName).orElse(defaultProvider()));
    }

    public int memoryMaxRounds(String providerName) {
        ModelProvider p = find(providerName).orElse(defaultProvider());
        return p.getMemoryMaxRounds() == null ? globalProps.getMemoryMaxRounds() : p.getMemoryMaxRounds();
    }

    private ModelProvider fromGlobal() {
        ModelProvider p = new ModelProvider();
        p.setName(DEFAULT_PROVIDER_NAME);
        p.setBaseUrl(globalProps.getBaseUrl());
        p.setApiKey(globalProps.getApiKey());
        p.setDefaultModel(globalProps.getDefaultModel());
        p.setDefaultTemperature(globalProps.getDefaultTemperature());
        p.setDefaultMaxTokens(globalProps.getDefaultMaxTokens());
        p.setMemoryEnabled(globalProps.isMemoryEnabled());
        p.setMemoryMaxRounds(globalProps.getMemoryMaxRounds());
        p.setMemoryStore(globalProps.getMemoryStore());
        p.setMemoryTtlSeconds(globalProps.getMemoryTtlSeconds());
        p.setFallbackModels(new ArrayList<>(globalProps.getFallbackModels()));
        p.setSemanticMemory(copy(globalSemantic));
        p.setHttpClientType(globalProps.getHttpClientType());
        return p;
    }

    private void mergeConfiguredProviders() {
        providerProps.getModelProviders().forEach((key, value) -> {
            try {
                upsert(key, value);
            } catch (Exception e) {
                log.warn("⚠️ 忽略非法的 llm.model-providers.{}, 原因={}", key, e.getMessage());
            }
        });
    }

    private void applyNonNull(ModelProvider target, ModelProvider source) {
        if (source == null) {
            return;
        }
        if (notBlank(source.getBaseUrl())) target.setBaseUrl(source.getBaseUrl());
        if (notBlank(source.getApiKey())) target.setApiKey(source.getApiKey());
        if (notBlank(source.getDefaultModel())) target.setDefaultModel(source.getDefaultModel());
        if (source.getDefaultTemperature() != null) target.setDefaultTemperature(source.getDefaultTemperature());
        if (source.getDefaultMaxTokens() != null) target.setDefaultMaxTokens(source.getDefaultMaxTokens());
        if (source.getMemoryEnabled() != null) target.setMemoryEnabled(source.getMemoryEnabled());
        if (source.getMemoryMaxRounds() != null) target.setMemoryMaxRounds(source.getMemoryMaxRounds());
        if (notBlank(source.getMemoryStore())) target.setMemoryStore(source.getMemoryStore());
        if (source.getMemoryTtlSeconds() != null) target.setMemoryTtlSeconds(source.getMemoryTtlSeconds());
        if (source.getFallbackModels() != null && !source.getFallbackModels().isEmpty()) {
            target.setFallbackModels(new ArrayList<>(source.getFallbackModels()));
        }
        if (source.getSemanticMemory() != null) target.setSemanticMemory(copy(source.getSemanticMemory()));
        if (notBlank(source.getHttpClientType())) target.setHttpClientType(source.getHttpClientType());
    }

    private ModelProvider copy(ModelProvider source) {
        ModelProvider target = new ModelProvider();
        target.setName(source.getName());
        target.setBaseUrl(source.getBaseUrl());
        target.setApiKey(source.getApiKey());
        target.setDefaultModel(source.getDefaultModel());
        target.setDefaultTemperature(source.getDefaultTemperature());
        target.setDefaultMaxTokens(source.getDefaultMaxTokens());
        target.setMemoryEnabled(source.getMemoryEnabled());
        target.setMemoryMaxRounds(source.getMemoryMaxRounds());
        target.setMemoryStore(source.getMemoryStore());
        target.setMemoryTtlSeconds(source.getMemoryTtlSeconds());
        target.setFallbackModels(source.getFallbackModels() == null ? new ArrayList<>() : new ArrayList<>(source.getFallbackModels()));
        target.setSemanticMemory(copy(source.getSemanticMemory() == null ? globalSemantic : source.getSemanticMemory()));
        target.setHttpClientType(source.getHttpClientType());
        return target;
    }

    private SemanticMemoryProperties copy(SemanticMemoryProperties source) {
        SemanticMemoryProperties target = new SemanticMemoryProperties();
        if (source == null) {
            return target;
        }
        target.setEnabled(source.isEnabled());
        target.setAsyncEnabled(source.isAsyncEnabled());
        target.setMaxFacts(source.getMaxFacts());
        target.setMaxChars(source.getMaxChars());
        target.setMaxSummaryChars(source.getMaxSummaryChars());
        target.setMaxTurns(source.getMaxTurns());
        target.setMaxHistoryFacts(source.getMaxHistoryFacts());
        target.setMaxHistoryChars(source.getMaxHistoryChars());
        target.setAsyncConfigKey(source.getAsyncConfigKey());
        return target;
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("模型供应商名称不能为空");
        }
        return name.trim();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean isBlank(String value) {
        return !notBlank(value);
    }

    private static String firstNonBlank(String first, String second) {
        return notBlank(first) ? first : second;
    }
}
