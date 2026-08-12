package com.yangyun.app.router;

import com.yangyun.app.agent.ChatAgent;
import com.yangyun.app.agent.OrderAgent;
import com.yangyun.app.agent.RouteAgent;
import com.yangyun.app.agent.WeatherAgent;
import com.yangyun.app.dto.IntentTask;
import com.yangyun.app.dto.RouteResult;
import com.yangyun.app.tool.Tool;
import com.yangyun.app.tool.ToolMeta;
import com.yangyun.app.tool.AgentToolBindManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
@Slf4j
public class AgentRouterService {

    private final RouteAgent routeAgent;
    private final ChatAgent chatAgent;
    private final WeatherAgent weatherAgent;
    private final OrderAgent orderAgent;
    private final AgentToolBindManager toolBindManager;
    private final ResultMerger resultMerger;

    private static final String CHAT_AGENT_KEY = "chatAgentAgent";
    private static final String WEATHER_AGENT_KEY = "weatherAgentAgent";
    private static final String ORDER_AGENT_KEY = "orderAgentAgent";

    public AgentRouterService(RouteAgent routeAgent,
                              ChatAgent chatAgent,
                              WeatherAgent weatherAgent,
                              OrderAgent orderAgent,
                              AgentToolBindManager toolBindManager,
                              ResultMerger resultMerger) {
        this.routeAgent = routeAgent;
        this.chatAgent = chatAgent;
        this.weatherAgent = weatherAgent;
        this.orderAgent = orderAgent;
        this.toolBindManager = toolBindManager;
        this.resultMerger = resultMerger;
    }

    public RouterResponse routeAndProcess(String userQuery) {
        log.info("=== 第一阶段：意图识别 ===");
        log.info("用户查询: {}", userQuery);

        RouteResult routeResult = identifyIntent(userQuery);
        if (routeResult == null || routeResult.tasks() == null || routeResult.tasks().isEmpty()) {
            log.warn("意图识别无结果，降级到通用对话");
            String fallback = executeAgent("chat", "chat", userQuery, List.of());
            return new RouterResponse(new RouteResult(List.of(new IntentTask("fallback", "chat", userQuery, List.of(), 0.5)), "降级"), fallback);
        }

        log.info("识别意图数: {}, 概述: {}", routeResult.tasks().size(), routeResult.summary());
        routeResult.tasks().forEach(t ->
                log.info("  - intent={}, agent={}, subQuery={}, tools={}", t.intent(), t.agent(), t.subQuery(), t.tools()));

        log.info("=== 第二阶段：多 Agent 并行/顺序处理 ===");
        List<ResultMerger.TaskResult> taskResults = new ArrayList<>();
        for (IntentTask task : routeResult.tasks()) {
            try {
                log.info("执行 task: agent={}, subQuery={}", task.agent(), task.subQuery());
                String result = executeAgent(task.intent(), task.agent(), task.subQuery(), task.tools());
                taskResults.add(new ResultMerger.TaskResult(task.intent(), task.agent(), task.subQuery(), result));
            } catch (Exception e) {
                log.error("task 执行失败: {}", task, e);
                taskResults.add(new ResultMerger.TaskResult(task.intent(), task.agent(), task.subQuery(), "处理异常: " + e.getMessage()));
            }
        }

        log.info("=== 第三阶段：结果合并 ===");
        String finalResult = resultMerger.merge(userQuery, taskResults);
        log.info("处理完成，最终结果长度: {}", finalResult.length());

        return new RouterResponse(routeResult, finalResult);
    }

    private RouteResult identifyIntent(String userQuery) {
        try {
            return routeAgent.route(userQuery);
        } catch (Exception e) {
            log.error("意图识别失败", e);
            return null;
        }
    }

    private String executeAgent(String intent, String agentKey, String subQuery, List<String> toolNames) {
        try {
            List<Tool> tools = resolveTools(agentKey, toolNames);

            return switch (agentKey) {
                case "chat" -> tools.isEmpty() ? chatAgent.chat(subQuery) : chatAgent.chat(subQuery, tools);
                case "weather" -> tools.isEmpty() ? weatherAgent.chat(subQuery) : weatherAgent.chat(subQuery, tools);
                case "order" -> tools.isEmpty() ? orderAgent.chat(subQuery) : orderAgent.chat(subQuery, tools);
                default -> {
                    log.warn("未注册 agent={}, 降级到 chat", agentKey);
                    yield tools.isEmpty() ? chatAgent.chat(subQuery) : chatAgent.chat(subQuery, tools);
                }
            };
        } catch (Exception e) {
            throw new RuntimeException("Agent[" + agentKey + "] 执行异常: " + e.getMessage(), e);
        }
    }

    private List<Tool> resolveTools(String agentKey, List<String> toolNames) {
        if (toolNames == null || toolNames.isEmpty()) {
            return List.of();
        }
        List<ToolMeta> allMeta = toolBindManager.getAgentBindTools(agentKey + "Agent");
        if (allMeta.isEmpty()) {
            allMeta = toolBindManager.getAgentBindTools(agentKey);
        }

        List<ToolMeta> filtered = allMeta.stream()
                .filter(m -> toolNames.contains(m.funcName()))
                .toList();

        if (filtered.isEmpty()) {
            filtered = allMeta;
        }

        return toolBindManager.convertToLlmTools(filtered);
    }

    public record RouterResponse(RouteResult intent, String result) {}
}
