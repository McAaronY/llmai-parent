package com.yangyun.app.module.oa.leave;

import lombok.Builder;
import lombok.Data;

/**
 * 请假通知内容。
 *
 * <p>字段刻意保持扁平，方便后续接入邮件（取 title/content 做正文）、站内信（取 receiverId/title/content） 或即时消息（拼一句话）等不同渠道。
 */
@Data
@Builder
public class LeaveNotification {

  /** 接收人用户 ID（申请人）。 */
  private Long receiverId;

  /** 关联的请假申请 ID。 */
  private Long leaveRequestId;

  /** 通知标题，如「请假申请已自动取消」。 */
  private String title;

  /** 通知正文，含具体原因。 */
  private String content;

  /** 通知场景编码，便于后续按渠道分流。 */
  private Scene scene;

  /** 通知场景。 */
  public enum Scene {
    /** 无审批人，申请被自动取消。 */
    NO_APPROVER_CANCELLED,
    /** 审批通过。 */
    APPROVED,
    /** 审批驳回。 */
    REJECTED
  }
}
