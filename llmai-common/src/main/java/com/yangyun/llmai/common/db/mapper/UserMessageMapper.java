package com.yangyun.llmai.common.db.mapper;

import org.apache.ibatis.annotations.Mapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.common.db.entity.UserMessageEntity;

@Mapper
public interface UserMessageMapper extends BaseMapper<UserMessageEntity> {
}
