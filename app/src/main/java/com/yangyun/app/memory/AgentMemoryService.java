package com.yangyun.app.memory;

import java.util.List;
import java.util.Map;

public interface AgentMemoryService {
    void append(String agentKey, String role, String content);
    List<MemoryEntry> getHistory(String agentKey);
    List<MemoryEntry> getRecentHistory(String agentKey, int rounds);
    void clear(String agentKey);
    Map<String, List<MemoryEntry>> getAllHistories();
}
