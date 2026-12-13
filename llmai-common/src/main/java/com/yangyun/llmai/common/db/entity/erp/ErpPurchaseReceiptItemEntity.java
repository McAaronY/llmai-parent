package com.yangyun.llmai.common.db.entity.erp;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * ERP - 采购入库单明细 erp_purchase_receipt_item。
 *
 * <p>{@link #batchNo} 是追溯的起点：物料 trace_type=BATCH 时必须填， 否则日后无法回答「这批料来自哪次采购」。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("erp_purchase_receipt_item")
public class ErpPurchaseReceiptItemEntity extends ErpBaseEntity {

  /** 所属入库单。 */
  private Long receiptId;

  /** 物料ID。 */
  private Long itemId;

  /** 入库数量（基本单位）。 */
  private BigDecimal qty;

  /** 计量单位，冗余自物料主数据。 */
  private String unit;

  /** 单价。 */
  private BigDecimal unitPrice;

  /** 金额 = 数量 × 单价。 */
  private BigDecimal amount;

  /** 批次号，追溯用。 */
  private String batchNo;

  /** 生产日期。 */
  private Date produceDate;

  /** 过期日期。 */
  private Date expireDate;
}
