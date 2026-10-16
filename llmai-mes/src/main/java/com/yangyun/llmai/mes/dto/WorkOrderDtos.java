package com.yangyun.llmai.mes.dto;

import lombok.Data;

import java.util.Date;

/** 工单数据传输对象。 */
public class WorkOrderDtos {

    @Data
    public static class CreateWorkOrderRequest {
        private String workOrderCode;
        private Long planId; // 关联的生产计划ID
        private String productId;
        private String productName;
        private String processId;
        private String processName;
        private Date plannedStartTime;
        private Date plannedEndTime;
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
        private Integer plannedQuantity;
        private Integer actualQuantity;
        private Integer defectQuantity;
        private String status; // pending, released, in_progress, paused, completed, cancelled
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
