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

    @Data
    public static class PageResult<T> {
        private java.util.List<T> records;
        private long total;
        private long current;
        private long size;
        private long pages;

        public java.util.List<T> getRecords() {
            return records;
        }

        public long getTotal() {
            return total;
        }

        public long getCurrent() {
            return current;
        }

        public long getSize() {
            return size;
        }

        public long getPages() {
            return pages;
        }
    }
}
