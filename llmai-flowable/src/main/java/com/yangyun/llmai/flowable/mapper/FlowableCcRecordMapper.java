package com.yangyun.llmai.flowable.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.flowable.entity.FlowableCcRecordEntity;
import org.apache.ibatis.annotations.Mapper;

/** 流程知会/抄送记录表 Mapper（查询条件均由 LambdaQueryWrapper 构造，无自定义 SQL）。 */
@Mapper
public interface FlowableCcRecordMapper extends BaseMapper<FlowableCcRecordEntity> {}
