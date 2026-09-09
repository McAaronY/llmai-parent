package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** Telegram 用户绑定表 t_users（bot 的粉丝）。 */
@Data
@TableName("t_users")
public class TUserEntity {

    /** Telegram 用户 ID（upsert 冲突键） */
    @TableId
    private Long userId;

    private String username;

    private Long chatId;

    /** 所属 bot token（AES 加密后的密文 hex） */
    private String token;

    private Date firstMessage;
}
