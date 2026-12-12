package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 物料主数据表 mes_item。
 *
 * <p>traceType 是整个追溯体系的总开关：NONE 不追溯、BATCH 记批次、SN 记序列号。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_item")
public class MesItemEntity extends MesStatefulEntity {

  /** 物料编码，与 ERP 编码对齐。 */
  private String itemCode;

  /** 物料名称。 */
  private String itemName;

  /** 类型：RAW(原材料)、SEMI(半成品)、FINISHED(成品)、AUXILIARY(辅料)。 */
  private String itemType;

  /** 规格型号。 */
  private String spec;

  /** 基本计量单位。 */
  private String unit;

  /** 追溯粒度：NONE、BATCH、SN。 */
  private String traceType;

  /** 保质期天数，0 表示不管控。 */
  private Integer shelfLifeDays;

  /** 默认版本号。 */
  private String defaultVersion;

  /** 标准成本，供线边金额参考，不做财务过账。 */
  private BigDecimal standardCost;
}
