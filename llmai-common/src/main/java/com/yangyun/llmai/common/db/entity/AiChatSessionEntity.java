package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * AI 大模型会话表 ai_chat_session：一条记录 = 用户的一个对话会话。
 *
 * <p>需求背景：以前大模型会话只存在于 Redis（工具暂停态）与进程内记忆里，
 * 既没有和登录用户绑定，也没有落库，重启即丢、无法回看历史。</p>
 *
 * <p>{@code sessionId} 复用对话链路里的「语义记忆会话 ID」（{@code /ai/chat} 响应中的
 * {@code memory_session_id}），前端只要一直带上它，同一个会话的多轮问答就会累积在这一行上。</p>
 */
@Data
@TableName("ai_chat_session")
public class AiChatSessionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 会话 ID（语义记忆 sessionId，UUID 字符串），唯一索引。 */
    private String sessionId;

    /** 归属用户（关联 users.id）。未登录用户不会写这张表。 */
    private Long userId;

    /** 归属用户名（冗余存储，方便后台排查，不参与查询）。 */
    private String username;

    /** 会话标题：默认取首条用户提问的前若干字，可被前端重命名。 */
    private String title;

    /** 消息条数（user + assistant 各自计一条）。 */
    private Integer messageCount;

    /** 累计输入 token。 */
    private Integer promptTokens;

    /** 累计输出 token。 */
    private Integer completionTokens;

    private Date createdAt;

    private Date updatedAt;
}
