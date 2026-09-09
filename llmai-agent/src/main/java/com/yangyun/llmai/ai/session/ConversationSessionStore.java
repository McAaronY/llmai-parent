package com.yangyun.llmai.ai.session;

import java.util.Optional;

/**
 * 会话状态存储：保存 LLM 工具循环的中间态，等前端回喂 FRONTEND 工具结果后恢复。
 *
 * <p>实现方式：</p>
 * <ul>
 *   <li>{@code RedisConversationSessionStore} - 生产环境，使用 Redis 持久化（默认 TTL 5 分钟）</li>
 *   <li>{@code InMemoryConversationSessionStore} - 测试环境，使用 ConcurrentHashMap（无 TTL）</li>
 * </ul>
 *
 * <p>Redis key 格式: {@code llmai:conv:session:<sessionId>}</p>
 */
public interface ConversationSessionStore {

    /** 保存会话（覆盖同名 session），支持自定义 TTL（秒）；TTL<=0 表示用默认 */
    void save(ConversationSession session, long ttlSeconds);

    /** 读取会话，不存在返回 Optional.empty() */
    Optional<ConversationSession> load(String sessionId);

    /** 读取并刷新 TTL（命中即续命，避免长时间等待前端回喂时被回收） */
    Optional<ConversationSession> loadAndTouch(String sessionId, long ttlSeconds);

    /** 删除会话（前端已收到最终回答 / 主动取消） */
    void delete(String sessionId);

    /** 默认 TTL（秒）：5 分钟 */
    long DEFAULT_TTL_SECONDS = 5 * 60;
}
