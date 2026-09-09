package com.yangyun.llmai.ai.memory;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 进程内记忆存储（默认实现）。
 *
 * <p>key = {@code sessionId + "|" + agentName}，一个会话里每个 Agent 各占一条记录。
 * 只依赖 JDK 并发容器，开发环境零外部依赖；生产要跨实例共享记忆时把
 * {@code llm.memory-store} 配成 {@code redis} 换成 {@link RedisMemoryStore}。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "llm", name = "memory-store",
        havingValue = "memory", matchIfMissing = true)
public class InMemoryMemoryStore implements MemoryStore {

    private final Map<String, MemoryRecord> records = new ConcurrentHashMap<>();

    @Override
    public MemoryRecord find(String sessionId, String agentName) {
        MemoryRecord record = records.get(key(sessionId, agentName));
        return record == null ? null : record.copy();
    }

    @Override
    public List<MemoryRecord> findBySession(String sessionId) {
        List<MemoryRecord> list = new ArrayList<>();
        records.forEach((k, v) -> {
            if (v.getSessionId().equals(sessionId)) {
                list.add(v.copy());
            }
        });
        list.sort(Comparator.comparing(MemoryRecord::getUpdatedAt));
        return list;
    }

    @Override
    public List<MemoryRecord> findAll() {
        List<MemoryRecord> list = new ArrayList<>();
        records.values().forEach(v -> list.add(v.copy()));
        list.sort(Comparator.comparing(MemoryRecord::getUpdatedAt));
        return list;
    }

    @Override
    public void update(String sessionId, String agentName, Consumer<MemoryRecord> mutator) {
        records.compute(key(sessionId, agentName), (k, existing) -> {
            MemoryRecord record = existing != null ? existing : MemoryRecord.of(sessionId, agentName);
            mutator.accept(record);
            return record;
        });
    }

    @Override
    public int deleteByAgent(String agentName) {
        List<String> keys = records.keySet().stream()
                .filter(k -> k.endsWith("|" + agentName))
                .toList();
        keys.forEach(records::remove);
        return keys.size();
    }

    @Override
    public int deleteSession(String sessionId) {
        List<String> keys = records.keySet().stream()
                .filter(k -> k.startsWith(sessionId + "|"))
                .toList();
        keys.forEach(records::remove);
        return keys.size();
    }

    @Override
    public String name() {
        return "memory";
    }

    private static String key(String sessionId, String agentName) {
        return sessionId + "|" + agentName;
    }
}
