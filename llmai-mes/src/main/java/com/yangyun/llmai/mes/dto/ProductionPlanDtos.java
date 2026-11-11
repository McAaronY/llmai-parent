package com.yangyun.llmai.mes.dto;

import lombok.Data;

import java.util.Date;

/** 生产计划数据传输对象。 */
public class ProductionPlanDtos {

    @Data
    public static class CreateProductionPlanRequest {
        private String planCode;
        private String productId;
        private String productName;
        private Date startDate;
        private Date endDate;
        private Integer plannedQuantity;
        private String remark;
    }

    @Data
    public static class UpdateProductionPlanRequest {
        private String planCode;
        private String productId;
        private String productName;
        private Date startDate;
        private Date endDate;
        private Integer plannedQuantity;
        private String status; // draft, approved, in_progress, completed, cancelled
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
