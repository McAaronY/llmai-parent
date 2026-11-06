package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.yangyun.llmai.ai.config.ToolCacheProperties;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * functionCall 结果缓存：同样的 (工具名 + 参数) 在 TTL 内直接复用上一次的工具返回值。
 *
 * <p>典型收益：一轮对话里大模型常把 {@code queryWeather(city=北京市)} 连发两次
 * （意图识别一次、Agent 推理一次），第二次没必要再打 open-meteo。</p>
 *
 * <p>实现刻意保持简单：</p>
 * <ul>
 *   <li>存储用「访问顺序 + 容量上限」的 {@link LinkedHashMap}，天然 LRU，整体 synchronized
 *       （工具调用是分钟级并发，不需要分段锁）；</li>
 *   <li>key 里的参数 JSON 会先解析再按 key 排序重新序列化，
 *       这样 {@code {"a":1,"b":2}} 与 {@code {"b":2,"a":1}} 命中同一条缓存；</li>
 *   <li>过期在读取时惰性判断（不额外起清理线程，避免多一个后台组件）；</li>
 *   <li>工具重新注册 / 注销时按工具名清掉它的缓存，避免拿到旧实现的结果。</li>
 * </ul>
 *
 * <p>不做的事：不给「同一时刻并发进来的相同调用」做 single-flight 合并——同一轮并行的重复调用
 * 概率很低，多打一次外部接口的代价远小于引入复杂锁的代价。</p>
 */
