package com.yangyun.llmai.flowable.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yangyun.llmai.flowable.entity.FlowableProcessBindingEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 流程业务绑定表 Mapper。 */
@Mapper
public interface FlowableProcessBindingMapper extends BaseMapper<FlowableProcessBindingEntity> {

  /** 按流程定义 key 查启用中的绑定。 */
  @Select(
      "SELECT id, process_definition_key, business_type, business_id_variable, status, remark,"
          + " created_at, updated_at FROM flowable_process_bindings"
          + " WHERE process_definition_key = #{processDefinitionKey} AND status = 1")
  FlowableProcessBindingEntity selectEnabledByKey(
      @Param("processDefinitionKey") String processDefinitionKey);
}
