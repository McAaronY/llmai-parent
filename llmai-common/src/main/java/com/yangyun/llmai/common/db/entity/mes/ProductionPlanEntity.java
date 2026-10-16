package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 制造执行系统 - 生产计划表 mes_production_plans。 */
@Data
@TableName("mes_production_plans")
public class ProductionPlanEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 计划编号。 */
    private String planCode;

    /** 产品ID或产品编号。 */
    private String productId;

    /** 产品名称。 */
    private String productName;

    /** 计划开始日期。 */
    private Date startDate;

    /** 计划结束日期。 */
    private Date endDate;

    /** 计划产量。 */
    private Integer plannedQuantity;

    /** 实际产量。 */
    private Integer actualQuantity;

    /** 计划状态：draft(草稿)、approved(已批准)、in_progress(进行中)、completed(已完成)、cancelled(已取消)。 */
    private String status;

    /** 制定人ID。 */
    private Long plannerId;

    /** 批准人ID。 */
    private Long approverId;

    /** 备注。 */
    private String remark;

    private Date createdAt;

    private Date updatedAt;
}