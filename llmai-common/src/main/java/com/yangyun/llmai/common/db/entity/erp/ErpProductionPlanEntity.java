package com.yangyun.llmai.common.db.entity.erp;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * ERP - 生产计划 erp_production_plan。
 *
 * <p>这是「要生产什么、生产多少、什么时候生产」的上游单据， 下发后生成 MES 工单（source_type=MASTER_PLAN、source_no=计划单号）。
 *
 * <p>{@link #dispatched} 标记是否已下发工单， 用于防止重复下发；{@link #mesOrderId} 记录生成的工单ID，便于反向追溯。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("erp_production_plan")
public class ErpProductionPlanEntity extends ErpBaseEntity {

  /** 计划单号，系统自动生成，下发时作为 MES 工单的 source_no。 */
  private String planNo;

  /** 产出物料ID。 */
  private Long itemId;

  /** 计划数量。 */
  private BigDecimal planQty;

  /** 计划开始时间。 */
  private Date planStartDate;

  /** 计划结束时间。 */
  private Date planEndDate;

  /** 优先级，数值越大越优先。 */
  private Integer priority;

  /** 状态：DRAFT 草稿 / DISPATCHED 已下发 / CANCELLED 已作废。 */
  private String status;

  /** 是否已下发 MES 工单：0 否 1 是。 */
  private Integer dispatched;

  /** 下发后生成的 MES 工单ID。 */
  private Long mesOrderId;
}
