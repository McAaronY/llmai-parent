package com.yangyun.llmai.ai.memory;

import java.util.List;

/**
 * 持久化会话历史（落数据库、跟进程生命周期无关）。
 *
 * <p>语义记忆最初只用「进程内 / Redis」存，应用重启或缓存过期后，之前聊过什么就丢了；
 * 而对话历史其实已经落在 MySQL（{@code ai_chat_message}）。这个接口让 llmai-agent 能
 * 在语义记忆拿不到历史时，回退去读 DB 里真正持久化的会话流水，保证「续聊不丢上下文」。</p>
 *
 * <p>实现放在 app 模块（那里才连得上数据库），agent 模块只声明接口、用空实现兜底。</p>
 */
public interface PersistentChatHistory {

    /**
     * 取某个会话最近的对话流水（按时间正序，role 为 user / assistant）。
     *
     * @param maxEntries 最多取多少条（实现方应设置硬上限，防拖库）
     */
    List<MemoryEntry> recentHistory(String sessionId, int maxEntries);
}