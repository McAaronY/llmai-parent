package com.yangyun.llmai.ai.goal;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.client.LlmChatClient;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.dto.LlmResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 自动续轮控制器
 * <p>
 * 对应 learn-claude-code s17: Goal Loop
 * 在 Agent 循环中集成目标判断器，实现自动续轮
 */
@Component
public class AutoContinueController {

    private static final Logger log = LoggerFactory.getLogger(AutoContinueController.class);

    private final GoalJudge goalJudge;
    private final GoalProperties properties;
    private final ObjectProvider<LlmChatClient> chatClientProvider;

    public AutoContinueController(GoalJudge goalJudge, GoalProperties properties,
                                  ObjectProvider<LlmChatClient> chatClientProvider) {
        this.goalJudge = goalJudge;
        this.properties = properties;
        this.chatClientProvider = chatClientProvider;
    }

    /**
     * 带目标循环的 Agent 执行
     *
     * @param agent       执行 Agent
     * @param goal        目标描述
     * @param sessionId   会话 ID
     * @return 最终结果
     * @throws Exception 执行异常
     */
    public LlmResult runWithGoalLoop(Agent agent, String goal, String sessionId) throws Exception {
        if (!properties.isEnabled()) {
            // 目标循环未启用，直接执行普通循环
            LlmChatClient chatClient = chatClientProvider.getIfAvailable();
            if (chatClient == null) {
                throw new IllegalStateException("LlmChatClient 不可用");
            }
            return chatClient.runWithToolsResult(agent, goal, sessionId);
        }

        log.info("🎯 启动 Goal Loop: maxContinues={}", properties.getMaxAutoContinues());

        LlmChatClient chatClient = chatClientProvider.getIfAvailable();
        if (chatClient == null) {
            throw new IllegalStateException("LlmChatClient 不可用");
        }

        // 首次执行
        LlmResult result = chatClient.runWithToolsResult(agent, goal, sessionId);
        int continues = 0;

        while (continues < properties.getMaxAutoContinues()) {
            // 构建当前状态摘要
            String currentStatus = buildStatusSummary(result);
            List<ChatMessage> history = getFullHistory(result);

            // 目标判断：仅在有工具调用时评估
            boolean hasToolCalls = history.stream()
                    .filter(m -> "assistant".equals(m.role()))
                    .reduce((first, second) -> second)
                    .map(m -> m.toolCalls() != null && !m.toolCalls().isEmpty())
                    .orElse(false);
            GoalJudgement judgement = null;
            if (!properties.isOnlyOnToolUse() || hasToolCalls) {
                judgement = goalJudge.judge(goal, history, currentStatus, continues,
                        agent.getName(), agent.getDescription());

                if (!judgement.shouldContinue()) {
                    if (judgement.goalAchieved()) {
                        log.info("✅ Goal Loop: 目标已达成 - {}", judgement.reason());
                        return result;
                    }
                    if (judgement.goalImpossible()) {
                        log.warn("❌ Goal Loop: 目标不可达，交还用户 - {}", judgement.reason());
                        return handoffToUser(result, judgement);
                    }
                    log.info("🛑 Goal Loop: 停止 - {}", judgement.reason());
                    break;
                }
            }

            // 继续：构建延续提示词，再次调用 runWithToolsResult
            continues++;
            log.info("🔄 Goal Loop: 续轮 #{}/{} - {}", continues, properties.getMaxAutoContinues(),
                    judgement != null ? judgement.reason() : "无工具调用，直接继续");

            String continuationPrompt = buildContinuationPrompt(judgement);
            result = chatClient.runWithToolsResult(agent, continuationPrompt, sessionId + "-continue-" + continues);
        }

        if (continues >= properties.getMaxAutoContinues()) {
            log.warn("⚠️ Goal Loop: 达到最大续轮限制 ({})，返回当前结果", properties.getMaxAutoContinues());
        }

        return result;
    }

    private String buildStatusSummary(LlmResult result) {
        StringBuilder sb = new StringBuilder();
        sb.append("最后回复: ").append(result.text() != null ? result.text().substring(0, Math.min(200, result.text().length())) : "无");
        if (result.usage() != null) {
            sb.append(" | Token: ").append(result.usage().totalTokens());
        }
        if (result.pendingToolCalls() != null && !result.pendingToolCalls().isEmpty()) {
            sb.append(" | 待执行工具: ").append(result.pendingToolCalls().size());
        }
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private List<ChatMessage> getFullHistory(LlmResult result) {
        // 从 pauseState 获取完整历史
        if (result.pauseState() != null && result.pauseState().messages() != null) {
            return result.pauseState().messages();
        }
        return List.of();
    }

    private String buildContinuationPrompt(GoalJudgement judgement) {
        StringBuilder sb = new StringBuilder();
        sb.append("目标判断器建议继续执行。\n");
        sb.append("判断理由: ").append(judgement != null ? judgement.reason() : "").append("\n");
        if (judgement != null && judgement.nextActionHint() != null && !judgement.nextActionHint().isBlank()) {
            sb.append("建议下一步: ").append(judgement.nextActionHint()).append("\n");
        }
        sb.append("请根据上述建议继续执行任务。");
        return sb.toString();
    }

    private LlmResult handoffToUser(LlmResult result, GoalJudgement judgement) throws Exception {
        log.warn("🎯 Goal Loop: 交还用户处理 - {}", judgement != null ? judgement.reason() : "");
        // 简单返回当前结果，上层可根据 goalImpossible 字段决定如何处理
        return result;
    }
}