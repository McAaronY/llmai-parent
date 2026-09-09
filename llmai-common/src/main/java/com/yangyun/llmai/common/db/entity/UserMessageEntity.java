package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** Telegram 消息流水表 user_message。token 为 AES 密文 hex。 */
@Data
@TableName("user_message")
public class UserMessageEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String token;

    private Long userId;

    private Long messageId;

    private Long videoId;

    private String fileName;

    /** text | photo | video | file | voice | callback | announcement */
    private String messageType;

    private String content;

    private Date createdAt;
}
