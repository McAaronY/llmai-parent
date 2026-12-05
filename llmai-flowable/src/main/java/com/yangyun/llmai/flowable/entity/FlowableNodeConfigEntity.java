package com.yangyun.llmai.flowable.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 流程节点配置表 flowable_node_configs。
 *
 * <p>记录每个流程定义下节点的运行时配置：绑定角色/用户、节点开始与结果事件开关、退回目标节点。 配置保存在数据库而非 BPMN XML 中，前端修改配置无需重新部署流程。
 */
@Data
@TableName("flowable_node_configs")
public class FlowableNodeConfigEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 流程定义标识：processDefinitionKey:activityId，唯一。 */
  private String processDefinitionKey;

  /** BPMN 节点（活动）ID。 */
  private String activityId;

  /** 节点名称快照（便于前端展示，部署新定义后重新回填）。 */
  private String activityName;

  /** 绑定角色编码，逗号分隔（对应 RBAC 角色编码）。 */
  private String roles;

  /** 绑定用户标识（用户ID字符串），逗号分隔；与角色任一匹配即可处理任务。 */
  private String users;

  /** 是否记录节点开始事件：1 是 0 否。 */
  private Integer eventStart;

  /** 是否记录节点结果事件（完成/取消）：1 是 0 否。 */
  private Integer eventResult;

  /** 审批被拒（退回）时流程跳转的目标节点 activityId；为空则走 BPMN 条件分支。 */
  private String rejectTarget;

  /** 会签类型：none 非会签 / parallel 并行会签 / sequential 串行会签。 */
  private String multiInstanceType;

  /** 会签人用户 ID，逗号分隔；为空时回落到原有 roles/users 候选配置。 */
  private String multiInstanceAssignees;

  /** 会签完成条件：all 全部通过 / any 任一通过 / ratio 按比例通过。 */
  private String multiInstanceCompletion;

  /** 会签通过比例（%，1~100），仅 completion=ratio 生效。 */
  private Integer multiInstanceRatio;

  /** 会签人循环变量名（BPMN 多实例 elementVariable，默认 assignee）。 */
  private String multiInstanceVariable;

  private Date createdAt;

  private Date updatedAt;
}
