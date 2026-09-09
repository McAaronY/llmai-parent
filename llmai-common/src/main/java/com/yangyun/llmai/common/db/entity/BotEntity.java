package com.yangyun.llmai.common.db.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** Bot 注册表 bots。token 存的是 AES 加密后的密文 hex。 */
@Data
@TableName("bots")
public class BotEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** AES 密文 hex */
    private String token;

    /** 1 启用 / 0 停用 */
    private Integer active;
}
