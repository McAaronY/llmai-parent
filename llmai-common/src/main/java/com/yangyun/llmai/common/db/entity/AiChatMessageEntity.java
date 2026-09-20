package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * AI 大模型消息表 ai_chat_message：一条记录 = 会话里的一条消息（用户提问或助手回答）。
 *
 * <p>只给登录用户落库（需求：未登录不保存）。</p>
 *
 * <p><b>模型名两列的区别</b>：</p>
 * <ul>
 *   <li>{@code modelName}：给用户看的名字，恒为「YYL 模型」——需求：不能把真实模型名告诉用户；</li>
 *   <li>{@code modelReal}：本轮实际命中的真实模型，仅供运维/成本核算，任何面向用户的接口都不返回它。</li>
 * </ul>
 */
@Data
@TableName("ai_chat_message")
public class AiChatMessageEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属会话（ai_chat_session.session_id）。 */
    private String sessionId;

    /** 归属用户（关联 users.id），冗余一份便于按用户直查。 */
    private Long userId;

    /** user = 用户提问；assistant = 模型回答。 */
    private String role;

    /** 消息正文。用户带文件时只存「用户输入 + 文件名」，不存服务器本地绝对路径。 */
    private String content;

    /** 附件文件名（逗号分隔，无附件为 null）。 */
    private String attachments;

    /** 本轮实际处理请求的 Agent 名（意图识别结果）。 */
    private String agentName;

    /** 对外展示的模型名，恒为「YYL 模型」。 */
    private String modelName;

    /** 真实命中的模型名（内部字段，不对用户暴露）。 */
    private String modelReal;

    /** 本条消息（assistant 才有）对应的输入 token。 */
    private Integer promptTokens;

    /** 本条消息（assistant 才有）对应的输出 token。 */
    private Integer completionTokens;

    /** 该轮是否因前端工具（FRONTEND tool）暂停，等待回喂：1 = 是，0 = 否。 */
    private Integer paused;

    private Date createdAt;
}
