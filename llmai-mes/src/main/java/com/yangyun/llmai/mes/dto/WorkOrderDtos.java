package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.util.Date;

/** 工单数据传输对象。 */
public class WorkOrderDtos {

    /** 工单状态合法值：pending/released/in_progress/paused/completed/cancelled。 */
    private static final String STATUS_PATTERN =
            "pending|released|in_progress|paused|completed|cancelled";

    @Data
    public static class CreateWorkOrderRequest {
        @NotBlank(message = "工单编号不能为空")
        private String workOrderCode;

        @NotNull(message = "生产计划ID不能为空")
        private Long planId;

        @NotBlank(message = "产品ID不能为空")
        private String productId;

        @NotBlank(message = "产品名称不能为空")
        private String productName;

        @NotBlank(message = "工序ID不能为空")
        private String processId;

        @NotBlank(message = "工序名称不能为空")
        private String processName;

        @NotNull(message = "计划开始时间不能为空")
        private Date plannedStartTime;

        @NotNull(message = "计划结束时间不能为空")
        private Date plannedEndTime;

        @NotNull(message = "计划数量不能为空")
        @Min(value = 0, message = "计划数量不能为负数")
        private Integer plannedQuantity;

        private String workCenter;
        private Long assigneeId;
        private String remark;
    }

    @Data
    public static class UpdateWorkOrderRequest {
        private String workOrderCode;
        private Long planId;
        private String productId;
        private String productName;
        private String processId;
        private String processName;
        private Date plannedStartTime;
        private Date plannedEndTime;
        private Date actualStartTime;
        private Date actualEndTime;

        @Min(value = 0, message = "计划数量不能为负数")
        private Integer plannedQuantity;

        @Min(value = 0, message = "实际数量不能为负数")
        private Integer actualQuantity;

        @Min(value = 0, message = "不良品数量不能为负数")
        private Integer defectQuantity;

        @Pattern(regexp = STATUS_PATTERN,
                message = "工单状态不合法，仅支持 pending/released/in_progress/paused/completed/cancelled")
        private String status;
        private String workCenter;
        private Long assigneeId;
        private String remark;
    }

    @Data
    public static class WorkOrderResponse {
        private Long id;
        private String workOrderCode;
        private Long planId;
        private String productId;
        private String productName;
        private String processId;
        private String processName;
        private Date plannedStartTime;
        private Date plannedEndTime;
        private Date actualStartTime;
        private Date actualEndTime;
        private Integer plannedQuantity;
        private Integer actualQuantity;
        private Integer defectQuantity;
        private String status;
        private String workCenter;
        private Long assigneeId;
        private String remark;
        private Date createdAt;
        private Date updatedAt;
    }
}
