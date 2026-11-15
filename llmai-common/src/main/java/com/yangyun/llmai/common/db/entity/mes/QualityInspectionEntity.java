package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.Date;

/** 制造执行系统 - 质量检验记录表 mes_quality_inspections。 */
@Data
@TableName("mes_quality_inspections")
public class QualityInspectionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 检验批号。 */
    private String inspectionBatchNo;

    /** 关联的工单ID。 */
    private Long workOrderId;

    /** 产品ID。 */
    private String productId;

    /** 检验项目或检验类型。 */
    private String inspectionItem;

    /** 检验标准或规范。 */
    private String inspectionStandard;

    /** 检验数量。 */
    private Integer inspectionQuantity;

    /** 合格数量。 */
    private Integer qualifiedQuantity;

    /** 不合格数量。 */
    private Integer unqualifiedQuantity;

    /** 检验结果：pass(合格)、fail(不合格)、rework(需返修)。 */
    private String result;

    /** 检验人ID。 */
    @NotNull(message = "质量员ID不能为空")
    private Long inspectorId;

    /** 检验日期。 */
    private Date inspectionDate;

    /** 不良描述（当结果为fail或rework时填写）。 */
    private String defectDescription;

    /** 处理建议。 */
    private String handlingAdvice;

    private Date createdAt;

    private Date updatedAt;
}