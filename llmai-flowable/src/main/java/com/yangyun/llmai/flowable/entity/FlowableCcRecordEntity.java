package com.yangyun.llmai.flowable.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/**
 * 流程知会/抄送记录表 flowable_cc_records。
 *
 * <p>一条记录代表「某流程实例的某次抄送被某接收人收到」。抄送不产生待办任务，仅做信息触达： 接收人可在抄送列表查看、标记已读。发起抄送时 taskId 为空（发起即抄送），
 * 审批人在任务上抄送时记录 taskId 与 activityId。
 */
@Data
@TableName("flowable_cc_records")
public class FlowableCcRecordEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  /** 流程实例 ID。 */
  private String processInstanceId;

  /** 流程定义 Key（跨版本复用，便于按流程统计）。 */
  private String processDefinitionKey;

  /** 触发抄送的任务 ID；发起节点抄送时为空。 */
  private String taskId;

  /** 触发抄送的节点 ID；发起节点抄送时为空。 */
  private String activityId;

  /** 抄送发起人用户 ID。 */
  private String senderId;

  /** 抄送接收人用户 ID。 */
  private String receiverId;

  /** 抄送内容（说明/留言）。 */
  private String content;

  /** 阅读状态：1 已读 0 未读。 */
  private Integer readStatus;

  /** 阅读时间；未读为空。 */
  private Date readAt;

  private Date createdAt;

  private Date updatedAt;
}
