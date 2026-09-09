package com.yangyun.llmai.ai.memory;

import java.time.LocalDateTime;

public record MemoryEntry(
        String role,
        String content,
        LocalDateTime timestamp
) {
    public MemoryEntry(String role, String content) {
        this(role, content, LocalDateTime.now());
    }
}
