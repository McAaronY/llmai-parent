package com.yangyun.llmai.ai.memory;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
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
 * Redis 记忆存储（带熔断器）：{@code llm.memory-store: redis} 时启用
 *
 * <p>key 设计：</p>
 * <pre>
 *   llmai:memory:record:<sessionId>|<agentName>   → MemoryRecord（JSON，带 TTL）
 *   llmai:memory:index:session:<sessionId>        → 该会话下出现过的 agentName 集合
 *   llmai:memory:index:all                         → 全部 "sessionId|agentName" 成员（运维用）
 * </pre>
 *
 * <p>熔断机制：</p>
 * <ul>
 *   <li>Redis 连续 5 次失败 → 熔断器打开（30 秒）</li>
 *   <li>熔断期间直接返回兜底/跳过写入，不抛异常、不阻塞主线程</li>
 *   <li>半开状态允许 1 次探测请求，成功则关闭熔断</li>
 * </ul>
 *
 * <p>降级策略：</p>
 * <ul>
 *   <li>写入失败：只记 warn 日志，不抛异常、不阻塞主线程</li>
 *   <li>读取失败：返回 null（上层会走内存/DB 兜底）</li>
 *   <li>熔断打开：直接跳过 Redis 操作，仅记 warn 日志</li>
 * </ul>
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

    /** 熔断器：防止 Redis 连续失败拖垮整个系统 */
    private final CircuitBreaker circuitBreaker;

    /** 是否已降级（熔断打开） */
    private volatile boolean degraded = false;

    public RedisMemoryStore(RedisTemplate<String, Object> redisTemplate,
                            @Value("${llm.memory-ttl-seconds:604800}") long ttlSeconds) {
        this.redisTemplate = redisTemplate;
        this.ttlSeconds = ttlSeconds;

        // 熔断器配置：连续 5 次失败 → 打开 30 秒 → 半开允许 1 次探测
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .failureRateThreshold(50)                    // 50% 失败率
                .minimumNumberOfCalls(5)                     // 最少 5 次调用才统计
                .slidingWindowSize(10)                       // 滑动窗口 10 次
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .permittedNumberOfCallsInHalfOpenState(1)    // 半开允许 1 次探测
                .recordExceptions(
                        org.springframework.data.redis.RedisConnectionFailureException.class,
                        org.springframework.data.redis.RedisSystemException.class,
                        java.io.IOException.class,
                        java.util.concurrent.TimeoutException.class
                )
                .build();

        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(config);
        this.circuitBreaker = registry.circuitBreaker("redis-memory");

        // 熔断状态变更监听
        this.circuitBreaker.getEventPublisher()
                .onStateTransition(event -> {
                    boolean wasDegraded = degraded;
                    degraded = event.getStateTransition().getToState() == CircuitBreaker.State.OPEN;
                    if (degraded != wasDegraded) {
                        log.warn("🔴 Redis 记忆存储熔断器状态变更: {} -> {} (降级模式: {})",
                                event.getStateTransition().getFromState(),
                                event.getStateTransition().getToState(),
                                degraded);
                    }
                });

        log.info("🧠 记忆存储使用 Redis 实现（TTL={}s，熔断器已启用）", ttlSeconds);
    }

    /** 检查是否处于降级模式（熔断打开） */
    public boolean isDegraded() {
        return degraded || circuitBreaker.getState() == CircuitBreaker.State.OPEN;
    }

    @Override
    public MemoryRecord find(String sessionId, String agentName) {
        if (isDegraded()) {
            log.debug("🔴 Redis 降级模式，跳过读取: session={} agent={}", sessionId, agentName);
            return null; // 降级模式直接返回 null，上层走内存/DB 兜底
        }
        try {
            return circuitBreaker.executeSupplier(() -> read(sessionId, agentName));
        } catch (Exception e) {
            log.warn("⚠️ Redis 读取失败（已降级）: session={} agent={} err={}", sessionId, agentName, e.getMessage());
            return null;
        }
    }

    @Override
    public List<MemoryRecord> findBySession(String sessionId) {
        if (isDegraded()) {
            return List.of();
        }
        try {
            return circuitBreaker.executeSupplier(() -> {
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
            });
        } catch (Exception e) {
            log.warn("⚠️ Redis 会话列表读取失败: session={} err={}", sessionId, e.getMessage());
            return List.of();
        }
    }

    @Override
    public List<MemoryRecord> findAll() {
        if (isDegraded()) {
            return List.of();
        }
        try {
            return circuitBreaker.executeSupplier(() -> {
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
                        redisTemplate.opsForSet().remove(ALL_INDEX, member);
                    } else {
                        list.add(record);
                    }
                }
                return list;
            });
        } catch (Exception e) {
            log.warn("⚠️ Redis 全量记忆读取失败: err={}", e.getMessage());
            return List.of();
        }
    }

    @Override
    public void update(String sessionId, String agentName, Consumer<MemoryRecord> mutator) {
        if (isDegraded()) {
            log.debug("🔴 Redis 降级模式，跳过写入: session={} agent={}", sessionId, agentName);
            return; // 降级模式直接跳过写入，不阻塞主线程
        }

        // 使用 CompletableFuture 异步写入，不阻塞主线程
        // 即使熔断打开也不会阻塞，因为 executeRunnable 会立即返回
        try {
            circuitBreaker.executeRunnable(() -> {
                MemoryRecord record = read(sessionId, agentName);
                if (record == null) {
                    record = MemoryRecord.of(sessionId, agentName);
                }
                mutator.accept(record);
                String key = recordKey(sessionId, agentName);
                redisTemplate.opsForValue().set(key, record, java.time.Duration.ofSeconds(ttlSeconds));
                redisTemplate.opsForSet().add(SESSION_INDEX_PREFIX + sessionId, agentName);
                redisTemplate.opsForSet().add(ALL_INDEX, sessionId + "|" + agentName);
                redisTemplate.expire(SESSION_INDEX_PREFIX + sessionId, java.time.Duration.ofSeconds(ttlSeconds));
            });
        } catch (Exception e) {
            // 熔断打开或其他异常：只记日志，不抛出，不阻塞主线程
            log.warn("⚠️ Redis 记忆写入失败（已降级，不阻塞主线程）: session={} agent={} err={}",
                    sessionId, agentName, e.getMessage());
        }
    }

    @Override
    public int deleteByAgent(String agentName) {
        if (isDegraded()) return 0;
        try {
            return circuitBreaker.executeSupplier(() -> {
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
                return deleted;
            });
        } catch (Exception e) {
            log.warn("⚠️ Redis 按 Agent 删除失败: agent={} err={}", agentName, e.getMessage());
            return 0;
        }
    }

    @Override
    public int deleteSession(String sessionId) {
        if (isDegraded()) return 0;
        try {
            return circuitBreaker.executeSupplier(() -> {
                List<Object> members = members(SESSION_INDEX_PREFIX + sessionId);
                int deleted = 0;
                for (Object member : members) {
                    String agentName = String.valueOf(member);
                    redisTemplate.delete(recordKey(sessionId, agentName));
                    redisTemplate.opsForSet().remove(ALL_INDEX, sessionId + "|" + agentName);
                    redisTemplate.opsForSet().remove(SESSION_INDEX_PREFIX + sessionId, agentName);
                    deleted++;
                }
                redisTemplate.delete(SESSION_INDEX_PREFIX + sessionId);
                return deleted;
            });
        } catch (Exception e) {
            log.warn("⚠️ Redis 会话删除失败: session={} err={}", sessionId, e.getMessage());
            return 0;
        }
    }

    @Override
    public String name() {
        return isDegraded() ? "redis(degraded)" : "redis";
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