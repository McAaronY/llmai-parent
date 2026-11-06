package com.yangyun.app.module.chat;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.yangyun.llmai.ai.client.ModelNames;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.memory.AgentMemoryService;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.common.db.entity.AiChatMessageEntity;
import com.yangyun.llmai.common.db.entity.AiChatSessionEntity;
import com.yangyun.llmai.common.db.mapper.AiChatMessageMapper;
import com.yangyun.llmai.common.db.mapper.AiChatSessionMapper;
import com.yangyun.llmai.common.web.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * 大模型会话历史落库。
 *
 * <p>对应三条需求：</p>
 * <ol>
 *   <li><b>需求1（登录用户：会话绑定 + 历史入库）</b>：{@code ai_chat_session} 一行一个会话，
 *       保存 {@code (user_id, session_id)} 的归属关系；{@code ai_chat_message} 一轮存两行
 *       （user 提问 + assistant 回答），重启后仍可回看；</li>
 *   <li><b>需求2（未登录：不落库）</b>：{@link #currentUser()} 返回 null 时所有写库直接跳过，
 *       对话功能照常，只是不留历史；</li>
 *   <li><b>需求3（隐藏真实模型名）</b>：库里的 {@code model_name} 恒为「YYL 模型」，
 *       真实模型只写内部列 {@code model_real}，读接口返回的视图类里根本没有这个字段。</li>
 * </ol>
 *
 * <p>Redis 那份 {@code ConversationSessionStore} 职责不变：它只管 FRONTEND 工具暂停的中间态（5 分钟 TTL），
 * 与「用户的历史会话」是两件事，不要混。</p>
 *
 * <p><b>两个刻意的设计取舍</b>：</p>
 * <ul>
 *   <li>写库失败只记 WARN、不打断对话：历史是附属品，不能因为库抖一下用户就问不到答案；</li>
 *   <li>不带 sessionId 的登录用户统一落到自己的 {@code user-<id>-default} 会话：
 *       既保留「不传就延续上一次对话」的老行为，又不会让所有用户挤在同一个 default 会话里。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChatHistoryService {

    /** 给用户看的模型名（与 {@link ModelNames#PUBLIC_MODEL} 同源，避免两处各写一份）。 */
    public static final String PUBLIC_MODEL = ModelNames.PUBLIC_MODEL;

    /** 会话标题取首条提问的前若干字 */
    static final int TITLE_MAX_CHARS = 60;
    /** 单条消息落库上限（字符）：列本身是 MEDIUMTEXT，这里防单条异常巨型内容写爆库 */
    static final int CONTENT_MAX_CHARS = 100_000;
    /** 附件文件名合计上限（对应 attachments 列宽） */
    static final int ATTACHMENT_MAX_CHARS = 500;
    /** 列表/历史查询的单页上限（防止 ?limit=999999 拖库） */
    public static final int MAX_PAGE_SIZE = 100;

    static final String ROLE_USER = "user";
    static final String ROLE_ASSISTANT = "assistant";

    private final AiChatSessionMapper sessionMapper;
    private final AiChatMessageMapper messageMapper;
    private final AsyncChatHistoryService asyncHistoryService;

    // ==================== 当前用户 ====================

    /**
     * 解析当前登录用户；返回 {@code null} 表示「没登录」。
     *
     * <p>按需求2，未登录不报错、也不落库：本方法只负责判定身份，不负责拦请求。</p>
     */
    public ChatUser currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof Jwt jwt)) {
            return null;
        }
        Long userId = resolveUserId(jwt);
        if (userId == null || userId <= 0) {
            return null;
        }
        return new ChatUser(userId, jwt.getClaimAsString("username"));
    }

    /** user_id claim 优先；老 token 没带该 claim 时退回 sub（必须是数字）。 */
    private static Long resolveUserId(Jwt jwt) {
        Object claim = jwt.getClaims().get("user_id");
        if (claim instanceof Number number) {
            return number.longValue();
        }
        Long fromClaim = parseLong(claim == null ? null : claim.toString());
        return fromClaim != null ? fromClaim : parseLong(jwt.getSubject());
    }

    private static Long parseLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ==================== sessionId 归属 ====================

    /**
     * 决定这一轮该用哪个会话 ID（同时决定语义记忆跟谁走）。
     *
     * <ul>
     *   <li>前端带了 sessionId → 原样用它（继续那个会话）；</li>
     *   <li>登录用户没带 → 用他自己的 {@code user-<id>-default}：延续「不传就接着上次聊」的行为，
     *       又天然按用户隔离；</li>
     *   <li>未登录没带 → 交给会话服务自己的默认值（反正不落库）。</li>
     * </ul>
     */
    public String resolveSessionId(ChatUser user, String sessionId) {
        if (sessionId != null && !sessionId.isBlank()) {
            return sessionId.trim();
        }
        return user == null ? null : "user-" + user.userId() + "-default";
    }

    /**
     * 校验 sessionId 归属：前端带的 sessionId 若属于别的用户，直接拒掉。
     *
     * <p>漏了这一条就会出现「甲拿乙的 sessionId 继续聊 → 乙的历史串进甲的会话」。</p>
     */
    public void checkOwnership(ChatUser user, String sessionId) {
        if (user == null || isBlank(sessionId)) {
            return;
        }
        AiChatSessionEntity existing = findBySessionId(sessionId);
        if (existing != null && !user.userId().equals(existing.getUserId())) {
            log.warn("🚫 会话归属校验失败: session={} 属于 user={}，当前 user={}",
                    sessionId, existing.getUserId(), user.userId());
            throw new BusinessException(403, "会话不存在或不属于当前用户");
        }
    }

    // ==================== 写入 ====================

    /** 保存一轮完整问答（用户提问 + 模型回答）。未登录用户直接跳过（需求2）。 */
    @Async
    public void saveTurn(ChatUser user, Turn turn) {
        if (user == null || turn == null) {
            log.debug("💬 未登录（或无内容），按需求不保存会话历史: user={}", user);
            return;
        }
        if (isBlank(turn.userContent()) && isBlank(turn.assistantContent())) {
            return;
        }
        String sessionId = orDefault(turn.sessionId());
        try {
            upsertSession(user, sessionId, turn.userContent(), 2,
                    turn.promptTokens(), turn.completionTokens());
            // 用户消息没有模型与 token 概念，相关列留空
            insertMessage(user, sessionId, ROLE_USER, turn.userContent(), turn.attachments(),
                    null, null, null, null, false);
            insertMessage(user, sessionId, ROLE_ASSISTANT, turn.assistantContent(), null,
                    turn.agentName(), turn.realModel(), turn.promptTokens(), turn.completionTokens(),
                    turn.paused());
            log.info("💾 会话历史已落库: session={} user={} 本轮模型={}", sessionId, user.userId(), PUBLIC_MODEL);
        } catch (BusinessException e) {
            // 会话归属不一致（理论路径）：答案已经出来了，不能因为落库口径问题把对话弄崩
            log.warn("⚠️ 跳过会话落库（{}）: session={} user={}", e.getMessage(), sessionId, user.userId());
        } catch (Exception e) {
            log.warn("⚠️ 会话历史落库失败（不影响本次对话）: session={} user={} err={}",
                    sessionId, user.userId(), e.toString(), e);
        }
    }

    /**
     * 保存「前端工具回喂后继续推理」得到的那段回答——这一轮用户没有新提问，只补一条 assistant 消息。
     */
    @Async
    public void saveResume(ChatUser user, String sessionId, AiConversationService.ConversationAnswer answer) {
        if (user == null || answer == null) {
            return;
        }
        String safeId = orDefault(sessionId == null ? answer.memorySessionId() : sessionId);
        try {
            TokenUsage usage = answer.usage() == null ? TokenUsage.EMPTY : answer.usage();
            upsertSession(user, safeId, null, 1, usage.promptTokens(), usage.completionTokens());
            insertMessage(user, safeId, ROLE_ASSISTANT, answer.answer(), null,
                    agentNameOf(answer), answer.realModel(),
                    usage.promptTokens(), usage.completionTokens(), answer.sessionId() != null);
            log.info("💾 工具回喂后的续写已落库: session={} user={}", safeId, user.userId());
        } catch (BusinessException e) {
            log.warn("⚠️ 跳过回喂历史落库（{}）: session={} user={}", e.getMessage(), safeId, user.userId());
        } catch (Exception e) {
            log.warn("⚠️ 工具回喂历史落库失败（不影响本次对话）: session={} err={}",
                    safeId, e.toString(), e);
        }
    }

    /** 前端显式「新建会话」：先占一行，标题等首轮提问再自动改写。 */
    public String createSession(ChatUser user, String title) {
        requireLogin(user);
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

    // ==================== 查询 / 删除 ====================

    /** 我的会话列表（按最近活跃排序）。 */
    public List<SessionView> listSessions(ChatUser user, int limit) {
        requireLogin(user);
        int size = clampLimit(limit, 20);
        List<AiChatSessionEntity> rows = sessionMapper.selectList(
                new LambdaQueryWrapper<AiChatSessionEntity>()
                        .eq(AiChatSessionEntity::getUserId, user.userId())
                        .orderByDesc(AiChatSessionEntity::getUpdatedAt)
                        .last("limit " + size));
        return rows.stream().map(SessionView::from).toList();
    }

    /**
     * 某个会话的历史消息（只查自己的）。
     *
     * @param afterId 只取 id 大于该值的消息（前端增量加载用）；0 = 全部
     */
    public List<MessageView> listMessages(ChatUser user, String sessionId, int limit, long afterId) {
        requireLogin(user);
        int size = clampLimit(limit, 50);
        List<AiChatMessageEntity> rows = messageMapper.selectList(
                new LambdaQueryWrapper<AiChatMessageEntity>()
                        .eq(AiChatMessageEntity::getUserId, user.userId())
                        .eq(AiChatMessageEntity::getSessionId, sessionId)
                        .gt(afterId > 0, AiChatMessageEntity::getId, afterId)
                        .orderByAsc(AiChatMessageEntity::getId)
                        .last("limit " + size));
        return rows.stream().map(MessageView::from).toList();
    }

    /**
     * 删除自己的会话（连同消息）。
     *
     * <p>不存在或不属于本人都返回 404——不去区分「别人的会话」，免得给探测别人的 sessionId 当探针。</p>
     */
    public void deleteSession(ChatUser user, String sessionId) {
        requireLogin(user);
        AiChatSessionEntity existing = sessionMapper.selectOne(
                new LambdaQueryWrapper<AiChatSessionEntity>()
                        .eq(AiChatSessionEntity::getUserId, user.userId())
                        .eq(AiChatSessionEntity::getSessionId, sessionId));
        if (existing == null) {
            throw new BusinessException(404, "会话不存在: " + sessionId);
        }
        messageMapper.delete(new LambdaQueryWrapper<AiChatMessageEntity>()
                .eq(AiChatMessageEntity::getSessionId, sessionId)
                .eq(AiChatMessageEntity::getUserId, user.userId()));
        sessionMapper.delete(new LambdaQueryWrapper<AiChatSessionEntity>()
                .eq(AiChatSessionEntity::getSessionId, sessionId)
                .eq(AiChatSessionEntity::getUserId, user.userId()));
        log.info("🗑️ 删除会话: session={} user={}", sessionId, user.userId());
    }

    // ==================== 内部实现 ====================

    private void requireLogin(ChatUser user) {
        if (user == null) {
            throw new BusinessException(401, "请先登录");
        }
    }

    /** 只按 sessionId 查（给 checkOwnership 判归属用；业务查询一律走带 userId 的版本）。 */
    private AiChatSessionEntity findBySessionId(String sessionId) {
        return sessionMapper.selectOne(new LambdaQueryWrapper<AiChatSessionEntity>()
                .eq(AiChatSessionEntity::getSessionId, sessionId)
                .last("limit 1"));
    }

    /** 会话不存在就新建（标题取首条提问），存在就累加条数与 token。 */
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
        // 全是本方法算出来的整数 + NOW()，不含任何用户输入，没有注入风险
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
        // 需求3：给用户看的模型名恒为「YYL 模型」；真名只进 model_real（运维列）
        entity.setModelName(PUBLIC_MODEL);
        entity.setModelReal(truncate(realModel, 128));
        entity.setPromptTokens(promptTokens);
        entity.setCompletionTokens(completionTokens);
        entity.setPaused(paused ? 1 : 0);
        entity.setCreatedAt(new Date());
        messageMapper.insert(entity);
    }

    /** 标题：压成一行、截断；没有内容留「新会话」。 */
    private static String buildTitle(String firstUserContent) {
        if (isBlank(firstUserContent)) {
            return "新会话";
        }
        String oneLine = firstUserContent.replaceAll("\\s+", " ").trim();
        return oneLine.isEmpty() ? "新会话" : truncate(oneLine, TITLE_MAX_CHARS);
    }

    private static String orDefault(String sessionId) {
        return isBlank(sessionId) ? AgentMemoryService.DEFAULT_SESSION_ID : sessionId.trim();
    }

    /** 本轮实际处理请求的 Agent 名：优先取意图识别结果，退回最后一条调用明细。 */
    static String agentNameOf(AiConversationService.ConversationAnswer answer) {
//        if (answer.intents() != null && !answer.intents().isEmpty()) {
//            return answer.intents().getFirst().targetAgent();
//        }
//        if (answer.calls() != null && !answer.calls().isEmpty()) {
//            return answer.calls().get(answer.calls().size() - 1).targetAgent();
//        }
        return null;
    }

    private static int clampLimit(int limit, int fallback) {
        if (limit <= 0) {
            return fallback;
        }
        return Math.min(limit, MAX_PAGE_SIZE);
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

    // ==================== DTO ====================

    /** 当前登录用户。未登录时 {@link #currentUser()} 返回 null，而不是这个类的空实例。 */
    public record ChatUser(Long userId, String username) {}

    /**
     * 一轮问答。
     *
     * @param sessionId        语义记忆会话 ID（响应里的 {@code memory_session_id}）
     * @param userContent      用户原文（带文件时是「描述 + 文件名」，不含服务器本地路径）
     * @param attachments      附件文件名（逗号分隔，可空）
     * @param assistantContent 模型回答
     * @param agentName        本轮实际处理的 Agent 名
     * @param realModel        真实模型名（只入 {@code model_real}，不给用户看）
     */
    public record Turn(String sessionId,
                       String userContent,
                       String attachments,
                       String assistantContent,
                       String agentName,
                       String realModel,
                       Integer promptTokens,
                       Integer completionTokens,
                       boolean paused) {

        /** 从 {@code /ai/chat} 的返回值构造一轮问答。 */
        public static Turn of(String sessionId, String userContent, String attachments,
                              AiConversationService.ConversationAnswer answer) {
            TokenUsage usage = answer.usage() == null ? TokenUsage.EMPTY : answer.usage();
            return new Turn(sessionId, userContent, attachments, answer.answer(),
                    agentNameOf(answer), answer.realModel(),
                    usage.promptTokens(), usage.completionTokens(), answer.sessionId() != null);
        }
    }

    /** 会话列表项（userId 不外泄——查询本身就只允许查自己）。 */
    public record SessionView(String sessionId,
                              String title,
                              Integer messageCount,
                              Integer promptTokens,
                              Integer completionTokens,
                              Date createdAt,
                              Date updatedAt) {
        static SessionView from(AiChatSessionEntity entity) {
            return new SessionView(entity.getSessionId(), entity.getTitle(),
                    entity.getMessageCount(), entity.getPromptTokens(), entity.getCompletionTokens(),
                    entity.getCreatedAt(), entity.getUpdatedAt());
        }
    }

    /** 历史消息项：{@code modelName} 恒为「YYL 模型」，库里那列 {@code model_real} 没有对应字段。 */
    public record MessageView(Long id,
                              String sessionId,
                              String role,
                              String content,
                              String attachments,
                              String agentName,
                              String modelName,
                              Integer promptTokens,
                              Integer completionTokens,
                              Integer paused,
                              Date createdAt) {
        static MessageView from(AiChatMessageEntity entity) {
            return new MessageView(entity.getId(), entity.getSessionId(), entity.getRole(),
                    entity.getContent(), entity.getAttachments(), entity.getAgentName(),
                    PUBLIC_MODEL, entity.getPromptTokens(), entity.getCompletionTokens(),
                    entity.getPaused(), entity.getCreatedAt());
        }
    }
}
