package com.yangyun.llmai.ai.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 大模型 functionCall（工具调用）结果缓存配置，前缀 {@code llm.tool-cache}：
 *
 * <pre>
 * llm:
 *   tool-cache:
 *     enabled: true              # 总开关
 *     ttl-seconds: 300           # 同 (工具名 + 参数) 的结果多久内直接复用
 *     max-entries: 200           # 最多缓存多少条（超出按 LRU 淘汰）
 *     max-value-chars: 100000    # 超过该长度的结果不进缓存（防止大返回值占内存）
 *     exclude-tools:             # 不缓存的工具名，支持尾部 * 前缀匹配
 *       - ProcessSystem
 *       - skill__*
 * </pre>
 *
 * <p>为什么要缓存：一次对话里大模型经常用同样的参数反复调同一个工具（意图识别后 Agent
 * 先查一次、追问时又查一次；多路由命中同一个工具），天气/新闻/行情/MCP 这类外部接口既慢
 * 又计费。缓存只作用于后端执行的工具，前端执行（executor=FRONTEND）与失败结果一律不缓存。</p>
 */
@ConfigurationProperties(prefix = "llm.tool-cache")
public class ToolCacheProperties {

    /** 总开关，false 时工具调用与改造前完全一致 */
    private boolean enabled = true;

    /** 缓存存活时间（秒）；<=0 表示不过期（只受 max-entries 约束） */
    private int ttlSeconds = 300;

    /** 最多缓存多少条结果 */
    private int maxEntries = 200;

    /** 结果超过该字符数就不进缓存（0 = 不限制） */
    private int maxValueChars = 100_000;

    /**
     * 不缓存的工具名。大小写不敏感；写成 {@code xxx*} 表示按前缀屏蔽一批工具
     * （例如系统命令类、每技能一个 function 的技能工具）。
     */
    private List<String> excludeTools = new ArrayList<>(List.of("ProcessSystem", "skill__*"));

    /**
     * 工具返回结果以这些前缀开头时不进缓存。
     *
     * <p>原因：错误结论不能固化。一次超时 / 一次安全拦截 / 一次参数报错，如果进了缓存，
     * 接下来 TTL 分钟内同参数的调用都会拿到这句「失败」，接回好了模型也不会再试。
     * 默认包含了 {@code OkHttpTool} 的失败与拦截文案前缀，
     * 自定义工具可以用自己的错误前缀往这里追加。</p>
     */
    private List<String> excludeResultPrefixes = new ArrayList<>(List.of(
            "【请求失败】", "【已拦截】", "【参数不合法】", "【工具未启用】"));

    /** 测试/手工装配用的「关闭缓存」配置 */
    public static ToolCacheProperties disabled() {
        ToolCacheProperties props = new ToolCacheProperties();
        props.setEnabled(false);
        return props;
    }

    // ==================== 手动 getter/setter（替代 Lombok @Getter/@Setter） ====================

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getTtlSeconds() { return ttlSeconds; }
    public void setTtlSeconds(int ttlSeconds) { this.ttlSeconds = ttlSeconds; }

    public int getMaxEntries() { return maxEntries; }
    public void setMaxEntries(int maxEntries) { this.maxEntries = maxEntries; }

    public boolean isCacheable(com.yangyun.llmai.ai.tool.ToolDefinition def) {
        return enabled && def.isCacheable();
    }

    public List<String> getExcludeTools() { return excludeTools; }
    public void setExcludeTools(List<String> excludeTools) { this.excludeTools = excludeTools; }

    public List<String> getExcludeResultPrefixes() { return excludeResultPrefixes; }
    public void setExcludeResultPrefixes(List<String> excludeResultPrefixes) { this.excludeResultPrefixes = excludeResultPrefixes; }

    public int getMaxValueChars() { return maxValueChars; }
    public void setMaxValueChars(int maxValueChars) { this.maxValueChars = maxValueChars; }

}
