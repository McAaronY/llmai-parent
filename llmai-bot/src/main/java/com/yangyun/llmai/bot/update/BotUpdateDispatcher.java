package com.yangyun.llmai.bot.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yangyun.llmai.bot.BotRegistry;
import com.yangyun.llmai.bot.chat.PrivateChatService;
import com.yangyun.llmai.bot.game.GameService;
import com.yangyun.llmai.bot.mute.MuteService;
import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.support.Tokens;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import com.yangyun.llmai.common.crypto.AesCipher;
import com.yangyun.llmai.common.db.entity.UserMessageEntity;
import com.yangyun.llmai.common.db.mapper.UserMessageMapper;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Date;
import java.util.Map;
import java.util.Optional;

/**
 * Webhook Update 统一分发器（从 app 模块 WebhookController 下沉到业务模块）。
 *
 * <p>消息处理流水线（迁移点 1/2/3/4 汇聚处）：</p>
 * <pre>
 * 收到 Update
 *  → ① 禁言检查（Redis TTL，命中即拦截 + 60s 限频提示）
 *  → ② 每分钟限流检查（Redis INCR，默认 30 条/分钟）
 *  → ③ 命令路由（/guess /rps /dice /rank /ai …）
 *  → ④ 猜数字会话拦截（进行中时数字消息视为作答）
 *  → ⑤ 私聊 AI 管家（chat.type=private 且开关开启时异步回复）
 *  → ⑥ 落库 user_message + Redis 最近消息环形队列 + 当日统计
 * </pre>
 *
 * <p>所有 Redis 操作均已降级保护，Redis 故障不影响收发主流程。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BotUpdateDispatcher {

    /** 每分钟每用户消息上限（超过即静默丢弃并告警）。 */
    public static final int RATE_LIMIT_PER_MIN = 30;
    /** Redis 最近消息环形队列长度。 */
    private static final int RECENT_KEEP = 200;

    private final BotRegistry registry;
    private final AesCipher aesCipher;
    private final UserMessageMapper userMessageMapper;
    private final JdbcTemplate jdbcTemplate;
    private final TelegramClient telegram;
    private final BotCommandRouter commandRouter;
    private final MuteService muteService;
    private final PrivateChatService privateChatService;
    private final GameService gameService;
    private final BotRedisRepository redis;
    private final ObjectMapper om;

    /**
     * Webhook 入口：固定返回
     * {@code {"code":200,"message":"ok","data":{"status":"ok"}}}，
     * 内部异常只记日志。
     */
    public Result<Map<String, String>> handle(String plainToken, JsonNode update) {
        if (!registry.contains(plainToken)) {
            log.warn("[Webhook] 未注册的 Bot 尾号={}，拒绝处理", Tokens.mask(plainToken));
            return Resp.err(400, "Bot not found");
        }
        try {
            JsonNode message = update.get("message");
            JsonNode callback = update.get("callback_query");
            if (message != null && !message.isNull()) {
                handleMessage(plainToken, message);
            } else if (callback != null && !callback.isNull()) {
                handleCallback(plainToken, callback);
            }
        } catch (Exception e) {
            log.error("[Webhook] 处理异常 token尾号={}: {}", Tokens.mask(plainToken), e.getMessage(), e);
        }
        return Resp.ok(Map.of("status", "ok"));
    }

    // ==================== 普通消息分支 ====================

    void handleMessage(String plainToken, JsonNode msg) {
        long userId = msg.path("from").path("id").asLong();
        String username = msg.path("from").path("username").asText("");
        long chatId = msg.path("chat").path("id").asLong();
        String chatType = msg.path("chat").path("type").asText("");
        long messageId = msg.path("message_id").asLong();
        String text = msg.path("text").asText("");

        // 类型判定优先级：photo > video > document > voice > 默认 text
        String type = "text";
        String fileName = null;
        Long videoId = null;
        if (msg.has("photo") && msg.get("photo").isArray() && !msg.get("photo").isEmpty()) {
            type = "photo";
            fileName = msg.get("photo").get(msg.get("photo").size() - 1).path("file_id").asText(null);
        } else if (msg.hasNonNull("video")) {
            type = "video";
            JsonNode v = msg.get("video");
            fileName = v.path("file_id").asText(null);
            videoId = v.hasNonNull("file_size") ? v.path("file_size").asLong() : null;
        } else if (msg.hasNonNull("document")) {
            type = "document";
            fileName = msg.path("document").path("file_name").asText(null);
        } else if (msg.hasNonNull("voice")) {
            type = "voice";
            fileName = msg.path("voice").path("file_id").asText(null);
        }

        log.info("[Webhook] 收到消息 type={} user={}({}) chat={}({}) textLen={}",
                type, username, userId, chatType, chatId, text.length());

        String hash = Tokens.sha256(plainToken);
        String cipherToken = aesCipher.encrypt(plainToken);

        upsertTUser(userId, username, chatId, cipherToken);
        redis.cacheUser(hash, userId, username, chatId);
        pushRecent(hash, userId, username, chatId, type, text);
        redis.incrStat(hash, type);

        // ① 禁言拦截
        if (muteService.isMuted(hash, userId)) {
            long remain = muteService.remainSeconds(hash, userId);
            redis.incrStat(hash, "muted_blocked");
            log.warn("[禁言] 拦截消息 user={} chat={} 剩余{}s", userId, chatId, remain);
            // 提示限频：60 秒内最多提示一次，避免刷屏
            if (redis.acquireNoticeGate(hash, userId, Duration.ofSeconds(60))) {
                telegram.sendMessage(plainToken, chatId,
                        "🚫 你已被管理员禁言，剩余约 " + Math.max(1, remain / 60) + " 分钟。");
            }
            return;
        }

        // ② 限流拦截
        long hits = redis.hitAndCount(hash, userId);
        if (hits > RATE_LIMIT_PER_MIN) {
            redis.incrStat(hash, "rate_limited");
            log.warn("[限流] 丢弃消息 user={} 本分钟第{}条（上限{}）", userId, hits, RATE_LIMIT_PER_MIN);
            return;
        }

        boolean consumed = false;
        // ③ 命令路由
        if (!text.isEmpty() && text.startsWith("/")) {
            consumed = commandRouter.handle(plainToken, hash, userId, username, chatId, text);
        }
        // ④ 进行中的猜数字会话拦截数字消息
        if (!consumed && !text.isEmpty()) {
            Optional<String> gameReply = gameService.onText(hash, userId, text);
            if (gameReply.isPresent()) {
                telegram.sendMessage(plainToken, chatId, gameReply.get());
                consumed = true;
            }
        }
        // ⑤ 私聊 AI 管家
        if (!consumed && !text.isEmpty() && "private".equals(chatType)) {
            consumed = privateChatService.handle(plainToken, hash, userId, username, chatId, text);
        }

        // ⑥ 消息落库（与原逻辑一致；禁言/限流的消息不落库）
        insertMessage(cipherToken, userId, messageId, videoId, fileName, type, text);
    }

    // ==================== 回调按钮分支 ====================

    void handleCallback(String plainToken, JsonNode cb) {
        String data = cb.path("data").asText("");
        long userId = cb.path("from").path("id").asLong();
        String username = cb.path("from").path("username").asText("");
        log.info("[Webhook] 收到回调 data={} user={}", data, userId);

        String hash = Tokens.sha256(plainToken);
        String cipherToken = aesCipher.encrypt(plainToken);
        try {
            UserMessageEntity m = new UserMessageEntity();
            m.setToken(cipherToken);
            m.setUserId(userId);
            m.setMessageType("callback");
            m.setContent(data);
            m.setCreatedAt(new Date());
            userMessageMapper.insert(m);
        } catch (Exception e) {
            log.warn("callback user_message 插入失败: {}", e.getMessage());
        }
        pushRecent(hash, userId, username, 0L, "callback", data);
        redis.incrStat(hash, "callback");
        telegram.answerCallbackQuery(plainToken, cb.path("id").asText(""), "✅ Received");
    }

    // ==================== 私有辅助 ====================

    /** upsert t_users：user_id 为主键冲突键。 */
    private void upsertTUser(long userId, String username, long chatId, String cipherToken) {
        try {
            jdbcTemplate.update("""
                    INSERT INTO t_users(user_id, username, chat_id, token, first_message)
                    VALUES (?, ?, ?, ?, NOW())
                    ON DUPLICATE KEY UPDATE chat_id = VALUES(chat_id), username = VALUES(username)
                    """, userId, username, chatId, cipherToken);
        } catch (Exception e) {
            log.warn("t_users upsert 失败: {}", e.getMessage());
        }
    }

    private void insertMessage(String cipherToken, long userId, long messageId, Long videoId,
                               String fileName, String type, String content) {
        try {
            UserMessageEntity m = new UserMessageEntity();
            m.setToken(cipherToken);
            m.setUserId(userId);
            m.setMessageId(messageId);
            m.setVideoId(videoId);
            m.setFileName(fileName);
            m.setMessageType(type);
            m.setContent(content);
            m.setCreatedAt(new Date());
            userMessageMapper.insert(m);
        } catch (Exception e) {
            log.warn("user_message 插入失败: {}", e.getMessage());
        }
    }

    /** 推入最近消息环形队列（失败静默）。 */
    private void pushRecent(String hash, long userId, String username, long chatId, String type, String content) {
        try {
            ObjectNode node = om.createObjectNode();
            node.put("userId", userId);
            node.put("username", username == null ? "" : username);
            node.put("chatId", chatId);
            node.put("type", type);
            node.put("content", content == null ? "" : content);
            node.put("at", new Date().getTime());
            redis.pushRecent(hash, om.writeValueAsString(node), RECENT_KEEP);
        } catch (Exception e) {
            log.debug("[Redis] 最近消息序列化失败: {}", e.getMessage());
        }
    }
}
