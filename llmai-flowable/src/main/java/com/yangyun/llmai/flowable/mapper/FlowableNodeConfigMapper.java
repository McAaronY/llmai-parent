package com.yangyun.llmai.flowable.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 流程节点配置表 Mapper。 */
@Mapper
public interface FlowableNodeConfigMapper extends BaseMapper<FlowableNodeConfigEntity> {

  /** 按流程定义标识 + 节点 ID 查配置（nodeKey = processDefinitionKey:activityId）。 */
  @Select(
      "SELECT * FROM flowable_node_configs "
          + "WHERE process_definition_key = #{processDefinitionKey} AND activity_id = #{activityId}")
  FlowableNodeConfigEntity selectByNodeKey(
      @Param("processDefinitionKey") String processDefinitionKey,
      @Param("activityId") String activityId);
}
