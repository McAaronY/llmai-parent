package com.yangyun.llmai.flowable.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 流程节点事件记录表 flowable_node_events。
 *
 * <p>节点级事件的落地记录：开始事件（start）与结果事件（complete/cancel）。 {@code node_context} 为事件发生时刻的流程变量 JSON
 * 快照，即"事件返回的节点相关内容"。
 */
@Data
@TableName("flowable_node_events")
public class FlowableNodeEventEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 流程实例 ID。 */
  private String processInstanceId;

  /** 流程定义标识：processDefinitionKey:activityId。 */
  private String processDefinitionKey;

  /** BPMN 节点（活动）ID。 */
  private String activityId;

  /** 节点名称快照。 */
  private String activityName;

  /** 事件类型：start 开始 / complete 完成（结果）/ cancel 取消（结果）。 */
  private String eventType;

  /** 事件发生时刻的流程变量 JSON 快照（节点内容）。 */
  private String nodeContext;

  /** 事件发生时间。 */
  private Date occurredAt;

  private Date createdAt;
}
