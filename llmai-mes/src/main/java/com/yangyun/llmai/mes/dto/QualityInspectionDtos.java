package com.yangyun.llmai.mes.dto;

import lombok.Data;

import java.util.Date;

/** 质量检验数据传输对象。 */
public class QualityInspectionDtos {

    @Data
    public static class CreateQualityInspectionRequest {
        private String inspectionBatchNo;
        private Long workOrderId;
        private String productId;
        private String inspectionItem;
        private String inspectionStandard;
        private Integer inspectionQuantity;
    }

    @Data
    public static class UpdateQualityInspectionRequest {
        private String inspectionBatchNo;
        private Long workOrderId;
        private String productId;
        private String inspectionItem;
        private String inspectionStandard;
        private Integer inspectionQuantity;
        private Integer qualifiedQuantity;
        private Integer unqualifiedQuantity;
        private String result; // pass, fail, rework
        private Long inspectorId;
        private Date inspectionDate;
        private String defectDescription;
        private String handlingAdvice;
    }

    @Data
    public static class QualityInspectionResponse {
        private Long id;
        private String inspectionBatchNo;
        private Long workOrderId;
        private String productId;
        private String inspectionItem;
        private String inspectionStandard;
        private Integer inspectionQuantity;
        private Integer qualifiedQuantity;
        private Integer unqualifiedQuantity;
        private String result;
        private Long inspectorId;
        private Date inspectionDate;
        private String defectDescription;
        private String handlingAdvice;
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
