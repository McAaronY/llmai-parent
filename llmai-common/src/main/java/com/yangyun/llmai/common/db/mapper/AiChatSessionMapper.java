package com.yangyun.llmai.common.db.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.common.db.entity.AiChatSessionEntity;
import org.apache.ibatis.annotations.Mapper;

/** AI 会话表 ai_chat_session 的 Mapper（用户与大模型会话的绑定关系）。 */
@Mapper
public interface AiChatSessionMapper extends BaseMapper<AiChatSessionEntity> {
}
