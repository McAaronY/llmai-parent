package com.yangyun.llmai.flowable.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 流程节点配置表 flowable_node_configs。
 *
 * <p>记录每个流程定义下节点的运行时配置：绑定角色/用户、节点开始与结果事件开关、退回目标节点、 动态办理人与审批结果/审批人变量名。配置保存在数据库而非 BPMN XML
 * 中，前端修改配置无需重新部署流程。
 *
 * <p>可空字段标注 {@code updateStrategy = ALWAYS}：MyBatis-Plus 默认更新时跳过 null 字段，
 * 导致前端「清空绑定角色/用户」保存后旧值残留，故显式声明 null 也要写入库。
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
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String roles;

  /** 绑定用户标识（用户ID字符串），逗号分隔；与角色任一匹配即可处理任务。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String users;

  /** 是否记录节点开始事件：1 是 0 否。 */
  private Integer eventStart;

  /** 是否记录节点结果事件（完成/取消）：1 是 0 否。 */
  private Integer eventResult;

  /** 审批被拒（退回）时流程跳转的目标节点 activityId；为空则走 BPMN 条件分支。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String rejectTarget;

  /** 会签类型：none 非会签 / parallel 并行会签 / sequential 串行会签。 */
  private String multiInstanceType;

  /** 会签人用户 ID，逗号分隔；为空时回落到原有 roles/users 候选配置。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String multiInstanceAssignees;

  /** 会签完成条件：all 全部通过 / any 任一通过 / ratio 按比例通过。 */
  private String multiInstanceCompletion;

  /** 会签通过比例（%，1~100），仅 completion=ratio 生效。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private Integer multiInstanceRatio;

  /** 会签人循环变量名（BPMN 多实例 elementVariable，默认 assignee）。 */
  private String multiInstanceVariable;

  /** 办理人取自哪个流程变量：任务创建时无办理人则把该变量值设为 assignee；为空不自动指派。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String assigneeVariable;

  /** 审批结果变量名，审批动作写入该变量；为空默认 approved。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String resultVariable;

  /** 审批人变量名，审批动作写入该变量；为空默认 approvedBy。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String approverVariable;

  /** 审批人范围-部门ID，逗号分隔；该部门内所有人可审。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String candidateDepartments;

  /** 审批人范围-角色编码，逗号分隔；该角色所有人可审。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String candidateRoles;

  /** 审批人范围-用户ID，逗号分隔；仅指定用户可审。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String candidateUsers;

  /** 会签人范围-部门ID，逗号分隔。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String countersignDepartments;

  /** 会签人范围-角色编码，逗号分隔。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String countersignRoles;

  /** 会签人范围-用户ID，逗号分隔。 */
  @TableField(updateStrategy = FieldStrategy.ALWAYS)
  private String countersignUsers;

  private Date createdAt;

  private Date updatedAt;
}
