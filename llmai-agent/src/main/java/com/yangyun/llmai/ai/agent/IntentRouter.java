package com.yangyun.llmai.ai.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.RouteResult;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.memory.AgentMemoryService;
import com.yangyun.llmai.ai.memory.MemoryEntry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 意图识别 Agent：
 * <ul>
 *   <li>收集系统里已注册的全部 Agent（建造者/配置/HTTP 新建的都在内）</li>
 *   <li>提示词只发「Agent 名 + 一句话能力」清单（外加少量示例与最近几轮路由），
 *       不把人设规则、RAG 说明、系统提示词、模型配置发给路由模型，详见 docs/LLM_PROMPT_TOOL_CACHE_LOG.md</li>
 *   <li>返回目标 Agent 与工具提示，并附带本次消耗的 model / token 用量</li>
 * </ul>
 *
 * <p><b>路由上下文（路由级"记忆"）</b>：每次成功识别后，会把
 * {@code (用户原始问题 → 命中 targetAgent)} 写入内部记忆（key = {@link #ROUTER_MEMORY_KEY}），
 * 下一次识别时拼到 system prompt 末尾。
 * 这样大模型可以"看到前几轮用户的提问被分到哪个 Agent"，显著减少误判/幻觉。
 * 上下文容量由 {@code llm.router.history-rounds} 控制（与业务对话的 memory-max-rounds 无关）。
 * </p>
 *
 * <p>大模型不可用或返回异常时，降级路由到默认对话 Agent，保证链路不中断。</p>
 */
@Component
@Slf4j
public class IntentRouter {

    public static final String DEFAULT_AGENT = "chatAgent";
    private static final String ROUTER_CONFIG_KEY = "routerAgent";

    /** 路由级"记忆"专用 key，与业务 agent 的记忆隔离 */
    public static final String ROUTER_MEMORY_KEY = "__intent_router__";

    private static final String SYSTEM_PROMPT_TEMPLATE = """
            你是意图识别器。从下面的 Agent 清单里选出能处理用户查询的那个。

            Agent 清单（格式：名称: 能做什么）：
            {{AGENT_LIST}}

            只输出 JSON 数组，不要任何解释文字，格式：
            [{"intent":"简短意图","confidence":0.95,"targetAgent":"清单里的名称","toolHint":"none 或工具名","message":"需要追问用户时才写"}]

            规则：
            1. targetAgent 逐字取自上面的清单，一个都不能编；
            2. 清单里没有一个能处理时，targetAgent 用 {{DEFAULT_AGENT}}，并在 message 里问用户真正想要什么；
            3. toolHint 只填清单里那个 Agent 标注过的工具，否则填 none；
            4. 只输出 JSON。
            {{EXAMPLES}}
            {{ROUTE_HISTORY}}
            """;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final LlmChatClient chatClient;
    private final AgentRegistry registry;
    private final AgentMemoryService memoryService;
    private final AgentConfigProperties props;

    public IntentRouter(LlmChatClient chatClient,
                        AgentRegistry registry,
                        AgentMemoryService memoryService,
                        AgentConfigProperties props) {
        this.chatClient = chatClient;
        this.registry = registry;
        this.memoryService = memoryService;
        this.props = props;
    }

    /**
     * 意图识别：用户问题 → [{intent, confidence, targetAgent, toolHint, message}]
     * 按置信度从高到低排序。
     */
    public List<RouteResult> recognize(String userQuery) {
        if (registry.isEmpty()) {
            log.warn("注册中心无可用 Agent，使用默认路由 {}", DEFAULT_AGENT);
            return List.of(fallback());
        }
        try {
            AgentConfigProperties.Router router = props.getRouter();
            // 只给「有哪些 Agent」：名字 + 一句话能力，不塞 RAG 说明/人设规则/模型配置
            String agentList =
                    registry.describeAll(router.getAgentDescMaxChars(), router.isIncludeKnowledgeBases());
            String systemPrompt = SYSTEM_PROMPT_TEMPLATE
                    .replace("{{AGENT_LIST}}", agentList)
                    .replace("{{DEFAULT_AGENT}}", DEFAULT_AGENT)
                    .replace("{{EXAMPLES}}", buildExamples(router))
                    .replace("{{ROUTE_HISTORY}}", buildRouteHistory(router));
            log.debug("🧭 路由提示词: {}字（Agent 清单 {}字，Agent {} 个，示例上限={} 历史上限={} 轮）",
                    systemPrompt.length(), agentList.length(), registry.list().size(),
                    router.getMaxExamples(), router.getHistoryRounds());
            LlmResult llmResult = chatClient.simpleChatResult(ROUTER_CONFIG_KEY, systemPrompt, userQuery);
            String raw = llmResult.text();
            String json = chatClient.extractJson(raw);
            List<RouteResult> routes = parse(json).stream()
                    .filter(r -> r.targetAgent() != null && !r.targetAgent().isBlank())
                    .map(r -> r.withRuntime(llmResult.model(), llmResult.usage()))
                    .sorted(Comparator.comparing(RouteResult::confidence,
                            Comparator.nullsLast(Comparator.reverseOrder())))
                    .toList();
            if (routes.isEmpty()) {
                log.warn("意图识别结果为空，降级默认路由");
                return List.of(fallback());
            }

            // 记录路由上下文：只记"用户原问题 → 第一命中 agent"
            String primaryTarget = routes.get(0).targetAgent();
            appendRouteHistory(userQuery, primaryTarget);

            routes.forEach(r -> log.info("🎯 意图: {} 置信度: {} → 目标Agent: {} 工具提示: {} | model={} tokens={}",
                    r.intent(), r.confidence(), r.targetAgent(), r.toolHint(),
                    r.model(), r.usage()));
            return routes;
        } catch (Exception e) {
            // 记录失败历史：原始问题 + 降级目标 + 异常类名，供后续路由参考
            // 这样 LLM 下次看到 "上一轮是 fallback → chatAgent" 的提示，能意识到上轮失败，
            // 避免连续多轮都降级。
            String fallbackTarget = fallback().targetAgent();
            appendRouteHistory(userQuery, "FALLBACK:" + fallbackTarget + ":" + e.getClass().getSimpleName());
            // 同时落到记忆实体的「异常记录」，按 sessionId 可以追整条链路
            memoryService.recordException(AgentMemoryService.DEFAULT_SESSION_ID, ROUTER_MEMORY_KEY,
                    "意图识别降级", e.getClass().getSimpleName() + ": " + e.getMessage());
            log.error("意图识别失败，降级到默认对话 Agent {}", fallbackTarget, e);
            return List.of(fallback());
        }
    }

    /** 解析失败时兜底：直接交给默认对话 Agent */
    public RouteResult fallback() {
        return new RouteResult("fallback", 0.0, DEFAULT_AGENT, "none",
                "意图识别不可用，已使用默认对话 Agent");
    }

    /**
     * 动态拼装 few-shot 示例：只从声明了 {@code routeExample} 的 Agent 里取，
     * 每个 Agent 最多一行，总数受 {@code llm.router.max-examples} 限制。
     *
     * <p>示例按 Agent 名排序后取，保证同一套 Agent 每次生成一模一样的 prompt
     * （注册表是 ConcurrentHashMap，不排序会导致 prompt 随机排序，模型效果与缓存都不稳定）。</p>
     *
     * <p>格式：用户问题=>工具名或none（无 {@code =>} 后缀时 toolHint 取 none）。</p>
     */
    private String buildExamples(AgentConfigProperties.Router router) {
        int max = router.getMaxExamples();
        if (max <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder("\n示例：\n");
        int count = 0;
        List<Agent> sorted = registry.list().stream()
                .filter(a -> !a.getRouteExample().isBlank())
                .sorted(Comparator.comparing(Agent::getName))
                .toList();
        for (Agent agent : sorted) {
            if (count >= max) {
                break;
            }
            // route-example 可以写多行（同一 Agent 多个问法），路由只取第一行就够了
            for (String rawLine : agent.getRouteExample().split("\\r?\\n")) {
                if (rawLine.isBlank()) {
                    continue;
                }
                String line = rawLine.trim();
                String query = line;
                String toolHint = "none";
                int sep = line.indexOf("=>");
                if (sep > 0) {
                    query = line.substring(0, sep).trim();
                    String hint = line.substring(sep + 2).trim();
                    if (!hint.isEmpty()) {
                        toolHint = hint;
                    }
                }
                count++;
                sb.append("用户：").append(cut(query, router.getExampleQueryMaxChars())).append('\n')
                  .append("返回：[{\"intent\":\"agent_route\",\"confidence\":0.95,\"targetAgent\":\"")
                  .append(agent.getName()).append("\",\"toolHint\":\"").append(toolHint)
                  .append("\",\"message\":\"\"}]\n");
                break;
            }
        }
        if (count == 0) {
            // 一个示例都没声明时，给一条默认闲聊示例，保证 few-shot 不缺
            sb.append("用户：你好\n")
              .append("返回：[{\"intent\":\"chat\",\"confidence\":0.9,\"targetAgent\":\"")
              .append(DEFAULT_AGENT).append("\",\"toolHint\":\"none\",\"message\":\"\"}]\n");
        }
        return sb.toString().trim();
    }

    /**
     * 拼装近 N 轮的路由上下文（仅展示"用户问题 + 命中的 targetAgent"，不暴露中间对话），
     * 帮助大模型在多轮中保持路由一致性，减少把同主题问题分到不同 Agent 的幻觉。
     *
     * <p>轮数与问题长度由 {@code llm.router.history-*} 控制：历史只用来判「话题是否延续」，
     * 回带太多轮只会白烧 token。</p>
     */
    private String buildRouteHistory(AgentConfigProperties.Router router) {
        int rounds = router.getHistoryRounds();
        if (rounds <= 0) {
            return "";
        }
        try {
            List<MemoryEntry> history = memoryService.getRecentHistory(ROUTER_MEMORY_KEY, rounds);
            if (history == null || history.isEmpty()) {
                return "";
            }
            StringBuilder sb = new StringBuilder("\n\n近几轮路由参考（同一用户的连续问题默认保持路由一致，除非明显换话题）：\n");
            // 历史按"一上一下"组织（user=原始问题, assistant=命中的 targetAgent）
            // assistant.content 为 "FALLBACK:<agent>:<异常类名>" 表示上一轮路由失败、降级处理
            for (int i = 0; i < history.size(); i += 2) {
                MemoryEntry user = history.get(i);
                MemoryEntry assistant = (i + 1 < history.size()) ? history.get(i + 1) : null;
                if (user == null || !"user".equals(user.role())) {
                    continue;
                }
                sb.append("- 之前用户问：\"").append(cut(user.content(), router.getHistoryQueryMaxChars())).append('"');
                if (assistant != null && "assistant".equals(assistant.role())) {
                    String target = assistant.content();
                    if (target.startsWith("FALLBACK:")) {
                        // FALLBACK:<agent>:<exceptionClassName> 拆出来渲染
                        String[] parts = target.split(":", 3);
                        String agent = parts.length > 1 ? parts[1] : DEFAULT_AGENT;
                        String reason = parts.length > 2 ? parts[2] : "unknown";
                        sb.append(" → 路由失败降级到 ").append(agent)
                          .append("（原因：").append(reason).append("）");
                    } else {
                        sb.append(" → 路由到 ").append(target);
                    }
                }
                sb.append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            // 记忆层异常不应阻塞意图识别
            log.warn("读取路由历史失败，跳过: {}", e.getMessage());
            return "";
        }
    }

    /** 写入路由上下文（user=原始问题, assistant=命中的 targetAgent） */
    private void appendRouteHistory(String userQuery, String targetAgent) {
        try {
            memoryService.append(ROUTER_MEMORY_KEY, "user", userQuery);
            memoryService.append(ROUTER_MEMORY_KEY, "assistant", targetAgent);
        } catch (Exception e) {
            log.warn("写入路由历史失败: {}", e.getMessage());
        }
    }

    /** 超长按字符数裁短（<=0 不裁），用于控制路由 prompt 体量 */
    private static String cut(String text, int maxChars) {
        if (text == null || maxChars <= 0 || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxChars) + "…";
    }

    /** 宽容解析：同时兼容纯数组 [...] 与 {"routeResult":[...]} 两种返回形态 */
    public List<RouteResult> parse(String json) {
        try {
            JsonNode node = MAPPER.readTree(json);
            JsonNode arr = node == null ? null : (node.isArray() ? node : node.path("routeResult"));
            List<RouteResult> list = new ArrayList<>();
            if (arr != null && arr.isArray()) {
                arr.forEach(n -> list.add(MAPPER.convertValue(n, RouteResult.class)));
            }
            return list;
        } catch (Exception e) {
            throw new IllegalStateException("意图 JSON 解析失败: " + json, e);
        }
    }

    /** 测试 / 运维用：清空路由级"记忆" */
    public void clearRouteHistory() {
        memoryService.clear(ROUTER_MEMORY_KEY);
    }
}
