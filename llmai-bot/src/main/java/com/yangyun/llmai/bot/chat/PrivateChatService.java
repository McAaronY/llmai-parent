package com.yangyun.llmai.bot.chat;

import com.yangyun.llmai.bot.ai.AiButlerService;
import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.support.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 私聊功能（迁移点 2）：用户与 Bot 一对一会话时，由 AI 管家自动回复。
 *
 * <p>开关存于 Redis 配置 hash（bot:cfg:{h} 的 aiReplyEnabled 字段），
 * 默认开启；群聊中的非命令消息不会触发 AI，避免刷屏。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PrivateChatService {

    public static final String CFG_AI_REPLY_ENABLED = "aiReplyEnabled";

    private final BotRedisRepository redis;
    private final AiButlerService aiButler;

    /** 该 Bot 是否开启私聊 AI 自动回复（默认 true）。 */
    public boolean isEnabled(String h) {
        String v = redis.configAll(h).get(CFG_AI_REPLY_ENABLED);
        return v == null || !v.equalsIgnoreCase("false");
    }

    /**
     * 处理一条私聊文本。
     *
     * @return true = 已交给 AI 管家处理（消息消费）；false = 未开启，走默认落库流程
     */
    public boolean handle(String plainToken, String h, long userId, String username, long chatId, String text) {
        if (!isEnabled(h)) {
            log.debug("[私聊] AI 自动回复未开启，跳过 user={}", userId);
            return false;
        }
        log.info("[私聊] 触发 AI 管家 user={}({}) chat={} q={}",
                username, userId, chatId, Tokens.tail(text, 120));
        aiButler.askAsync(plainToken, chatId, h, userId, username, text);
        return true;
    }
}
