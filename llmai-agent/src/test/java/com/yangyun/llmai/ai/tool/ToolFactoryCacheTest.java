package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.config.ToolCacheProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ToolFactory 的 functionCall 缓存链路测试：命中不再执行 handler、参数等价判定、
 * 失败不缓存、重新注册失效、关掉开关后与改造前完全一致。
 */
class ToolFactoryCacheTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private ToolCacheProperties props;
    private ToolFactory factory;
    private AtomicInteger calls;

    @BeforeEach
    void setUp() {
        props = new ToolCacheProperties();
        props.setExcludeTools(List.of());
        calls = new AtomicInteger();
        factory = new ToolFactory(objectMapper, props);
        registerWeather(args -> {
            calls.incrementAndGet();
            return "25";
        });
    }

    /** 注册一个「天气工具」：argsJson 里带城市，返回温度 */
    private void registerWeather(ToolHandler handler) {
        factory.registerDynamic("queryWeather", "查天气",
                "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"}}}",
                List.of(), true, handler);
    }

    @Test
    @DisplayName("相同参数第二次调用命中缓存，不再执行工具实现")
    void secondIdenticalCallHitsCache() {
        String first = factory.invoke("queryWeather", "{\"city\":\"北京市\"}");
        String second = factory.invoke("queryWeather", "{\"city\":\"北京市\"}");

        assertThat(first).isEqualTo("25");
        assertThat(second).isEqualTo("25");
        assertThat(calls.get()).isEqualTo(1);
        assertThat(factory.toolCache().stats().hits()).isEqualTo(1);
    }

    @Test
    @DisplayName("参数顺序不同视为同一次调用；参数不同必须各查一次")
    void argEquivalence() {
        factory.registerDynamic("search", "搜索",
                "{\"type\":\"object\",\"properties\":{\"city\":{\"type\":\"string\"},\"day\":{\"type\":\"integer\"}}}",
                List.of(), true, args -> {
                    calls.incrementAndGet();
                    return "ok";
                });

        factory.invoke("search", "{\"city\":\"北京市\",\"day\":1}");
        factory.invoke("search", "{\"day\":1,\"city\":\"北京市\"}");   // 等价参数 → 命中
        factory.invoke("search", "{\"city\":\"广州市\",\"day\":1}");   // 不同城市 → 未命中

        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("工具执行失败的结果不进缓存，下一轮会真的重试")
    void failureResultNotCached() {
        factory.registerDynamic("flaky", "偶尔失败", "{}", List.of(), true, args -> {
            calls.incrementAndGet();
            if (calls.get() == 1) {
                throw new IllegalStateException("上游超时");
            }
            return "恢复了";
        });

        assertThat(factory.invoke("flaky", "{}")).startsWith("工具执行失败");
        assertThat(factory.invoke("flaky", "{}")).isEqualTo("恢复了");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("工具重新注册后清掉旧缓存，不会继续返回旧实现的结果")
    void reRegisterInvalidatesCache() {
        factory.invoke("queryWeather", "{\"city\":\"北京市\"}");
        registerWeather(args -> {                     // 覆盖注册（例如 MCP 重连）
            calls.incrementAndGet();
            return "26";
        });

        assertThat(factory.invoke("queryWeather", "{\"city\":\"北京市\"}")).isEqualTo("26");
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("排除名单里的工具每次都执行")
    void excludedToolNeverCached() {
        props.setExcludeTools(List.of("queryWeather"));

        factory.invoke("queryWeather", "{\"city\":\"北京市\"}");
        factory.invoke("queryWeather", "{\"city\":\"北京市\"}");

        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("llm.tool-cache.enabled=false 时行为与引入缓存前一致")
    void cacheCanBeSwitchedOff() {
        props.setEnabled(false);

        factory.invoke("queryWeather", "{\"city\":\"北京市\"}");
        factory.invoke("queryWeather", "{\"city\":\"北京市\"}");

        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("单参构造（测试/手工装配）默认不开缓存")
    void legacyConstructorHasNoCache() {
        ToolFactory plain = new ToolFactory(objectMapper);
        AtomicInteger hits = new AtomicInteger();
        plain.registerDynamic("t", "d", "{}", List.of(), true, args -> {
            hits.incrementAndGet();
            return "v";
        });

        plain.invoke("t", "{}");
        plain.invoke("t", "{}");

        assertThat(plain.toolCache().isEnabled()).isFalse();
        assertThat(hits.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("一轮多个工具调用：重复项只执行一次")
    void batchInvokeUsesCache() {
        List<String> results = factory.invokeAll(List.of(
                call("c1", "{\"city\":\"北京市\"}"),
                call("c2", "{\"city\":\"北京市\"}"),
                call("c3", "{\"city\":\"广州市\"}")));

        assertThat(results).containsExactly("25", "25", "25");
        assertThat(calls.get()).isEqualTo(2);
    }

    private ToolCall call(String id, String args) {
        return new ToolCall(id, "function", new ToolCallFunction("queryWeather", args));
    }
}
