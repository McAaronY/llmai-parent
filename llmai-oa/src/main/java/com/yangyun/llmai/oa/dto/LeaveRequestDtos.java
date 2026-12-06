package com.yangyun.llmai.oa.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Date;
import lombok.Data;

/** 请假申请数据传输对象。 */
public class LeaveRequestDtos {

  /** 请假类型合法值：sick/personal/vacation/other。 */
  private static final String LEAVE_TYPE_PATTERN = "sick|personal|vacation|other";

  /** 请假状态合法值：pending/approved/rejected/cancelled。 */
  private static final String STATUS_PATTERN = "pending|approved|rejected|cancelled";

  @Data
  public static class CreateLeaveRequestRequest {
    @NotNull(message = "申请人ID不能为空")
    private Long applicantId;

    @NotBlank(message = "请假类型不能为空")
    @Pattern(regexp = LEAVE_TYPE_PATTERN, message = "请假类型不合法，仅支持 sick/personal/vacation/other")
    private String leaveType;

    @NotNull(message = "开始时间不能为空")
    private Date startTime;

    @NotNull(message = "结束时间不能为空")
    private Date endTime;

    @NotNull(message = "请假天数不能为空")
    @DecimalMin(value = "0.0", message = "请假天数不能为负数")
    private Double days;

    @NotBlank(message = "请假原因不能为空")
    private String reason;
  }

  @Data
  public static class UpdateLeaveRequestRequest {
    @Pattern(regexp = LEAVE_TYPE_PATTERN, message = "请假类型不合法，仅支持 sick/personal/vacation/other")
    private String leaveType;

    private Date startTime;
    private Date endTime;

    @DecimalMin(value = "0.0", message = "请假天数不能为负数")
    private Double days;

    private String reason;

    @Pattern(regexp = STATUS_PATTERN, message = "请假状态不合法，仅支持 pending/approved/rejected/cancelled")
    private String status;

    private String approvalComment;
  }

  @Data
  public static class LeaveRequestResponse {
    private Long id;
    private Long applicantId;
    private String leaveType;
    private Date startTime;
    private Date endTime;
    private Double days;
    private String reason;
    private String status;

    /** 关联的 Flowable 流程实例ID；未走流程时为 null。 */
    private String processInstanceId;

    private Long approverId;
    private Date approveTime;
    private String approvalComment;
    private Date createdAt;
    private Date updatedAt;
  }

  /** 发起请假审批流程请求。 */
  @Data
  public static class StartProcessRequest {
    /** 申请人用户 ID，必须与请假单的 applicant 一致。 */
    @NotNull(message = "申请人不能为空")
    private Long applicantId;
  }

  /** 发起请假审批流程结果。 */
  @Data
  public static class StartProcessResponse {
    /** 请假单 ID。 */
    private Long leaveRequestId;

    /** 流程实例 ID；申请被自动取消时为 null。 */
    private String processInstanceId;

    /** 发起后的单据状态。 */
    private String status;

    /** 说明（例如被自动取消的原因）。 */
    private String message;
  }

  /** 请假流程审批请求。 */
  @Data
  public static class ProcessApprovalRequest {
    /** 审批动作：approve 通过 / reject 驳回。 */
    @NotBlank(message = "审批动作不能为空")
    @Pattern(regexp = "approve|reject", message = "审批动作不合法，仅支持 approve/reject")
    private String action;

    /** 审批意见（可选）。 */
    @Size(max = 2000, message = "审批意见过长")
    private String comment;

    /** 操作人用户 ID。 */
    @NotNull(message = "操作人不能为空")
    private Long operatorId;
  }

  /** 请假流程状态。 */
  @Data
  public static class ProcessStatusResponse {
    /** 请假单 ID。 */
    private Long leaveRequestId;

    /** 单据状态。 */
    private String status;

    /** 流程实例 ID；未发起流程时为 null。 */
    private String processInstanceId;

    /** 流程是否已结束。 */
    private boolean processFinished;

    /** 当前活动节点 ID。 */
    private java.util.List<String> activeActivityIds;

    /** 当前活动节点名称。 */
    private java.util.List<String> activeActivityNames;
  }
}
