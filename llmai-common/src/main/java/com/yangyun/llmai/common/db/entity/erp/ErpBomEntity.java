package com.yangyun.llmai.common.db.entity.erp;

import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * ERP - BOM 主数据 erp_bom。
 *
 * <p>描述「某个产品的配方」，一个产品可以有多个版本，工单下达时锁定版本。
 *
 * <p>status 与 erp_item 的状态语义不同，这里多一个 DRAFT： BOM 需要「先编辑后生效」的过程，草稿不参与用料计算。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("erp_bom")
public class ErpBomEntity extends ErpBaseEntity {

  /** 本 BOM 描述的产品ID（成品或半成品）。 */
  private Long itemId;

  /** BOM 版本号，工单下达时锁定。 */
  private String bomVersion;

  /** 基准产量，通常为 1，表示明细里的用量是「1 个产品」的用量。 */
  private java.math.BigDecimal baseQty;

  /** 状态：DRAFT 草稿 / ACTIVE 生效 / OBSOLETE 作废。 */
  private String status;

  /** 生效日期，为空表示立即生效。 */
  private Date effectiveDate;

  /** 失效日期，为空表示长期有效。 */
  private Date expireDate;
}
