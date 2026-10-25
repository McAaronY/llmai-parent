package com.yangyun.llmai.ai.team;

import java.util.List;

/**
 * 消息总线接口
 * <p>
 * 对应 learn-claude-code s13: Agent Teams
 * 支持广播、单播、收件箱轮询
 */
public interface MessageBus {

    /**
     * 广播消息给所有队友
     */
    void broadcast(String from, String content);

    /**
     * 发送消息给指定队友
     */
    void send(String from, String to, String content);

    /**
     * 队友轮询收件箱
     *
     * @param teammateName 队友名
     * @return 未读消息列表，按时间顺序
     */
    List<Message> pollInbox(String teammateName);

    /**
     * 标记消息已读
     */
    void markRead(String teammateName, long messageId);

    /**
     * 消息记录
     */
    record Message(
            long id,
            String from,
            String content,
            long timestamp
    ) {}
}