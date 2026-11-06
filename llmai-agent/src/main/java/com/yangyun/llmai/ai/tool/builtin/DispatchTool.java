package com.yangyun.llmai.ai.tool.builtin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.dto.LlmResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Agent 调度工具：允许 chatAgent（或其它 Agent）主动调度另一个 Agent 处理子任务。
 *
 * <p>用法：当 Agent 发现用户需求超出自身能力（如需查股票、生成图片、写博客），
 * 可调用本工具把子任务委派给专门的 Agent，拿到结果后整合回答。</p>
 *
 * <p>参数：</p>
 * <ul>
 *   <li>targetAgent: 目标 Agent 名称（必须在注册中心存在）</li>
 *   <li>query: 传给目标 Agent 的查询/指令</li>
 *   <li>attachments: 可选，多模态附件（图片等）</li>
 * </ul>
 *
 * <p>返回：目标 Agent 的完整回答文本</p>
 */
@Component
public class DispatchTool {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DispatchTool.class);

    private final AgentRegistry agentRegistry;
    private final ObjectProvider<LlmChatClient> chatClientProvider;
    private final ObjectMapper objectMapper;

    public DispatchTool(AgentRegistry agentRegistry,
                        ObjectProvider<LlmChatClient> chatClientProvider,
                        ObjectMapper objectMapper) {
        this.agentRegistry = agentRegistry;
        this.chatClientProvider = chatClientProvider;
        this.objectMapper = objectMapper;
    }

    /**
     * 调度另一个 Agent 处理子任务。
     *
     * @param targetAgent 目标 Agent 名称
     * @param query       传给目标 Agent 的查询文本
     * @param attachments 可选附件（JSON 数组，每项为 ContentPart 结构）
     * @return 目标 Agent 的回答
     */
    @com.yangyun.llmai.annotation.AgentTool(
            name = "dispatch_to_agent",
            description = "将子任务委派给另一个专业 Agent 处理。当用户需求超出当前 Agent 能力（如：查询股票行情、生成 K 线图、AI 绘画、写博客文章等）时，使用此工具调度对应的专业 Agent。返回目标 Agent 的完整回答，供当前 Agent 整合后回复用户。",
            schema = """
            {
              "type": "object",
              "properties": {
                "targetAgent": {
                  "type": "string",
                  "description": "目标 Agent 名称，必须是系统中已注册的 Agent（如：financeAgent、imageAgent、blogAgent、systemAgent）"
                },
                "query": {
                  "type": "string",
                  "description": "传给目标 Agent 的具体查询或指令，要足够详细让目标 Agent 能独立完成任务"
                },
                "attachments": {
                  "type": "array",
                  "description": "可选，多模态附件列表，格式同 ContentPart",
                  "items": {
                    "type": "object",
                    "properties": {
                      "type": {"type": "string"},
                      "text": {"type": "string"},
                      "imageUrl": {"type": "object"}
                    }
                  }
                }
              },
              "required": ["targetAgent", "query"]
            }
            """,
            agents = {"chatAgent"}, // 仅 chatAgent 和 toolsAgent 可用，避免循环调度
            sync = true // 同步执行，等待子 Agent 完成
    )
    public String dispatch(String targetAgent, String query, List<Map<String, Object>> attachments) {
        log.info("🔀 chatAgent 调度子 Agent: target={}, queryLength={}", targetAgent, query != null ? query.length() : 0);

        // 1. 校验目标 Agent 存在
        Agent agent = agentRegistry.get(targetAgent)
                .orElseThrow(() -> new IllegalArgumentException(
                        "目标 Agent 不存在: " + targetAgent + "，可用: " + agentRegistry.list().stream().map(Agent::getName).toList()));

        // 2. 防止循环调度：不能调度自己
        if ("chatAgent".equals(targetAgent)) {
            throw new IllegalArgumentException("不能调度自己 (chatAgent)，请直接处理");
        }

        // 3. 转换附件格式
        List<ContentPart> contentParts = List.of();
        if (attachments != null && !attachments.isEmpty()) {
            try {
                contentParts = objectMapper.convertValue(attachments,
                        objectMapper.getTypeFactory().constructCollectionType(List.class, ContentPart.class));
            } catch (Exception e) {
                log.warn("附件格式转换失败，忽略附件: {}", e.getMessage());
            }
        }

        // 4. 调用目标 Agent（使用默认会话，避免污染主会话记忆）
        LlmChatClient chatClient = chatClientProvider.getIfAvailable();
        if (chatClient == null) {
            throw new IllegalStateException("LlmChatClient 不可用，无法调度子 Agent");
        }

        try {
            // 使用独立的子会话 ID，避免与主会话记忆混淆
            String subSessionId = "dispatch-" + targetAgent + "-" + System.currentTimeMillis();
            LlmResult result = chatClient.runWithToolsResult(agent, query, contentParts, subSessionId);
            String answer = result.text();
            log.info("✅ 子 Agent {} 完成，回答长度: {}", targetAgent, answer != null ? answer.length() : 0);
            return answer != null ? answer : "子 Agent 未返回内容";
        } catch (Exception e) {
            log.error("❌ 调度子 Agent {} 失败", targetAgent, e);
            return "调度子 Agent [" + targetAgent + "] 失败: " + e.getMessage();
        }
    }
}