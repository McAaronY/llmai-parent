package com.yangyun.app.module.chat;

import com.yangyun.llmai.ai.memory.MemoryEntry;
import com.yangyun.llmai.common.db.entity.AiChatMessageEntity;
import com.yangyun.llmai.common.db.mapper.AiChatMessageMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 持久化历史回退读取的单元测试：语义记忆没了，也要能从 MySQL 把会话流水捞回来接上上下文。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("会话历史 DB 回退：语义记忆丢了也能从 ai_chat_message 续上")
class DbChatHistorySourceTest {

    @Mock
    private AiChatMessageMapper messageMapper;

    @Test
    @DisplayName("倒序取回的记录反转为时间正序，且只会保留 user/assistant 两种角色")
    void recentHistoryReversedAndNormalized() {
        when(messageMapper.selectList(any()))
                .thenReturn(List.of(message(3L, "assistant", "助手回答3"),
                        message(2L, "user", "用户问题2"),
                        message(1L, "assistant", "助手回答1")));

        List<MemoryEntry> entries = new DbChatHistorySource(messageMapper).recentHistory("s-1", 10);

        assertThat(entries).extracting(MemoryEntry::content)
                .containsExactly("助手回答1", "用户问题2", "助手回答3");
        assertThat(entries).extracting(MemoryEntry::role)
                .containsExactly("assistant", "user", "assistant");
    }

    @Test
    @DisplayName("空内容跳过；没有记录/sessionId 为空时返回空列表")
    void skipsBlankContentAndEmptySession() {
        when(messageMapper.selectList(any()))
                .thenReturn(List.of(message(2L, "assistant", "有内容"),
                        message(1L, "user", "   ")));

        DbChatHistorySource source = new DbChatHistorySource(messageMapper);
        assertThat(source.recentHistory("s-2", 10)).hasSize(1);
        assertThat(source.recentHistory("", 10)).isEmpty();
        assertThat(source.recentHistory(null, 10)).isEmpty();
    }

    private static AiChatMessageEntity message(Long id, String role, String content) {
        AiChatMessageEntity message = new AiChatMessageEntity();
        message.setId(id);
        message.setSessionId("s");
        message.setRole(role);
        message.setContent(content);
        message.setCreatedAt(new Date());
        return message;
    }
}