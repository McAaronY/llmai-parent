package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.util.Date;

/** 生产计划数据传输对象。 */
public class ProductionPlanDtos {

    /** 计划状态合法值：draft/approved/in_progress/completed/cancelled。 */
    private static final String STATUS_PATTERN =
            "draft|approved|in_progress|completed|cancelled";

    @Data
    public static class CreateProductionPlanRequest {
        @NotBlank(message = "计划编号不能为空")
        private String planCode;

        @NotBlank(message = "产品ID不能为空")
        private String productId;

        @NotBlank(message = "产品名称不能为空")
        private String productName;

        @NotNull(message = "计划开始日期不能为空")
        private Date startDate;

        @NotNull(message = "计划结束日期不能为空")
        private Date endDate;

        @NotNull(message = "计划产量不能为空")
        @Min(value = 0, message = "计划产量不能为负数")
        private Integer plannedQuantity;

        private String remark;

        @NotNull(message = "计划员ID不能为空")
        private Long plannerId;
    }

    @Data
    public static class UpdateProductionPlanRequest {
        private String planCode;
        private String productId;
        private String productName;
        private Date startDate;
        private Date endDate;

        @Min(value = 0, message = "计划产量不能为负数")
        private Integer plannedQuantity;

        @Pattern(regexp = STATUS_PATTERN,
                message = "计划状态不合法，仅支持 draft/approved/in_progress/completed/cancelled")
        private String status;
        private String remark;
    }

    @Data
    public static class ProductionPlanResponse {
        private Long id;
        private String planCode;
        private String productId;
        private String productName;
        private Date startDate;
        private Date endDate;
        private Integer plannedQuantity;
        private Integer actualQuantity;
        private String status;
        private Long plannerId;
        private Long approverId;
        private String remark;
        private Date createdAt;
        private Date updatedAt;
    }
}
