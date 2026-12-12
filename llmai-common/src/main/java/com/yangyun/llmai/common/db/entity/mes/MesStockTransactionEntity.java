package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 库存流水表 mes_stock_transaction。
 *
 * <p>所有增减的唯一依据；出库记负数。禁止物理删除。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_stock_transaction")
public class MesStockTransactionEntity extends MesBaseEntity {

  /** 流水号，唯一。 */
  private String transNo;

  /** 类型：IN(入库)、PICK(领料)、BACKFLUSH(倒冲)、RETURN(退料)、TRANSFER(调拨)、COUNT_ADJUST(盘点调整)、SCRAP(报废)。 */
  private String transType;

  private Long itemId;

  /** 批次号。 */
  private String batchNo;

  /** 序列号，批次追溯时为空。 */
  private String sn;

  /** 发生数量，出库记负数。 */
  private BigDecimal qty;

  /** 出库库位。 */
  private Long fromLocationId;

  /** 入库库位。 */
  private Long toLocationId;

  /** 业务来源工单ID，追溯时据此反查哪道工序消耗了这批料。 */
  private Long refOrderId;

  /** 业务来源工序计划ID。 */
  private Long refOperationPlanId;

  /** 业务来源报工记录ID。 */
  private Long refReportId;

  /** 发生时间，日报与 OEE 汇总依赖它。 */
  private Date transTime;
}
