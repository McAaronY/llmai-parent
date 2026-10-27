package com.yangyun.llmai.ai.goal;

import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 目标判断器
 * <p>
 * 对应 learn-claude-code s17: Goal Loop
 * 独立的判断器模型审查对话历史，决定目标是否达成
 */
@Component
public class GoalJudge {

    private static final Logger log = LoggerFactory.getLogger(GoalJudge.class);

    private final ObjectProvider<LlmChatClient> chatClientProvider;
    private final GoalProperties properties;

    public GoalJudge(ObjectProvider<LlmChatClient> chatClientProvider, GoalProperties properties) {
        this.chatClientProvider = chatClientProvider;
        this.properties = properties;
    }

    /**
     * 判断目标是否应该继续
     *
     * @param originalGoal    原始目标
     * @param history         完整对话历史
     * @param currentStatus   当前状态摘要
     * @param continueCount   已续轮次数
     * @param agentName       当前 Agent 名称
     * @param agentDesc       当前 Agent 描述/职责
     * @return 判断结果
     */
    public GoalJudgement judge(String originalGoal, List<ChatMessage> history,
                               String currentStatus, int continueCount,
                               String agentName, String agentDesc) {
        LlmChatClient chatClient = chatClientProvider.getIfAvailable();
        if (chatClient == null) {
            log.warn("⚠️ GoalJudge: LlmChatClient 不可用，默认继续");
            return GoalJudgement.continueWith("判断器不可用，默认继续", "继续执行");
        }

        if (continueCount >= properties.getMaxAutoContinues()) {
            log.info("🎯 GoalJudge: 达到最大续轮限制 ({})", properties.getMaxAutoContinues());
            return GoalJudgement.stop("达到最大自动续轮限制: " + properties.getMaxAutoContinues());
        }

        try {
            String prompt = buildJudgePrompt(originalGoal, history, currentStatus, continueCount, agentName, agentDesc);
            String modelKey = properties.getJudgeModel().isEmpty() ? null : properties.getJudgeModel();

            String response = chatClient.simpleChat(modelKey,
                    "你是目标判断器，只输出 JSON 格式判断结果，不要任何解释。",
                    prompt);

            return parseJudgement(response);
        } catch (Exception e) {
            log.error("❌ GoalJudge 判断失败", e);
            return GoalJudgement.continueWith("判断器异常，默认继续: " + e.getMessage(), "继续执行");
        }
    }

    private String buildJudgePrompt(String originalGoal, List<ChatMessage> history,
                                    String currentStatus, int continueCount,
                                    String agentName, String agentDesc) {
        StringBuilder sb = new StringBuilder();
        sb.append("当前 Agent: ").append(agentName).append(" (").append(agentDesc).append(")\n\n");
        sb.append("原始目标: ").append(originalGoal).append("\n\n");
        sb.append("已自动续轮次数: ").append(continueCount).append("/").append(properties.getMaxAutoContinues()).append("\n\n");
        sb.append("当前状态摘要: ").append(currentStatus).append("\n\n");
        sb.append("对话历史（最近 10 轮）:\n");

        // 只取最近的历史
        int start = Math.max(0, history.size() - 20);
        for (int i = start; i < history.size(); i++) {
            ChatMessage msg = history.get(i);
            String role = "assistant".equals(msg.role()) ? "助手" : "用户";
            sb.append("[").append(role).append("] ").append(contentToString(msg.content())).append("\n");
        }

        sb.append("\n请判断：\n");
        sb.append("1. 目标是否已达成？\n");
        sb.append("2. 目标是否不可能达成（需要用户介入/放弃）？\n");
        sb.append("3. 如果未达成且可能，建议下一步行动是什么？\n\n");
        sb.append("⚠️ 关键：你的判断必须基于【当前 Agent 的职责】，不要被跨助手上下文或旧的语义记忆误导。\n");
        sb.append("   当前 Agent 是 \"").append(agentName).append("\"，职责：").append(agentDesc).append("。\n");
        sb.append("   用户说的\"再来一次\"是指让当前 Agent 重做它的本职工作，不是去做别的 Agent 做过的事。\n\n");
        sb.append("输出 JSON 格式：\n");
        sb.append("{\n");
        sb.append("  \"shouldContinue\": true/false,\n");
        sb.append("  \"reason\": \"判断理由\",\n");
        sb.append("  \"nextActionHint\": \"下一步建议（可选）\",\n");
        sb.append("  \"goalAchieved\": true/false,\n");
        sb.append("  \"goalImpossible\": true/false\n");
        sb.append("}");

        return sb.toString();
    }

    private GoalJudgement parseJudgement(String response) {
        try {
            // 简单的 JSON 解析
            String cleaned = response.trim();
            if (cleaned.startsWith("```json")) {
                cleaned = cleaned.substring(7);
            }
            if (cleaned.endsWith("```")) {
                cleaned = cleaned.substring(0, cleaned.length() - 3);
            }
            cleaned = cleaned.trim();

            com.fasterxml.jackson.databind.JsonNode node =
                    new com.fasterxml.jackson.databind.ObjectMapper().readTree(cleaned);

            boolean shouldContinue = node.path("shouldContinue").asBoolean(true);
            String reason = node.path("reason").asText("未提供理由");
            String nextActionHint = node.path("nextActionHint").asText("");
            boolean goalAchieved = node.path("goalAchieved").asBoolean(false);
            boolean goalImpossible = node.path("goalImpossible").asBoolean(false);

            log.info("🎯 GoalJudge 判断: shouldContinue={}, achieved={}, impossible={}",
                    shouldContinue, goalAchieved, goalImpossible);
            return new GoalJudgement(shouldContinue, reason, nextActionHint, goalAchieved, goalImpossible);

        } catch (Exception e) {
            log.warn("⚠️ GoalJudge 解析响应失败，默认继续: {}", e.getMessage());
            return GoalJudgement.continueWith("解析失败，默认继续", "继续执行");
        }
    }

    private String contentToString(Object content) {
        if (content == null) return "";
        if (content instanceof String s) return s;
        if (content instanceof List<?> list) {
            StringBuilder sb = new StringBuilder();
            for (Object part : list) {
                if (part instanceof java.util.Map<?, ?> map) {
                    String type = String.valueOf(map.get("type"));
                    if ("text".equals(type)) sb.append(map.get("content")).append(" ");
                    else if ("tool_result".equals(type)) sb.append("[工具结果] ").append(map.get("content")).append(" ");
                }
            }
            return sb.toString().trim();
        }
        return content.toString();
    }
}