package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.util.Date;

/** 质量检验数据传输对象。 */
public class QualityInspectionDtos {

    /** 检验结果合法值：pending/pass/fail/rework。 */
    private static final String RESULT_PATTERN = "pending|pass|fail|rework";

    @Data
    public static class CreateQualityInspectionRequest {
        @NotBlank(message = "检验批次号不能为空")
        private String inspectionBatchNo;

        @NotNull(message = "工单ID不能为空")
        private Long workOrderId;

        @NotBlank(message = "产品ID不能为空")
        private String productId;

        @NotBlank(message = "检验项目不能为空")
        private String inspectionItem;

        @NotBlank(message = "检验标准不能为空")
        private String inspectionStandard;

        @NotNull(message = "检验数量不能为空")
        @Min(value = 0, message = "检验数量不能为负数")
        private Integer inspectionQuantity;

        @NotNull(message = "质检员不能为空")
        private Long inspectorId;
    }

    @Data
    public static class UpdateQualityInspectionRequest {
        private String inspectionBatchNo;
        private Long workOrderId;
        private String productId;
        private String inspectionItem;
        private String inspectionStandard;

        @Min(value = 0, message = "检验数量不能为负数")
        private Integer inspectionQuantity;

        @Min(value = 0, message = "合格数量不能为负数")
        private Integer qualifiedQuantity;

        @Min(value = 0, message = "不合格数量不能为负数")
        private Integer unqualifiedQuantity;

        @Pattern(regexp = RESULT_PATTERN,
                message = "检验结果不合法，仅支持 pending/pass/fail/rework")
        private String result;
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
