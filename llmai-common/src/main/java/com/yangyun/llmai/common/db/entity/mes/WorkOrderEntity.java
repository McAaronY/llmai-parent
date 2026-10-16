package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 制造执行系统 - 工单表 mes_work_orders。 */
@Data
@TableName("mes_work_orders")
public class WorkOrderEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 工单编号。 */
    private String workOrderCode;

    /** 关联的生产计划ID。 */
    private Long planId;

    /** 产品ID。 */
    private String productId;

    /** 产品名称。 */
    private String productName;

    /** 工序ID或工序名称。 */
    private String processId;

    /** 工序名称。 */
    private String processName;

    /** 计划开始时间。 */
    private Date plannedStartTime;

    /** 计划结束时间。 */
    private Date plannedEndTime;

    /** 实际开始时间。 */
    private Date actualStartTime;

    /** 实际结束时间。 */
    private Date actualEndTime;

    /** 计划产量。 */
    private Integer plannedQuantity;

    /** 实际产量。 */
    private Integer actualQuantity;

    /** 不良品数量。 */
    private Integer defectQuantity;

    /** 工单状态：pending(待排程)、released(已下达)、in_progress(进行中)、paused(暂停)、completed(已完成)、cancelled(已取消)。 */
    private String status;

    /** 分配的工作中心或生产线。 */
    private String workCenter;

    /** 负责人ID（操作员或班组长）。 */
    private Long assigneeId;

    /** 备注。 */
    private String remark;

    private Date createdAt;

    private Date updatedAt;
}