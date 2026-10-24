package com.yangyun.llmai.ai.subagent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.ai.tool.ToolMeta;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 子 Agent 执行器
 * <p>
 * 在独立的消息上下文中运行子任务，隔离父 Agent 的上下文和工具集。
 * 子 Agent 使用只读工具集（默认），避免污染父任务的工作目录。
 */
@Component
public class SubagentExecutor {

    private static final Logger log = LoggerFactory.getLogger(SubagentExecutor.class);

    private static final Set<String> EXPLORE_TOOLS = Set.of(
            "read_file", "glob", "bash"
    );

    private static final Set<String> EDITOR_TOOLS = Set.of(
            "read_file", "glob", "bash", "write_file", "edit_file"
    );

    private final LlmChatClient chatClient;
    private final ToolFactory toolFactory;

    public SubagentExecutor(LlmChatClient chatClient, ToolFactory toolFactory) {
        this.chatClient = chatClient;
        this.toolFactory = toolFactory;
    }

    /**
     * 运行探索型子 Agent（只读工具）
     *
     * @param parentAgent 父 Agent
     * @param prompt      子任务提示词
     * @return 执行结果摘要
     */
    public SubagentResult runExplore(Agent parentAgent, String prompt) {
        return runSubagent(parentAgent, "explore", prompt, EXPLORE_TOOLS);
    }

    /**
     * 运行编辑型子 Agent（读写工具）
     *
     * @param parentAgent 父 Agent
     * @param prompt      子任务提示词
     * @return 执行结果摘要
     */
    public SubagentResult runEditor(Agent parentAgent, String prompt) {
        return runSubagent(parentAgent, "editor", prompt, EDITOR_TOOLS);
    }

    /**
     * 运行自定义工具集的子 Agent
     *
     * @param parentAgent 父 Agent
     * @param agentType   子 Agent 类型
     * @param prompt      子任务提示词
     * @param allowedTools 允许的工具列表
     * @return 执行结果摘要
     */
    public SubagentResult runSubagent(Agent parentAgent, String agentType, String prompt, Set<String> allowedTools) {
        String subAgentName = parentAgent.getName() + "-" + agentType + "-sub";
        log.info("🔀 启动子 Agent[{}]: type={}, prompt={}", subAgentName, agentType, truncate(prompt, 100));

        try {
            // 创建独立的子 Agent（只继承系统提示词的子集）
            Agent subAgent = Agent.builder(subAgentName)
                    .description("子 Agent: " + agentType)
                    .systemPrompt(buildSubagentSystemPrompt(parentAgent, agentType))
                    .build();

            // 获取可用工具
            List<String> toolNames = allowedTools.stream()
                    .filter(name -> toolFactory.get(name) != null)
                    .collect(Collectors.toList());

            if (toolNames.isEmpty()) {
                log.warn("⚠️ 子 Agent[{}] 无可用工具", subAgentName);
                return SubagentResult.error(subAgentName, "无可用工具");
            }

            // 运行独立的任务循环
            long start = System.currentTimeMillis();
            LlmResult result = chatClient.runWithToolsResult(subAgent, prompt, null, subAgentName);
            long elapsed = System.currentTimeMillis() - start;

            String summary = buildSummary(result, agentType, elapsed);
            log.info("✅ 子 Agent[{}] 完成: summary={}", subAgentName, truncate(summary, 200));

            int round = result.pauseState() != null ? result.pauseState().nextRound() : 0;
            return SubagentResult.ok(subAgentName, summary, round);
        } catch (Exception e) {
            log.error("❌ 子 Agent[{}] 执行失败: {}", subAgentName, e.getMessage(), e);
            return SubagentResult.error(subAgentName, e.getMessage());
        }
    }

    /**
     * 构建子 Agent 的系统提示词
     */
    private String buildSubagentSystemPrompt(Agent parentAgent, String agentType) {
        String basePrompt = parentAgent.getSystemPrompt();
        if (basePrompt == null || basePrompt.isBlank()) {
            basePrompt = "你是一个专业的任务执行助手。";
        }
        return """
                %s

                ## 子 Agent 模式
                你是主 Agent 派出的子任务执行者，专注于完成以下专项任务：
                
                **任务类型**: %s
                **执行范围**: 仅使用分配给你的工具，不要尝试其他操作
                
                ## 输出要求
                - 完成后返回结构化的结果摘要
                - 包含关键发现、执行步骤和最终结论
                - 如果遇到问题，清晰说明阻塞原因
                """.formatted(basePrompt, agentType.toUpperCase());
    }

    /**
     * 构建执行摘要
     */
    private String buildSummary(LlmResult result, String agentType, long elapsedMs) {
        StringBuilder sb = new StringBuilder();
        sb.append("[子Agent-").append(agentType).append("] ");
        sb.append("耗时: ").append(elapsedMs / 1000).append("秒, ");
        int round = result.pauseState() != null ? result.pauseState().nextRound() : 0;
        sb.append("轮次: ").append(round).append("\n");
        
        String text = result.text();
        if (text != null && !text.isBlank()) {
            sb.append(truncate(text, 500));
        }
        return sb.toString();
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}
