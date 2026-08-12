package com.yangyun.app.memory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class InMemoryAgentMemoryService implements AgentMemoryService {

    private final Map<String, List<MemoryEntry>> memoryStore = new ConcurrentHashMap<>();
    private final int maxRounds;

    public InMemoryAgentMemoryService(@Value("${llm.memory.max-rounds:10}") int maxRounds) {
        this.maxRounds = maxRounds;
    }

    @Override
    public void append(String agentKey, String role, String content) {
        memoryStore.computeIfAbsent(agentKey, k -> new ArrayList<>())
                .add(new MemoryEntry(role, content));
    }

    @Override
    public List<MemoryEntry> getHistory(String agentKey) {
        return Collections.unmodifiableList(
                memoryStore.getOrDefault(agentKey, List.of())
        );
    }

    @Override
    public List<MemoryEntry> getRecentHistory(String agentKey, int rounds) {
        List<MemoryEntry> all = memoryStore.getOrDefault(agentKey, List.of());
        int fromIndex = Math.max(0, all.size() - rounds * 2);
        return Collections.unmodifiableList(all.subList(fromIndex, all.size()));
    }

    @Override
    public void clear(String agentKey) {
        memoryStore.remove(agentKey);
    }

    @Override
    public Map<String, List<MemoryEntry>> getAllHistories() {
        return Collections.unmodifiableMap(memoryStore);
    }
}
