package com.yangyun.llmai.ai.memory;


import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Redis 记忆存储：{@code llm.memory-store: redis} 时启用，记忆可跨实例共享、重启不丢。
 *
 * <p>key 设计：</p>
 * <pre>
 *   llmai:memory:record:&lt;sessionId&gt;|&lt;agentName&gt;   → MemoryRecord（JSON，带 TTL）
 *   llmai:memory:index:session:&lt;sessionId&gt;        → 该会话下出现过的 agentName 集合
 *   llmai:memory:index:all                         → 全部 "sessionId|agentName" 成员（运维用）
 * </pre>
 *
 * <p>{@link #update} 是「读-改-写」，多实例同时写同一条记忆时后写覆盖先写；
 * 记忆是尽力而为的上下文，不做分布式锁。</p>
 */

@Component
@ConditionalOnProperty(prefix = "llm", name = "memory-store", havingValue = "redis")
public class RedisMemoryStore implements MemoryStore {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(RedisMemoryStore.class);

    private static final String RECORD_PREFIX = "llmai:memory:record:";
    private static final String SESSION_INDEX_PREFIX = "llmai:memory:index:session:";
    private static final String ALL_INDEX = "llmai:memory:index:all";

    private final RedisTemplate<String, Object> redisTemplate;
    private final long ttlSeconds;

    public RedisMemoryStore(RedisTemplate<String, Object> redisTemplate,
                            @Value("${llm.memory-ttl-seconds:604800}") long ttlSeconds) {
        this.redisTemplate = redisTemplate;
        this.ttlSeconds = ttlSeconds;
        log.info("🧠 记忆存储使用 Redis 实现（TTL={}s）", ttlSeconds);
    }

    @Override
    public MemoryRecord find(String sessionId, String agentName) {
        return read(sessionId, agentName);
    }

    @Override
    public List<MemoryRecord> findBySession(String sessionId) {
        Set<Object> agents = redisTemplate.opsForSet().members(SESSION_INDEX_PREFIX + sessionId);
        List<MemoryRecord> list = new ArrayList<>();
        if (agents == null) {
            return list;
        }
        for (Object agent : agents) {
            MemoryRecord record = read(sessionId, String.valueOf(agent));
            if (record != null) {
                list.add(record);
            }
        }
        return list;
    }

    @Override
    public List<MemoryRecord> findAll() {
        Set<Object> keys = redisTemplate.opsForSet().members(ALL_INDEX);
        List<MemoryRecord> list = new ArrayList<>();
        if (keys == null) {
            return list;
        }
        for (Object member : keys) {
            String[] parts = String.valueOf(member).split("\\|", 2);
            if (parts.length != 2) {
                continue;
            }
            MemoryRecord record = read(parts[0], parts[1]);
            if (record == null) {
                // 记录已按 TTL 过期，索引顺手清掉
                redisTemplate.opsForSet().remove(ALL_INDEX, member);
            } else {
                list.add(record);
            }
        }
        return list;
    }

    @Override
    public void update(String sessionId, String agentName, Consumer<MemoryRecord> mutator) {
        MemoryRecord record = read(sessionId, agentName);
        if (record == null) {
            record = MemoryRecord.of(sessionId, agentName);
        }
        mutator.accept(record);
        String key = recordKey(sessionId, agentName);
        redisTemplate.opsForValue().set(key, record, Duration.ofSeconds(ttlSeconds));
        redisTemplate.opsForSet().add(SESSION_INDEX_PREFIX + sessionId, agentName);
        redisTemplate.opsForSet().add(ALL_INDEX, sessionId + "|" + agentName);
        redisTemplate.expire(SESSION_INDEX_PREFIX + sessionId, Duration.ofSeconds(ttlSeconds));
        log.debug("💾 [redis] 写入记忆: {} (history={}, semantic={})", key,
                record.getHistory().size(), record.status());
    }

    @Override
    public int deleteByAgent(String agentName) {
        List<Object> members = members(ALL_INDEX);
        int deleted = 0;
        for (Object member : members) {
            String text = String.valueOf(member);
            String[] parts = text.split("\\|", 2);
            if (parts.length != 2 || !parts[1].equals(agentName)) {
                continue;
            }
            redisTemplate.delete(recordKey(parts[0], parts[1]));
            redisTemplate.opsForSet().remove(ALL_INDEX, member);
            redisTemplate.opsForSet().remove(SESSION_INDEX_PREFIX + parts[0], parts[1]);
            deleted++;
        }
        log.info("🗑️ [redis] 清除 Agent[{}] 记忆 {} 条", agentName, deleted);
        return deleted;
    }

    @Override
    public int deleteSession(String sessionId) {
        List<Object> members = members(SESSION_INDEX_PREFIX + sessionId);
        int deleted = 0;
        for (Object member : members) {
            String agentName = String.valueOf(member);
            redisTemplate.delete(recordKey(sessionId, agentName));
            redisTemplate.opsForSet().remove(ALL_INDEX, sessionId + "|" + agentName);
            deleted++;
        }
        redisTemplate.delete(SESSION_INDEX_PREFIX + sessionId);
        log.info("🗑️ [redis] 清除会话[{}] 记忆 {} 条", sessionId, deleted);
        return deleted;
    }

    @Override
    public String name() {
        return "redis";
    }

    private MemoryRecord read(String sessionId, String agentName) {
        Object raw = redisTemplate.opsForValue().get(recordKey(sessionId, agentName));
        return raw instanceof MemoryRecord record ? record : null;
    }

    private List<Object> members(String key) {
        Set<Object> set = redisTemplate.opsForSet().members(key);
        return set == null ? List.of() : new ArrayList<>(set);
    }

    private static String recordKey(String sessionId, String agentName) {
        return RECORD_PREFIX + sessionId + "|" + agentName;
    }
}
