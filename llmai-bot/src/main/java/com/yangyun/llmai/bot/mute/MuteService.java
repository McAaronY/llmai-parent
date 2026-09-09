package com.yangyun.llmai.bot.mute;

import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.support.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 用户禁言（迁移点 2）：基于 Redis TTL 实现"到期自动解封"。
 *
 * <p>业务级禁言：Webhook 收到被禁言用户的消息时直接拦截（不落库、不触发命令/AI）。
 * 另有 Telegram 原生 restrictChatMember（群聊场景）由后台管理服务按需叠加调用。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MuteService {

    /** 单次禁言上限：7 天（秒）。 */
    public static final long MAX_MINUTES = 7 * 24 * 60;

    private final BotRedisRepository redis;

    /**
     * 禁言指定用户。
     *
     * @return 实际禁言秒数
     */
    public long mute(String h, long userId, int minutes, String reason) {
        if (minutes <= 0) {
            throw new com.yangyun.llmai.common.web.BusinessException(400, "禁言时长必须大于 0 分钟");
        }
        long clamped = Math.min(minutes, MAX_MINUTES);
        redis.setMute(h, userId, clamped * 60, reason == null ? "" : reason);
        log.info("[禁言] user={} 时长={}分钟 原因={}", userId, clamped, Tokens.tail(reason, 100));
        return clamped * 60;
    }

    /** 解除禁言。 */
    public boolean unmute(String h, long userId) {
        boolean muted = isMuted(h, userId);
        redis.delMute(h, userId);
        if (muted) {
            log.info("[禁言] 手动解封 user={}", userId);
        }
        return muted;
    }

    /** 是否处于禁言中。 */
    public boolean isMuted(String h, long userId) {
        return redis.muteReason(h, userId) != null;
    }

    /** 剩余秒数（未禁言返回 0）。 */
    public long remainSeconds(String h, long userId) {
        long ttl = redis.muteTtl(h, userId);
        return ttl > 0 ? ttl : 0;
    }

    /** 该 Bot 当前禁言名单（自动过滤已过期条目）。 */
    public List<Map<String, Object>> listMutes(String h) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String uidStr : redis.mutedUserIds(h)) {
            try {
                long uid = Long.parseLong(uidStr);
                String reason = redis.muteReason(h, uid);
                if (reason == null) {
                    continue; // 已过期，跳过
                }
                Map<String, Object> item = new java.util.LinkedHashMap<>();
                item.put("userId", uid);
                item.put("reason", reason);
                item.put("remainSeconds", remainSeconds(h, uid));
                out.add(item);
            } catch (NumberFormatException e) {
                log.warn("[禁言] 非法索引条目: {}", uidStr);
            }
        }
        return out;
    }
}
