package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.config.ToolCacheProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * functionCall 结果缓存测试：命中/未命中、参数归一化、TTL、排除名单、LRU、失败与超长不缓存。
 */
class ToolCallCacheTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private ToolCacheProperties props;
    private ToolCallCache cache;

    @BeforeEach
    void setUp() {
        props = new ToolCacheProperties();
        props.setExcludeTools(List.of());
        cache = new ToolCallCache(props, objectMapper);
    }

    private ToolDefinition definition(String name) {
        return definition(name, ToolExecutor.BACKEND);
    }

    private ToolDefinition definition(String name, ToolExecutor executor) {
        return ToolDefinition.builder(name, "描述").executor(executor)
                .handler(args -> "结果").build();
    }

    @Test
    @DisplayName("同一 (工具+参数) 第二次直接命中缓存")
    void secondCallHitsCache() {
        String key = cache.keyOf("queryWeather", "{\"city\":\"北京市\"}");

        assertThat(cache.get(key)).isNull();
        assertThat(cache.put(key, "{\"temp\":25}")).isTrue();
        assertThat(cache.get(key)).isEqualTo("{\"temp\":25}");

        ToolCallCache.Stats stats = cache.stats();
        assertThat(stats.hits()).isEqualTo(1);
        assertThat(stats.misses()).isEqualTo(1);
        assertThat(stats.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("参数键顺序不同也算同一次调用（归一化成同一个 key）")
    void argKeyOrderDoesNotMatter() {
        assertThat(cache.keyOf("t", "{\"a\":1,\"b\":[1,2]}"))
                .isEqualTo(cache.keyOf("t", "{\"b\":[1,2], \"a\":1}"));
        // 参数不同必须分开
        assertThat(cache.keyOf("t", "{\"a\":1}")).isNotEqualTo(cache.keyOf("t", "{\"a\":2}"));
        // 非法 JSON 也不能抛异常，按原文兜底
        assertThat(cache.keyOf("t", "不是JSON")).isEqualTo("t|不是JSON");
        assertThat(cache.keyOf("t", null)).isEqualTo("t|{}");
    }

    @Test
    @DisplayName("TTL 到期后不再复用旧结果")
    void expiresAfterTtl() throws Exception {
        props.setTtlSeconds(1);
        String key = cache.keyOf("queryWeather", "{}");
        cache.put(key, "旧结果");
        assertThat(cache.get(key)).isEqualTo("旧结果");

        Thread.sleep(1100);

        assertThat(cache.get(key)).isNull();
        assertThat(cache.size()).isZero();
    }

    @Test
    @DisplayName("失败结果与空结果不进缓存，避免把错误固化 5 分钟")
    void failuresAreNotCached() {
        assertThat(cache.put(cache.keyOf("t", "{}"), "工具执行失败: 连接超时")).isFalse();
        assertThat(cache.put(cache.keyOf("t", "{}"), "工具未注册: t")).isFalse();
        assertThat(cache.put(cache.keyOf("t", "{}"), "   ")).isFalse();
        assertThat(cache.size()).isZero();
    }

    @Test
    @DisplayName("超过 max-value-chars 的大结果不缓存")
    void oversizedResultIsNotCached() {
        props.setMaxValueChars(10);

        assertThat(cache.put(cache.keyOf("t", "{}"), "x".repeat(11))).isFalse();
        assertThat(cache.put(cache.keyOf("t", "{}"), "x".repeat(10))).isTrue();
    }

    @Test
    @DisplayName("exclude-tools 支持精确名与尾部 * 前缀屏蔽")
    void excludesConfiguredTools() {
        props.setExcludeTools(List.of("ProcessSystem", "skill__*"));

        assertThat(cache.cacheable(definition("ProcessSystem"))).isFalse();
        assertThat(cache.cacheable(definition("skill__stock_brief"))).isFalse();
        assertThat(cache.cacheable(definition("queryWeather"))).isTrue();
        // 大小写不敏感
        assertThat(cache.cacheable(definition("processsystem"))).isFalse();
    }

    @Test
    @DisplayName("前端执行的工具永远不缓存（结果本来要等前端回喂）")
    void frontendToolNeverCached() {
        assertThat(cache.cacheable(definition("copyText", ToolExecutor.FRONTEND))).isFalse();
    }

    @Test
    @DisplayName("总开关关闭时 cacheable=false，行为与引入缓存前一致")
    void disabledSwitchSkipsEverything() {
        props.setEnabled(false);

        assertThat(cache.isEnabled()).isFalse();
        assertThat(cache.cacheable(definition("queryWeather"))).isFalse();
        assertThat(cache.put("k", "v")).isFalse();
    }

    @Test
    @DisplayName("超过 max-entries 按 LRU 淘汰最久未用的条目")
    void evictsLeastRecentlyUsed() {
        props.setMaxEntries(2);
        cache.put(cache.keyOf("t", "{\"i\":1}"), "1");
        cache.put(cache.keyOf("t", "{\"i\":2}"), "2");
        cache.get(cache.keyOf("t", "{\"i\":1}"));   // 让 1 变成最近用过
        cache.put(cache.keyOf("t", "{\"i\":3}"), "3");

        assertThat(cache.size()).isEqualTo(2);
        assertThat(cache.get(cache.keyOf("t", "{\"i\":2}"))).isNull();
        assertThat(cache.get(cache.keyOf("t", "{\"i\":1}"))).isEqualTo("1");
        assertThat(cache.get(cache.keyOf("t", "{\"i\":3}"))).isEqualTo("3");
        assertThat(cache.stats().evictions()).isPositive();
    }

    @Test
    @DisplayName("clearTool 只清该工具的条目；clear 全清")
    void clearsByTool() {
        cache.put(cache.keyOf("a", "{}"), "A");
        cache.put(cache.keyOf("b", "{}"), "B");

        cache.clearTool("a");
        assertThat(cache.get(cache.keyOf("a", "{}"))).isNull();
        assertThat(cache.get(cache.keyOf("b", "{}"))).isEqualTo("B");

        cache.clear();
        assertThat(cache.size()).isZero();
    }

    @Test
    @DisplayName("工具自己声明 cacheable=false（有副作用的写操作）时永不缓存")
    void toolOptedOutOfCacheIsNeverCached() {
        ToolDefinition write = ToolDefinition.builder("httpRequest", "描述")
                .cacheable(false).handler(args -> "结果").build();

        assertThat(cache.cacheable(write)).isFalse();

        props.setExcludeTools(List.of());
        ToolDefinition readOnly = ToolDefinition.builder("httpGet", "描述")
                .handler(args -> "结果").build();
        assertThat(cache.cacheable(readOnly)).isTrue();
    }

    @Test
    @DisplayName("exclude-result-prefixes 命中的结果不进缓存（超时/拦截结论不能固化）")
    void configuredResultPrefixesAreNotCached() {
        props.setExcludeResultPrefixes(List.of("【请求失败】", "【已拦截】"));

        assertThat(cache.put(cache.keyOf("httpGet", "{\"url\":\"a\"}"), "【请求失败】网络超时")).isFalse();
        assertThat(cache.put(cache.keyOf("httpGet", "{\"url\":\"b\"}"), "【已拦截】禁止访问内网")).isFalse();
        assertThat(cache.put(cache.keyOf("httpGet", "{\"url\":\"c\"}"), "【HTTP 200】正文")).isTrue();
    }

    @Test
    @DisplayName("ttlSeconds<=0 表示不过期")
    void zeroTtlMeansNeverExpire() {
        props.setTtlSeconds(0);
        cache.put("t|{}", "值");

        assertThat(cache.get("t|{}")).isEqualTo("值");
        assertThat(cache.remainingMillis("t|{}")).isGreaterThan(0);
    }
}
