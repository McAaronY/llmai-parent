package com.yangyun.llmai.bot.redis;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Redis key 设计中心（{h} = sha256(明文 botToken)，避免明文 token 落 Redis）。
 *
 * <pre>
 * bot:active                     SET   活跃 Bot 集合（重启恢复 / 多实例对账）
 * bot:user:{h}:{userId}          HASH  用户缓存 username/chatId          TTL 7d
 * bot:mute:{h}:{userId}          STR   禁言原因                            TTL = 禁言时长
 * bot:mutes:{h}                  SET   该 Bot 下被禁言用户索引
 * bot:mutegate:{h}:{userId}      STR   禁言提示限频闸门                    TTL 60s
 * bot:rl:{h}:{userId}:{bucket}   STR   每分钟消息限流计数                   TTL 120s
 * bot:game:{h}:{userId}          JSON  游戏会话（猜数字）                   TTL 15min
 * bot:rank:{h}                   ZSET  游戏胜场排行 member=userId
 * bot:rankname:{h}               HASH  排行榜 userId → 最新用户名
 * bot:cfg:{h}                    HASH  Bot 运行配置 aiReplyEnabled/welcomeMessage
 * bot:recent:{h}                 LIST  最近消息环形队列(JSON)，上限 200     TTL 24h
 * bot:stat:{h}:{yyyyMMdd}        HASH  当日消息/禁言拦截等计数              TTL 7d
 * </pre>
 */
public final class RedisKeys {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private RedisKeys() {
    }

    public static final String ACTIVE_BOTS = "bot:active";

    public static String userKey(String h, long userId) {
        return "bot:user:" + h + ":" + userId;
    }

    public static String muteKey(String h, long userId) {
        return "bot:mute:" + h + ":" + userId;
    }

    public static String mutesIndexKey(String h) {
        return "bot:mutes:" + h;
    }

    public static String muteGateKey(String h, long userId) {
        return "bot:mutegate:" + h + ":" + userId;
    }

    public static String rateLimitKey(String h, long userId, long minuteBucket) {
        return "bot:rl:" + h + ":" + userId + ":" + minuteBucket;
    }

    public static String gameKey(String h, long userId) {
        return "bot:game:" + h + ":" + userId;
    }

    public static String rankKey(String h) {
        return "bot:rank:" + h;
    }

    public static String rankNameKey(String h) {
        return "bot:rankname:" + h;
    }

    public static String configKey(String h) {
        return "bot:cfg:" + h;
    }

    public static String recentKey(String h) {
        return "bot:recent:" + h;
    }

    public static String statKey(String h, LocalDate day) {
        return "bot:stat:" + h + ":" + day.format(DAY);
    }
}
