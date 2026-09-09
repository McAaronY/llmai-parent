package com.yangyun.llmai.ai.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.dto.RouteList;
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
 *   <li>组装能力清单 + 动态路由示例 + 近 N 轮的路由上下文，发给大模型进行决策</li>
 *   <li>返回目标 Agent 与工具提示，并附带本次消耗的 model / token 用量</li>
 * </ul>
 *
 * <p><b>路由上下文（路由级"记忆"）</b>：每次成功识别后，会把
 * {@code (用户原始问题 → 命中 targetAgent)} 写入内部记忆（key = {@link #ROUTER_MEMORY_KEY}），
 * 下一次识别时拼到 system prompt 末尾。
 * 这样大模型可以"看到前几轮用户的提问被分到哪个 Agent"，显著减少误判/幻觉。
 * 上下文容量由 {@link AgentConfigProperties#getMemoryMaxRounds()} 控制。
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
            你是一个意图识别专家。你的任务是分析用户查询，识别用户意图。如果没有匹配到合适的条件,需要继续提问用户并且返回自身agent

            用户可用的能力：
            {{AGENT_LIST}}

            请严格按照以下JSON格式返回，不要包含任何其他文字：
            [{"intent":"意图类别","confidence":"0.0到1.0的置信度","targetAgent":"目标Agent名称","toolHint":"需要调用的工具名或none","message":"询问用户的真实意图"}]

            targetAgent 必须从上面可用能力列表里面选取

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
            String systemPrompt = SYSTEM_PROMPT_TEMPLATE
                    .replace("{{AGENT_LIST}}", registry.describeAll())
                    .replace("{{EXAMPLES}}", buildExamples())
                    .replace("{{ROUTE_HISTORY}}", buildRouteHistory());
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
     * 动态拼装 few-shot 示例：遍历注册表中声明了 routeExample 的 Agent。
     * 格式：用户问题=>工具名或none（无 => 后缀时 toolHint 取 none）。
     * 若无任何 Agent 声明示例，则退化为一条默认闲聊示例，避免提示词缺少 few-shot。
     */
    private String buildExamples() {
        StringBuilder sb = new StringBuilder("示例：\n");
        boolean any = false;
        for (Agent agent : registry.list()) {
            String raw = agent.getRouteExample();
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String query = raw.trim();
            String toolHint = "none";
            int sep = raw.indexOf("=>");
            if (sep > 0) {
                query = raw.substring(0, sep).trim();
                String hint = raw.substring(sep + 2).trim();
                if (!hint.isEmpty()) {
                    toolHint = hint;
                }
            }
            any = true;
            sb.append("用户：").append(query).append('\n')
              .append("返回：[{\"intent\":\"agent_route\",\"confidence\":0.95,\"targetAgent\":\"")
              .append(agent.getName()).append("\",\"toolHint\":\"").append(toolHint)
              .append("\",\"message\":\"\"}]\n\n");
        }
        if (!any) {
            sb.append("用户：你好\n")
              .append("返回：[{\"intent\":\"chat\",\"confidence\":0.9,\"targetAgent\":\"")
              .append(DEFAULT_AGENT).append("\",\"toolHint\":\"none\",\"message\":\"\"}]");
        }
        return sb.toString().trim();
    }

    /**
     * 拼装近 N 轮的路由上下文（仅展示"用户问题 + 命中的 targetAgent"，不暴露中间对话），
     * 帮助大模型在多轮中保持路由一致性，减少把同主题问题分到不同 Agent 的幻觉。
     */
    private String buildRouteHistory() {
        try {
            List<MemoryEntry> history =
                    memoryService.getRecentHistory(ROUTER_MEMORY_KEY, props.getMemoryMaxRounds());
            if (history == null || history.isEmpty()) {
                return "";
            }
            StringBuilder sb = new StringBuilder("\n\n近几轮路由参考（同一用户的连续问题倾向于保持路由一致，除非用户明显换话题）：\n");
            // 历史按"一上一下"组织（user=原始问题, assistant=命中的 targetAgent）
            // assistant.content 为 "FALLBACK:<agent>:<异常类名>" 表示上一轮路由失败、降级处理
            for (int i = 0; i < history.size(); i += 2) {
                MemoryEntry user = history.get(i);
                MemoryEntry assistant = (i + 1 < history.size()) ? history.get(i + 1) : null;
                if (user == null || !"user".equals(user.role())) {
                    continue;
                }
                sb.append("- 之前用户问：\"").append(user.content()).append('"');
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
