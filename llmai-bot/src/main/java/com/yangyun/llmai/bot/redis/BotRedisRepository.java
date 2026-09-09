package com.yangyun.llmai.bot.redis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.bot.game.GameSession;
import com.yangyun.llmai.bot.support.Tokens;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Bot 热数据 Redis 仓储（对应优化点 1：部分数据迁移到 Redis）。
 *
 * <p>承载：活跃 Bot 集合、用户缓存、禁言（TTL 自动解封）、每分钟限流、
 * 游戏会话、胜场排行榜、运行配置、最近消息环形队列、当日统计。</p>
 *
 * <p><b>降级约定</b>：所有方法内部吞掉异常并返回默认值，仅记 WARN 日志——
 * Redis 故障不允许影响 Telegram 收发主流程。</p>
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class BotRedisRepository {

    private final StringRedisTemplate redis;
    private final ObjectMapper om;

    // ==================== 通用防御包装 ====================

    private <T> T safe(String op, Supplier<T> action, T defaultValue) {
        try {
            return action.get();
        } catch (Exception e) {
            log.warn("[Redis] 操作 {} 失败（降级为默认值）: {}", op, e.getMessage());
            return defaultValue;
        }
    }

    private void safeVoid(String op, Runnable action) {
        safe(op, () -> {
            action.run();
            return null;
        }, null);
    }

    // ==================== 活跃 Bot 集合 ====================

    /** 注册活跃 Bot 到 Redis 集合（与内存 Registry 双写）。 */
    public void addActiveBot(String plainToken) {
        safeVoid("addActiveBot", () -> redis.opsForSet().add(RedisKeys.ACTIVE_BOTS, plainToken));
    }

    public void removeActiveBot(String plainToken) {
        safeVoid("removeActiveBot", () -> redis.opsForSet().remove(RedisKeys.ACTIVE_BOTS, plainToken));
    }

    public Set<String> activeBots() {
        return safe("activeBots", () -> redis.opsForSet().members(RedisKeys.ACTIVE_BOTS), Collections.emptySet());
    }

    // ==================== 用户缓存 ====================

    /** 缓存 t_users 热字段，TTL 7 天。 */
    public void cacheUser(String h, long userId, String username, long chatId) {
        String key = RedisKeys.userKey(h, userId);
        safeVoid("cacheUser:" + key, () -> {
            var m = redis.opsForHash();
            m.put(key, "userId", String.valueOf(userId));
            m.put(key, "username", username == null ? "" : username);
            m.put(key, "chatId", String.valueOf(chatId));
            redis.expire(key, Duration.ofDays(7));
        });
    }

    @SuppressWarnings("unchecked")
    public Map<String, String> userCache(String h, long userId) {
        Map<Object, Object> raw = safe("userCache",
                () -> redis.opsForHash().entries(RedisKeys.userKey(h, userId)), Map.of());
        Map<String, String> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> out.put(String.valueOf(k), String.valueOf(v)));
        return out;
    }

    public void evictUser(String h, long userId) {
        safeVoid("evictUser", () -> redis.delete(RedisKeys.userKey(h, userId)));
    }

    // ==================== 禁言（迁移点 2） ====================

    /** 设置禁言，TTL = seconds，到期自动解封。 */
    public void setMute(String h, long userId, long seconds, String reason) {
        String key = RedisKeys.muteKey(h, userId);
        safeVoid("setMute:" + key, () -> {
            redis.opsForValue().set(key, reason == null ? "" : reason, Duration.ofSeconds(seconds));
            redis.opsForSet().add(RedisKeys.mutesIndexKey(h), String.valueOf(userId));
        });
    }

    /** 禁言原因；null 表示未禁言。 */
    public String muteReason(String h, long userId) {
        return safe("muteReason", () -> redis.opsForValue().get(RedisKeys.muteKey(h, userId)), null);
    }

    /** 剩余秒数；key 不存在返回 -2，无 TTL 返回 -1。 */
    public long muteTtl(String h, long userId) {
        return safe("muteTtl", () -> redis.getExpire(RedisKeys.muteKey(h, userId)), -2L);
    }

    public void delMute(String h, long userId) {
        safeVoid("delMute", () -> {
            redis.delete(RedisKeys.muteKey(h, userId));
            redis.opsForSet().remove(RedisKeys.mutesIndexKey(h), String.valueOf(userId));
        });
    }

    public Set<String> mutedUserIds(String h) {
        return safe("mutedUserIds", () -> redis.opsForSet().members(RedisKeys.mutesIndexKey(h)), Collections.emptySet());
    }

    /** 提示限频闸门：60s 内只提示一次禁言信息。 */
    public boolean acquireNoticeGate(String h, long userId, Duration ttl) {
        Boolean ok = safe("acquireNoticeGate",
                () -> redis.opsForValue().setIfAbsent(RedisKeys.muteGateKey(h, userId), "1", ttl), false);
        return Boolean.TRUE.equals(ok);
    }

    // ==================== 限流计数 ====================

    /** 自增并返回本分钟窗口内计数（首次写入自动补 TTL）。 */
    public long hitAndCount(String h, long userId) {
        long bucket = System.currentTimeMillis() / 60_000;
        String key = RedisKeys.rateLimitKey(h, userId, bucket);
        Long n = safe("hitAndCount", () -> {
            Long v = redis.opsForValue().increment(key);
            if (v != null && v == 1L) {
                redis.expire(key, Duration.ofSeconds(120));
            }
            return v;
        }, 0L);
        return n == null ? 0L : n;
    }

    // ==================== 游戏会话（迁移点 3） ====================

    public void saveGame(String h, long userId, GameSession session, Duration ttl) {
        try {
            String json = om.writeValueAsString(session);
            safeVoid("saveGame", () ->
                    redis.opsForValue().set(RedisKeys.gameKey(h, userId), json, ttl));
        } catch (Exception e) {
            log.warn("[Redis] 游戏会话序列化失败: {}", e.getMessage());
        }
    }

    public Optional<GameSession> findGame(String h, long userId) {
        String json = safe("findGame", () -> redis.opsForValue().get(RedisKeys.gameKey(h, userId)), null);
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(om.readValue(json, GameSession.class));
        } catch (Exception e) {
            log.warn("[Redis] 游戏会话反序列化失败，按无会话处理: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public void deleteGame(String h, long userId) {
        safeVoid("deleteGame", () -> redis.delete(RedisKeys.gameKey(h, userId)));
    }

    // ==================== 胜场排行榜 ====================

    /** 记一次胜场：ZSET 加分 + 维护最新用户名。 */
    public double addWin(String h, long userId, String username) {
        Double score = safe("addWin", () -> {
            Double s = redis.opsForZSet().incrementScore(RedisKeys.rankKey(h), String.valueOf(userId), 1);
            if (username != null && !username.isBlank()) {
                redis.opsForHash().put(RedisKeys.rankNameKey(h), String.valueOf(userId), username);
            }
            return s;
        }, 0.0);
        return score == null ? 0.0 : score;
    }

    /** Top N：member=userId，score=胜场。 */
    public List<ZSetOperations.TypedTuple<String>> topPlayers(String h, int topN) {
        Set<ZSetOperations.TypedTuple<String>> set = safe("topPlayers",
                () -> redis.opsForZSet().reverseRangeWithScores(RedisKeys.rankKey(h), 0, Math.max(0, topN - 1)),
                Collections.emptySet());
        return List.copyOf(set);
    }

    /** 排行榜里 userId 对应的最新用户名（可能缺失）。 */
    public String playerName(String h, long userId) {
        Object name = safe("playerName",
                () -> redis.opsForHash().get(RedisKeys.rankNameKey(h), String.valueOf(userId)), null);
        return name == null ? null : String.valueOf(name);
    }

    // ==================== 运行配置 ====================

    public void putConfig(String h, String field, String value) {
        safeVoid("putConfig", () -> redis.opsForHash().put(RedisKeys.configKey(h), field, value));
    }

    public Map<String, String> configAll(String h) {
        Map<Object, Object> raw = safe("configAll",
                () -> redis.opsForHash().entries(RedisKeys.configKey(h)), Map.of());
        Map<String, String> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> out.put(String.valueOf(k), String.valueOf(v)));
        return out;
    }

    // ==================== 最近消息环形队列 ====================

    /** LPUSH + LTRIM 保持最近 keep 条，TTL 24h。json 为空则跳过。 */
    public void pushRecent(String h, String json, int keep) {
        if (json == null || json.isBlank()) {
            return;
        }
        safeVoid("pushRecent", () -> {
            String key = RedisKeys.recentKey(h);
            redis.opsForList().leftPush(key, json);
            redis.opsForList().trim(key, 0, Math.max(0, keep - 1));
            redis.expire(key, Duration.ofHours(24));
        });
    }

    public List<String> recentMessages(String h, int limit) {
        return safe("recentMessages",
                () -> redis.opsForList().range(RedisKeys.recentKey(h), 0, Math.max(0, limit - 1)),
                Collections.emptyList());
    }

    // ==================== 当日统计 ====================

    public void incrStat(String h, String field) {
        safeVoid("incrStat", () ->
                redis.opsForHash().increment(RedisKeys.statKey(h, LocalDate.now()), field, 1));
    }

    public Map<String, String> todayStat(String h) {
        Map<Object, Object> raw = safe("todayStat",
                () -> redis.opsForHash().entries(RedisKeys.statKey(h, LocalDate.now())), Map.of());
        Map<String, String> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> out.put(String.valueOf(k), String.valueOf(v)));
        return out;
    }
}
