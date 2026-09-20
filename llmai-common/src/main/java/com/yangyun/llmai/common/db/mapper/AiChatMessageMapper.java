package com.yangyun.llmai.common.db.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.common.db.entity.AiChatMessageEntity;
import org.apache.ibatis.annotations.Mapper;

/** AI 消息表 ai_chat_message 的 Mapper（会话历史流水）。 */
@Mapper
public interface AiChatMessageMapper extends BaseMapper<AiChatMessageEntity> {
}
