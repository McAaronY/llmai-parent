package com.yangyun.app.module.chat;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.yangyun.app.module.chat.ChatHistoryService.ChatUser;
import com.yangyun.app.module.chat.ChatHistoryService.Turn;
import com.yangyun.llmai.ai.client.ModelNames;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.common.db.entity.AiChatMessageEntity;
import com.yangyun.llmai.common.db.entity.AiChatSessionEntity;
import com.yangyun.llmai.common.db.mapper.AiChatMessageMapper;
import com.yangyun.llmai.common.db.mapper.AiChatSessionMapper;
import com.yangyun.llmai.common.web.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.UUID;

/**
 * 异步会话历史落库的核心实现（独立事务边界）。
 *
 * <p>设计要点：</p>
 * <ul>
 *   <li>独立 {@code @Service}，由 {@link ChatHistoryService} 的 {@code @Async} 方法调用</li>
 *   <li>所有写库方法标注 {@code @Transactional(propagation = REQUIRES_NEW)}，确保在独立事务中执行，
 *       不受调用方事务影响，也不会因主线程回滚而丢历史</li>
 *   <li>异常只记 WARN、不抛出：历史落库失败不能影响主流程对话</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AsyncChatHistoryService {

    public static final String PUBLIC_MODEL = ModelNames.PUBLIC_MODEL;
    static final int TITLE_MAX_CHARS = 60;
    static final int CONTENT_MAX_CHARS = 100_000;
    static final int ATTACHMENT_MAX_CHARS = 500;

    private final AiChatSessionMapper sessionMapper;
    private final AiChatMessageMapper messageMapper;

    // ==================== 写入入口（供 ChatHistoryService.@Async 方法调用） ====================

    /**
     * 保存一轮完整问答（用户提问 + 模型回答）。
     * 独立事务，失败只记日志不抛异常。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void saveTurnAsync(ChatUser user, Turn turn) {
        if (user == null || turn == null) {
            return;
        }
        if (isBlank(turn.userContent()) && isBlank(turn.assistantContent())) {
            return;
        }
        String sessionId = orDefault(turn.sessionId());
        try {
            upsertSession(user, sessionId, turn.userContent(), 2,
                    turn.promptTokens(), turn.completionTokens());
            insertMessage(user, sessionId, "user", turn.userContent(), turn.attachments(),
                    null, null, null, null, false);
            insertMessage(user, sessionId, "assistant", turn.assistantContent(), null,
                    turn.agentName(), turn.realModel(), turn.promptTokens(), turn.completionTokens(),
                    turn.paused());
            log.info("💾 会话历史已落库(异步): session={} user={} 本轮模型={}", sessionId, user.userId(), PUBLIC_MODEL);
        } catch (BusinessException e) {
            log.warn("⚠️ 跳过会话落库（{}）: session={} user={}", e.getMessage(), sessionId, user.userId());
        } catch (Exception e) {
            log.warn("⚠️ 会话历史落库失败（不影响本次对话）: session={} user={} err={}",
                    sessionId, user.userId(), e.toString(), e);
        }
    }

    /**
     * 保存「前端工具回喂后继续推理」得到的续写回答。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void saveResumeAsync(ChatUser user, String sessionId, AiConversationService.ConversationAnswer answer) {
        if (user == null || answer == null) {
            return;
        }
        String safeId = orDefault(sessionId == null ? answer.memorySessionId() : sessionId);
        try {
            TokenUsage usage = answer.usage() == null ? TokenUsage.EMPTY : answer.usage();
            upsertSession(user, safeId, null, 1, usage.promptTokens(), usage.completionTokens());
            insertMessage(user, safeId, "assistant", answer.answer(), null,
                    agentNameOf(answer), answer.realModel(),
                    usage.promptTokens(), usage.completionTokens(), answer.sessionId() != null);
            log.info("💾 工具回喂后的续写已落库(异步): session={} user={}", safeId, user.userId());
        } catch (BusinessException e) {
            log.warn("⚠️ 跳过回喂历史落库（{}）: session={} user={}", e.getMessage(), safeId, user.userId());
        } catch (Exception e) {
            log.warn("⚠️ 工具回喂历史落库失败（不影响本次对话}): session={} err={}",
                    safeId, e.toString(), e);
        }
    }

    /** 创建新会话（同步调用，需立即返回 sessionId，不走异步）。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public String createSession(ChatUser user, String title) {
        if (user == null) {
            throw new BusinessException(401, "请先登录");
        }
        String sessionId = UUID.randomUUID().toString();
        Date now = new Date();
        AiChatSessionEntity entity = new AiChatSessionEntity();
        entity.setSessionId(sessionId);
        entity.setUserId(user.userId());
        entity.setUsername(user.username());
        entity.setTitle(isBlank(title) ? "新会话" : truncate(title.trim(), TITLE_MAX_CHARS));
        entity.setMessageCount(0);
        entity.setPromptTokens(0);
        entity.setCompletionTokens(0);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        sessionMapper.insert(entity);
        log.info("🆕 新建会话: session={} user={}", sessionId, user.userId());
        return sessionId;
    }

    // ==================== 内部实现（保持与原 ChatHistoryService 一致） ====================

    private void upsertSession(ChatUser user, String sessionId, String firstUserContent,
                               int messageDelta, Integer promptTokens, Integer completionTokens) {
        Date now = new Date();
        AiChatSessionEntity existing = sessionMapper.selectOne(
                new LambdaQueryWrapper<AiChatSessionEntity>()
                        .eq(AiChatSessionEntity::getUserId, user.userId())
                        .eq(AiChatSessionEntity::getSessionId, sessionId));
        if (existing == null) {
            AiChatSessionEntity entity = new AiChatSessionEntity();
            entity.setSessionId(sessionId);
            entity.setUserId(user.userId());
            entity.setUsername(user.username());
            entity.setTitle(buildTitle(firstUserContent));
            entity.setMessageCount(messageDelta);
            entity.setPromptTokens(orZero(promptTokens));
            entity.setCompletionTokens(orZero(completionTokens));
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            sessionMapper.insert(entity);
            return;
        }
        UpdateWrapper<AiChatSessionEntity> update = new UpdateWrapper<>();
        update.eq("user_id", user.userId())
                .eq("session_id", sessionId)
                .setSql("message_count = message_count + " + messageDelta
                        + ", prompt_tokens = prompt_tokens + " + orZero(promptTokens)
                        + ", completion_tokens = completion_tokens + " + orZero(completionTokens)
                        + ", updated_at = NOW()");
        sessionMapper.update(null, update);
    }

    private void insertMessage(ChatUser user, String sessionId, String role, String content,
                              String attachments, String agentName, String realModel,
                              Integer promptTokens, Integer completionTokens, boolean paused) {
        AiChatMessageEntity entity = new AiChatMessageEntity();
        entity.setSessionId(sessionId);
        entity.setUserId(user.userId());
        entity.setRole(role);
        entity.setContent(truncate(content, CONTENT_MAX_CHARS));
        entity.setAttachments(truncate(attachments, ATTACHMENT_MAX_CHARS));
        entity.setAgentName(truncate(agentName, 64));
        entity.setModelName(PUBLIC_MODEL);
        entity.setModelReal(truncate(realModel, 128));
        entity.setPromptTokens(promptTokens);
        entity.setCompletionTokens(completionTokens);
        entity.setPaused(paused ? 1 : 0);
        entity.setCreatedAt(new Date());
        messageMapper.insert(entity);
    }

    private static String buildTitle(String firstUserContent) {
        if (isBlank(firstUserContent)) {
            return "新会话";
        }
        String oneLine = firstUserContent.replaceAll("\\s+", " ").trim();
        return oneLine.isEmpty() ? "新会话" : truncate(oneLine, TITLE_MAX_CHARS);
    }

    private static String orDefault(String sessionId) {
        return isBlank(sessionId) ? "default" : sessionId.trim();
    }

    static String agentNameOf(AiConversationService.ConversationAnswer answer) {
//        if (answer.intents() != null && !answer.intents().isEmpty()) {
//            return answer.intents().getFirst().targetAgent();
//        }
//        if (answer.calls() != null && !answer.calls().isEmpty()) {
//            return answer.calls().get(answer.calls().size() - 1).targetAgent();
//        }
        return null;
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return null;
        }
        return text.length() <= maxChars ? text : text.substring(0, maxChars);
    }
}