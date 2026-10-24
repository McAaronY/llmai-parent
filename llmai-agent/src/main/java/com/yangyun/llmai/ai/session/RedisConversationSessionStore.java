package com.yangyun.llmai.ai.session;


import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * 基于 Redis 的会话存储：默认 TTL 5 分钟，每次命中都续命。
 *
 * <p>依赖项目里已有的 {@code RedisTemplate<String, Object>}（Jackson 序列化）。
 * 没有 Redis 连接时构造会失败——这是预期行为：生产环境必须有 Redis。</p>
 */

@Component
public class RedisConversationSessionStore implements ConversationSessionStore {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RedisConversationSessionStore.class);
    private static final String KEY_PREFIX = "llmai:conv:session:";

    private final RedisTemplate<String, Object> redisTemplate;

    public RedisConversationSessionStore(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void save(ConversationSession session, long ttlSeconds) {
        if (session == null || session.getSessionId() == null) {
            throw new IllegalArgumentException("session 与 sessionId 不可为空");
        }
        long ttl = ttlSeconds > 0 ? ttlSeconds : DEFAULT_TTL_SECONDS;
        String key = key(session.getSessionId());
        redisTemplate.opsForValue().set(key, session, Duration.ofSeconds(ttl));
        log.debug("💾 [redis] 保存会话: {} (ttl={}s)", session.getSessionId(), ttl);
    }

    @Override
    public Optional<ConversationSession> load(String sessionId) {
        if (sessionId == null) return Optional.empty();
        Object raw = redisTemplate.opsForValue().get(key(sessionId));
        if (raw instanceof ConversationSession s) {
            return Optional.of(s);
        }
        return Optional.empty();
    }

    @Override
    public Optional<ConversationSession> loadAndTouch(String sessionId, long ttlSeconds) {
        Optional<ConversationSession> s = load(sessionId);
        s.ifPresent(session -> {
            long ttl = ttlSeconds > 0 ? ttlSeconds : DEFAULT_TTL_SECONDS;
            redisTemplate.expire(key(sessionId), Duration.ofSeconds(ttl));
        });
        return s;
    }

    @Override
    public void delete(String sessionId) {
        if (sessionId == null) return;
        Boolean removed = redisTemplate.delete(key(sessionId));
        if (Boolean.TRUE.equals(removed)) {
            log.debug("🗑️ [redis] 删除会话: {}", sessionId);
        }
    }

    private static String key(String sessionId) {
        return KEY_PREFIX + sessionId;
    }
}
