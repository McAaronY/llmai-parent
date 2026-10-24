package com.yangyun.llmai.ai.session;


import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版会话存储。
 *
 * <p>仅在没有其他 {@link ConversationSessionStore} Bean 时作为兜底（生产使用 Redis 版）；
 * 不实现 TTL，靠 {@link #delete(String)} 显式清理。</p>
 */

@Component
@ConditionalOnMissingBean(RedisConversationSessionStore.class)
public class InMemoryConversationSessionStore implements ConversationSessionStore {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(InMemoryConversationSessionStore.class);
    private final ConcurrentHashMap<String, ConversationSession> store = new ConcurrentHashMap<>();

    @Override
    public void save(ConversationSession session, long ttlSeconds) {
        if (session == null || session.getSessionId() == null) {
            throw new IllegalArgumentException("session 与 sessionId 不可为空");
        }
        store.put(session.getSessionId(), session);
        log.debug("💾 [in-memory] 保存会话: {} (ttl={}s, ignored)", session.getSessionId(), ttlSeconds);
    }

    @Override
    public Optional<ConversationSession> load(String sessionId) {
        return Optional.ofNullable(store.get(sessionId));
    }

    @Override
    public Optional<ConversationSession> loadAndTouch(String sessionId, long ttlSeconds) {
        return load(sessionId);
    }

    @Override
    public void delete(String sessionId) {
        ConversationSession removed = store.remove(sessionId);
        if (removed != null) {
            log.debug("🗑️ [in-memory] 删除会话: {}", sessionId);
        }
    }
}
