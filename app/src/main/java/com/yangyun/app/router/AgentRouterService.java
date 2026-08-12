package com.yangyun.app.router;

import com.yangyun.app.agent.ChatAgent;
import com.yangyun.app.agent.RouteAgent;
import com.yangyun.app.dto.RouteResult;
import com.yangyun.app.tool.AgentToolBindManager;
import com.yangyun.app.tool.Tool;
import com.yangyun.app.tool.ToolMeta;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@Slf4j
public class AgentRouterService {

    private final RouteAgent routeAgent;
    private final ChatAgent chatAgent;
    private final AgentToolBindManager toolBindManager;

    private static final String CHAT_AGENT_KEY = "chatAgentAgent";

    public AgentRouterService(RouteAgent routeAgent,
                              ChatAgent chatAgent,
                              AgentToolBindManager toolBindManager) {
        this.routeAgent = routeAgent;
        this.chatAgent = chatAgent;
        this.toolBindManager = toolBindManager;
    }

    public RouterResponse routeAndProcess(String userQuery) {
        log.info("=== 第一阶段：意图识别 ===");
        log.info("用户查询: {}", userQuery);

        RouteResult intentResult = identifyIntent(userQuery);
        log.info("识别意图: {}, 置信度: {}, 工具提示: {}",
                intentResult.intent(), intentResult.confidence(), intentResult.toolHint());

        log.info("=== 第二阶段：ChatAgent 处理（含工具调用） ===");
        String result = processWithChatAgent(userQuery, intentResult);
        log.info("处理完成，结果长度: {}", result.length());

        return new RouterResponse(intentResult, result);
    }

    private RouteResult identifyIntent(String userQuery) {
        try {
            return routeAgent.route(userQuery);
        } catch (Exception e) {
            log.error("意图识别失败，降级到通用对话", e);
            return new RouteResult("chat", 0.5, "chat", "none");
        }
    }

    private String processWithChatAgent(String userQuery, RouteResult intentResult) {
        try {
            String toolHint = intentResult.toolHint();

            if (needsTools(toolHint)) {
                List<ToolMeta> bindMeta = toolBindManager.getAgentBindTools(CHAT_AGENT_KEY);
                List<Tool> llmTools = toolBindManager.convertToLlmTools(bindMeta);
                log.info("启用工具调用，toolHint={}, 绑定工具数: {}", toolHint, llmTools.size());
                return chatAgent.chat(userQuery, llmTools);
            }

            return chatAgent.chat(userQuery);
        } catch (Exception e) {
            return "处理异常: " + e.getMessage();
        }
    }

    private boolean needsTools(String toolHint) {
        return toolHint != null
                && !toolHint.isBlank()
                && !"none".equalsIgnoreCase(toolHint);
    }

    public record RouterResponse(RouteResult intent, String result) {}
}