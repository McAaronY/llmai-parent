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

    /** 工单维度质量检验汇总。 */
    @Data
    public static class QualitySummaryResponse {
        private Long workOrderId;
        /** 检验总数。 */
        private Integer totalInspectionQuantity;
        /** 合格总数。 */
        private Integer totalQualifiedQuantity;
        /** 不合格总数。 */
        private Integer totalUnqualifiedQuantity;
        /** 合格率，取值范围 0.0~1.0；无检验记录时为 0.0。 */
        private Double qualifiedRate;
        /** 结论为 pass 的记录数。 */
        private Integer passCount;
        /** 结论为 fail 的记录数。 */
        private Integer failCount;
        /** 结论为 rework 的记录数。 */
        private Integer reworkCount;
        /** 记录总条数。 */
        private Integer totalInspections;
    }
}