//  (临时禁用 Lombok，手动声明 log)
public class ToolCallCache {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ToolCallCache.class);

    /** 失败结果的前缀：与 ToolFactory.invoke 里的错误文案保持一致，命中即不缓存 */
    private static final List<String> UNCACHABLE_PREFIXES = List.of("工具执行失败", "工具未注册");
    private final ToolCacheProperties props;
    /** 参数归一化用的 mapper：按 key 排序输出，保证等价参数生成同一个 key */
    private final ObjectMapper normalizer;

    /** key -> 缓存条目（accessOrder=true：最近读过的排到尾部，超容量时从头部淘汰） */
    private final Map<String, Entry> store;

    private long hits;
    private long misses;
    private long puts;
    private long evictions;

    public ToolCallCache(ToolCacheProperties props, ObjectMapper objectMapper) {
        this.props = props == null ? ToolCacheProperties.disabled() : props;
        this.normalizer = objectMapper.copy()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        this.store = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                boolean drop = size() > ToolCallCache.this.props.getMaxEntries();
                if (drop) {
                    evictions++;
                    log.debug("♻️ 工具缓存超容量({})，淘汰最久未用的条目: {}",
                            ToolCallCache.this.props.getMaxEntries(), eldest.getKey());
                }
                return drop;
            }
        };
    }

    /** 总开关 */
    public boolean isEnabled() {
        return props.isEnabled() && props.getMaxEntries() > 0;
    }

    /**
     * 这个工具本次要不要走缓存。
     *
     * <p>不缓存的情况：总开关关闭、前端执行的工具（结果本来就要等前端回喂）、
     * 工具自己声明了「不缓存」（{@code @AgentTool(cacheable=false)}，有副作用的写类工具）、
     * {@code exclude-tools} 命中的工具。</p>
     */
    public boolean cacheable(ToolDefinition definition) {
        if (!isEnabled() || definition == null) {
            return false;
        }
        if (definition.executor() != ToolExecutor.BACKEND) {
            return false;
        }
        if (!definition.isCacheable()) {
            return false;
        }
        return !excluded(definition.name());
    }

    /** 工具名是否被排除（大小写不敏感，尾部 {@code *} 表示前缀匹配） */
    public boolean excluded(String toolName) {
        if (toolName == null || props.getExcludeTools() == null) {
            return false;
        }
        String lower = toolName.toLowerCase(Locale.ROOT);
        for (String pattern : props.getExcludeTools()) {
            if (pattern == null || pattern.isBlank()) {
                continue;
            }
            String p = pattern.trim().toLowerCase(Locale.ROOT);
            if (p.endsWith("*")) {
                if (lower.startsWith(p.substring(0, p.length() - 1))) {
                    return true;
                }
            } else if (p.equals(lower)) {
                return true;
            }
        }
        return false;
    }

    /** 生成缓存 key：工具名 + 归一化后的参数 JSON */
    public String keyOf(String toolName, String argsJson) {
        return toolName + "|" + canonicalArgs(argsJson);
    }

    /** 读取缓存（过期即删并记 miss）；未命中返回 null */
    public String get(String key) {
        long now = System.currentTimeMillis();
        synchronized (store) {
            Entry entry = store.get(key);
            if (entry == null) {
                misses++;
                return null;
            }
            if (entry.expired(now)) {
                store.remove(key);
                misses++;
                log.debug("♻️ 工具缓存过期: {}", key);
                return null;
            }
            hits++;
            return entry.result;
        }
    }

    /** 命中剩余有效期（毫秒），未命中返回 0，供日志用 */
    public long remainingMillis(String key) {
        synchronized (store) {
            Entry entry = store.get(key);
            if (entry == null) {
                return 0;
            }
            return Math.max(0, entry.expireAt - System.currentTimeMillis());
        }
    }

    /**
     * 写入缓存。失败文案、超长结果不入缓存（前者会把错误固化 5 分钟，后者会白占内存）。
     *
     * <p>「失败文案」的判定：框架级前缀（{@link #UNCACHABLE_PREFIXES}）+ 配置里的
     * {@code exclude-result-prefixes}（工具自己的错误/拦截文案前缀）。</p>
     *
     * @return 是否真的写进去了
     */
    public boolean put(String key, String result) {
        if (!isEnabled() || result == null || notWorthCaching(result)) {
            return false;
        }
        synchronized (store) {
            store.put(key, new Entry(result, expireAt()));
            puts++;
        }
        return true;
    }

    /** 清空全部缓存（工具重载、运维排障用） */
    public void clear() {
        synchronized (store) {
            int before = store.size();
            store.clear();
            log.info("♻️ 工具缓存已清空: {} 条", before);
        }
    }

    /** 清掉某个工具的全部缓存；工具重新注册/注销时调用 */
    public void clearTool(String toolName) {
        if (toolName == null) {
            return;
        }
        synchronized (store) {
            int before = store.size();
            store.keySet().removeIf(key -> key.startsWith(toolName + "|"));
            int removed = before - store.size();
            if (removed > 0) {
                log.info("♻️ 工具 {} 变更，清理其缓存 {} 条", toolName, removed);
            }
        }
    }

    /** 当前缓存条目数 */
    public int size() {
        synchronized (store) {
            return store.size();
        }
    }

    /** 统计快照（日志/自检用） */
    public Stats stats() {
        synchronized (store) {
            long total = hits + misses;
            double rate = total == 0 ? 0d : (double) hits / total;
            return new Stats(isEnabled(), store.size(), props.getMaxEntries(), props.getTtlSeconds(),
                    hits, misses, puts, evictions, Math.round(rate * 10000) / 100d);
        }
    }

    @Override
    public String toString() {
        return stats().toString();
    }

    // ==================== 内部 ====================

    private boolean notWorthCaching(String result) {
        if (result.isBlank()) {
            return true;
        }
        for (String prefix : UNCACHABLE_PREFIXES) {
            if (result.startsWith(prefix)) {
                return true;
            }
        }
        // 注意：这里读的是「结果前缀」黑名单（exclude-result-prefixes），
        // 不是「排除工具」名单（exclude-tools）。两者混用会导致错误结论被缓存。
        List<String> configured = props.getExcludeResultPrefixes();
        if (configured != null) {
            for (String prefix : configured) {
                if (prefix != null && !prefix.isBlank() && result.startsWith(prefix.trim())) {
                    log.debug("♻️ 结果前缀 {} 命中 exclude-result-prefixes，不进缓存", prefix);
                    return true;
                }
            }
        }
        return props.getMaxValueChars() > 0 && result.length() > props.getMaxValueChars();
    }

    private long expireAt() {
        long ttl = props.getTtlSeconds();
        return ttl <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() + ttl * 1000L;
    }

    /** 参数 JSON 归一化：解析失败时退回原样（去空白），保证不因脏参数抛异常 */
    private String canonicalArgs(String argsJson) {
        if (argsJson == null || argsJson.isBlank()) {
            return "{}";
        }
        try {
            Object parsed = normalizer.readValue(argsJson, Object.class);
            return normalizer.writeValueAsString(parsed);
        } catch (Exception e) {
            log.debug("♻️ 工具参数不是合法 JSON，按原文做缓存 key: {}", e.getMessage());
            return argsJson.trim();
        }
    }

    /** 一条缓存 */
    private record Entry(String result, long expireAt) {
        boolean expired(long now) {
            return now >= expireAt;
        }
    }

    /**
     * 缓存统计。
     *
     * @param hitRatePercent 命中率百分比（get 调用里的命中占比）
     */
    public record Stats(boolean enabled, int size, int maxEntries, long ttlSeconds,
                        long hits, long misses, long puts, long evictions, double hitRatePercent) {
    }
}
