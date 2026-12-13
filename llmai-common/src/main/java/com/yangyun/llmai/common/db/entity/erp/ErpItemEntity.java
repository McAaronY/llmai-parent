package com.yangyun.llmai.common.db.entity.erp;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * ERP - 物料主数据 erp_item。
 *
 * <p>集团级主数据，采购、生产、库存、成本共用同一份。
 *
 * <p>traceType 是整个追溯体系的总开关：NONE 不追溯、BATCH 记批次、SN 记序列号。
 *
 * <p>isPurchased 决定物料的生产方式：外购件走采购入库，自产件需要 BOM 定义其构成。 这个字段是「采购链路」与「BOM 链路」的分岔点。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("erp_item")
public class ErpItemEntity extends ErpBaseEntity {

  /** 物料编码，租户内唯一。 */
  private String itemCode;

  /** 物料名称。 */
  private String itemName;

  /** 类型：RAW 原料 / SEMI 半成品 / FINISHED 成品 / AUXILIARY 辅料。 */
  private String itemType;

  /** 规格型号。 */
  private String spec;

  /** 基本计量单位，如 PCS/KG/M。 */
  private String unit;

  /** 追溯粒度：NONE 不追溯 / BATCH 按批次 / SN 按序列号。 */
  private String traceType;

  /** 保质期天数，null 表示不过期。 */
  private Integer shelfLifeDays;

  /** 默认版本号，工单下达未指定版本时取此值。 */
  private String defaultVersion;

  /** 采购单位，与基本单位可能不同（如按箱采购、按个领用）。 */
  private String purchaseUnit;

  /** 采购单位到基本单位的换算率，如 1箱=12PCS 则填 12。 */
  private BigDecimal convertRatio;

  /** 是否外购：true 走采购，false 需自产（必须有 BOM）。 */
  private Integer isPurchased;

  /** 默认供应商ID，指向 erp_supplier。 */
  private Long defaultSupplierId;

  /** 标准成本，用于成本核算，非必填。 */
  private BigDecimal standardCost;

  /** 状态：ACTIVE 启用 / INACTIVE 停用 / OBSOLETE 淘汰。 */
  private String status;
}
