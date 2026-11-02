package com.yangyun.llmai.ai.agent;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 注册中心：
 * <ul>
 *   <li>启动时从配置（llm.agents.*）引导注册</li>
 *   <li>支持运行时通过 HTTP 动态新建 / 注销 Agent</li>
 *   <li>为意图识别提供全部 Agent 的能力清单</li>
 * </ul>
 */
@Component
//  (临时禁用 Lombok，手动声明 log)
public class AgentRegistry {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AgentRegistry.class);

    private final Map<String, Agent> agents = new ConcurrentHashMap<>();

    /** 注册 Agent，重名抛异常 */
    public void register(Agent agent) {
        if (agents.putIfAbsent(agent.getName(), agent) != null) {
            throw new IllegalStateException("Agent 已存在: " + agent.getName());
        }
        log.info("✅ 注册 Agent: {}", agent);
    }

    /** 注册或覆盖（HTTP 重建场景） */
    public Agent registerOrReplace(Agent agent) {
        Agent old = agents.put(agent.getName(), agent);
        if (old != null) {
            log.warn("⚠️ Agent {} 已存在，执行覆盖注册", agent.getName());
        } else {
            log.info("✅ 注册 Agent: {}", agent);
        }
        return agent;
    }

    public Optional<Agent> get(String name) {
        return Optional.ofNullable(agents.get(name));
    }

    public Agent require(String name) {
        Agent agent = agents.get(name);
        if (agent == null) {
            throw new IllegalArgumentException("未找到 Agent: " + name + ", 可用: " + agents.keySet());
        }
        return agent;
    }

    public boolean remove(String name) {
        return agents.remove(name) != null;
    }

    public Collection<Agent> list() {
        return List.copyOf(agents.values());
    }

    public boolean isEmpty() {
        return agents.isEmpty();
    }

    /**
     * 供意图识别大模型使用的能力清单（默认形式：只给名字 + 描述原文）。
     */
    public String describeAll() {
        return describeAll(0, false);
    }

    /**
     * 供意图识别大模型使用的能力清单，一行一个：{@code - name: 一句话能力}。
     *
     * <p>路由模型只需要知道「有哪些 Agent、分别能做什么」，所以这里刻意不往下塞：
     * Agent 的系统提示词、模型/温度配置、RAG 说明文本、路由示例等一概不带——
     * 那些信息对选 Agent 没用，只会让 prompt 变长、模型被无关文本带偏。</p>
     *
     * @param descMaxChars            描述最多保留多少字符（&lt;=0 不截断）；
     *                                描述里 {@code |}、换行之后的内容属于人设规则，不参与路由
     * @param includeKnowledgeBases   是否额外列出关联知识库的名字（只列名字，不带说明文字）
     */
    public String describeAll(int descMaxChars, boolean includeKnowledgeBases) {
        return describeAll(descMaxChars, includeKnowledgeBases, List.of());
    }

    /**
     * 同上，额外支持把某些 Agent 从清单里拿掉。
     *
     * <p>典型用法：意图识别不该把「routerAgent 自己」列进候选——2026-09-16 现场里
     * 清单多这一行，模型更容易把路由当成闲聊。</p>
     *
     * <p>输出永远按 Agent 名排序：注册表是 ConcurrentHashMap，不排序同一套配置每次重启
     * prompt 字面都不一样，路由结果会飘、上游 prompt 缓存也全废。</p>
     */
    public String describeAll(int descMaxChars, boolean includeKnowledgeBases, List<String> excludeNames) {
        return describeAll(descMaxChars, includeKnowledgeBases, excludeNames, false);
    }

    /**
     * 同上，可选择带上每个 Agent 的工具名。
     *
     * <p>工具名比中文描述更能说明「谁能干什么」：描述写"通用对话助手"看不出来它能抓网页，
     * 但 {@code [工具: httpGet]} 一眼就看得出来。</p>
     *
     * <p>路由模型不需要知道全部 50+ 个 fuyao 工具细节，只需要知道能力类别。
     * 本方法自动把工具按前缀分组统计（如 fuyao-a-share: 21, fuyao-fund: 28, fe_Echarts: 1），
     * 既保留能力判断依据，又避免 prompt 被几十个工具名撑爆。</p>
     */
    public String describeAll(int descMaxChars, boolean includeKnowledgeBases, List<String> excludeNames,
                              boolean includeTools) {
        StringBuilder sb = new StringBuilder();
        list().stream()
                .filter(a -> excludeNames == null || !excludeNames.contains(a.getName()))
                .sorted(Comparator.comparing(Agent::getName))
                .forEach(a -> {
                    sb.append("- ").append(a.getName())
                      .append(": ").append(briefDescription(a.getDescription(), descMaxChars));
                    if (includeTools && !a.getTools().isEmpty()) {
                        sb.append(" [工具: ").append(summarizeToolsForRouting(a.getTools())).append(']');
                    }
                    String kbs = includeKnowledgeBases ? knowledgeBases(a) : "";
                    if (!kbs.isEmpty()) {
                        sb.append(" [知识库: ").append(kbs).append(']');
                    }
                    sb.append('\n');
                });
        return sb.toString().stripTrailing();
    }

    /**
     * 为路由提示词生成工具摘要：直接列出工具名，用逗号分隔。
     * 如: httpGet, httpRequest, fuyao-a-share__get_stock_quote, fe_Echarts
     */
    private String summarizeToolsForRouting(List<String> tools) {
        return String.join(",", tools);
    }

    /**
     * 只取描述里「能做什么」那一句：{@code |}、{@code ｜}、换行之后的文字是人设约束
     * （例如「禁止输出其他模型」），对路由没有帮助，直接丢掉。
     */
    static String briefDescription(String description, int maxChars) {
        if (description == null || description.isBlank()) {
            return "(未提供描述)";
        }
        String first = description.split("[|｜\\n]")[0].trim();
        if (first.isEmpty()) {
            first = description.trim();
        }
        if (maxChars > 0 && first.length() > maxChars) {
            return first.substring(0, maxChars) + "…";
        }
        return first;
    }

    /** RAG 元数据里的知识库名列表（压成一行，没有则空串） */
    private static String knowledgeBases(Agent agent) {
        Map<String, Object> rag = agent.getRagMetadata();
        if (rag == null || rag.isEmpty()) {
            return "";
        }
        Object kbs = rag.get("knowledge-bases");
        if (kbs == null) {
            return "";
        }
        if (kbs instanceof Collection<?> collection) {
            return collection.stream().map(String::valueOf)
                    .filter(s -> !s.isBlank()).reduce((x, y) -> x + "," + y).orElse("");
        }
        return String.valueOf(kbs).trim();
    }
}
