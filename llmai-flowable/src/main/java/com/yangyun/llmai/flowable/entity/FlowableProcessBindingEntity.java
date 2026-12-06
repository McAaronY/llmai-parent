package com.yangyun.llmai.flowable.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 流程业务绑定：流程级配置，说明某条流程对应哪种业务、单据 ID 从哪取。
 *
 * <p>存在的意义：流程由前端可视化新建，代码无法预知流程属于哪个业务，也无法预知单据 ID 存在哪个流程变量；把这两点存库，运行时按配置找到业务并定位单据。
 *
 * <p>与 {@link FlowableNodeConfigEntity} 的分工：本实体是流程级（一条流程一条记录），
 * 节点配置是节点级（一条流程多个节点）。办理人/审批结果等变量名属于节点级，不在此。
 */
@Data
@TableName("flowable_process_bindings")
public class FlowableProcessBindingEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 流程定义 key（BPMN process id）。 */
  private String processDefinitionKey;

  /** 业务类型编码，对应业务处理器注册键，如 oa_leave。 */
  private String businessType;

  /** 业务单据 ID 所在的流程变量名；为空则用流程实例 businessKey。 */
  private String businessIdVariable;

  /** 状态：1 启用 0 停用。 */
  private Integer status;

  private String remark;

  private Date createdAt;

  private Date updatedAt;
}
