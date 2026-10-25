package com.yangyun.app.module.chat;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.ai.memory.MemoryEntry;
import com.yangyun.llmai.ai.memory.PersistentChatHistory;
import com.yangyun.llmai.common.db.entity.AiChatMessageEntity;
import com.yangyun.llmai.common.db.mapper.AiChatMessageMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * {@link PersistentChatHistory} 的 DB 实现：语义记忆拿不到历史时，回退读 {@code ai_chat_message}。
 *
 * <p>正是这次「看日志」暴露出来的问题：对话落库了 MySQL，但 LLM 的上下文构建从不读 DB，
 * 语义记忆又用进程内内存，应用一重启，续聊时历史就没了。这个 Bean 把 DB 历史接回上下文链路。</p>
 */
@Service
public class DbChatHistorySource implements PersistentChatHistory {

    private static final Logger log = LoggerFactory.getLogger(DbChatHistorySource.class);

    /** 单次最多回读条数（防某个会话被刷了巨量消息把 prompt 撑爆） */
    private static final int HARD_MAX = 100;

    private final AiChatMessageMapper messageMapper;

    public DbChatHistorySource(AiChatMessageMapper messageMapper) {
        this.messageMapper = messageMapper;
    }

    @Override
    public List<MemoryEntry> recentHistory(String sessionId, int maxEntries) {
        if (sessionId == null || sessionId.isBlank()) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(maxEntries, HARD_MAX));
        List<AiChatMessageEntity> rows = messageMapper.selectList(
                new LambdaQueryWrapper<AiChatMessageEntity>()
                        .eq(AiChatMessageEntity::getSessionId, sessionId)
                        .orderByDesc(AiChatMessageEntity::getId)
                        .last("limit " + limit));
        // 上面的查询取的是最新 limit 条（倒序），反转为时间正序后交给模型
        List<MemoryEntry> entries = new ArrayList<>(rows.size());
        for (int i = rows.size() - 1; i >= 0; i--) {
            AiChatMessageEntity message = rows.get(i);
            if (message.getContent() == null || message.getContent().isBlank()) {
                continue;
            }
            String role = "assistant".equals(message.getRole()) ? "assistant" : "user";
            entries.add(new MemoryEntry(role, message.getContent()));
        }
        if (!entries.isEmpty()) {
            log.debug("📜 持久化历史回退读取: session={} 取到 {} 条", sessionId, entries.size());
        }
        return entries;
    }
}