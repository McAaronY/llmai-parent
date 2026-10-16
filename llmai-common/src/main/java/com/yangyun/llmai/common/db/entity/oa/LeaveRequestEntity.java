package com.yangyun.llmai.common.db.entity.oa;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 办公自动化 - 请假申请表 oa_leave_requests。 */
@Data
@TableName("oa_leave_requests")
public class LeaveRequestEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 申请人ID（关联 users.id）。 */
    private Long applicantId;

    /** 请假类型：sick(病假)、personal(事假)、vacation(年假)、other(其他)。 */
    private String leaveType;

    /** 请假开始时间。 */
    private Date startTime;

    /** 请假结束时间。 */
    private Date endTime;

    /** 请假天数（可以是小数，如0.5表示半天）。 */
    private Double days;

    /** 请假原因。 */
    private String reason;

    /** 状态：pending(待审批)、approved(已批准)、rejected(已拒绝)、cancelled(已撤销)。 */
    private String status;

    /** 审批人ID（关联 users.id）。 */
    private Long approverId;

    /** 审批时间。 */
    private Date approveTime;

    /** 审批意见。 */
    private String approvalComment;

    private Date createdAt;

    private Date updatedAt;
}