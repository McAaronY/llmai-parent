package com.yangyun.llmai.oa.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.util.Date;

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
        private Long approverId;
        private Date approveTime;
        private String approvalComment;
        private Date createdAt;
        private Date updatedAt;
    }
}
