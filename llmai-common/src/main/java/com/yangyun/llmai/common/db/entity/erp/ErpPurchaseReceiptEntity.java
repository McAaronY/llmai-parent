package com.yangyun.llmai.common.db.entity.erp;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * ERP - 采购入库单 erp_purchase_receipt。
 *
 * <p>这是「ERP 的凭证」，记录向谁买了什么； 而 mes_stock 是「MES 的台账」，记录仓库现在有多少。两者不合并： 凭证要留痕可追溯，台账要实时准确。
 *
 * <p>{@link #mesInboundDone} 标记是否已写入 MES 库存， 用于确认失败后重试而不重复入库。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("erp_purchase_receipt")
public class ErpPurchaseReceiptEntity extends ErpBaseEntity {

  /** 入库单号，系统自动生成。 */
  private String receiptNo;

  /** 供应商ID。 */
  private Long supplierId;

  /** 入库日期。 */
  private Date receiptDate;

  /** 入库到哪个库位，为空表示入库时由操作人指定。 */
  private Long warehouseId;

  /** 状态：DRAFT 草稿 / CONFIRMED 已入库 / CANCELLED 已作废。 */
  private String status;

  /** 入库总数量，由明细汇总。 */
  private BigDecimal totalQty;

  /** 物料种类数。 */
  private Integer itemKinds;

  /** 入库总金额。 */
  private BigDecimal totalAmount;

  /** 是否已同步 MES 库存：0 未同步 1 已同步。 */
  private Integer mesInboundDone;
}
