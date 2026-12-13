package com.yangyun.llmai.common.db.entity.erp;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * ERP - BOM 明细 erp_bom_item。
 *
 * <p>一行表示「上层组件需要多少本组件」。通过 {@link #parentBomItemId} 自引用形成多层结构： 该字段为空表示挂在产品下的顶层组件。
 *
 * <p>{@link #semiFinished} 决定这一行要不要继续往下展开： 半成品需要查它自己的 BOM 继续算，外购件到此为止直接领用。
 *
 * <p>{@link #unit} 是从物料主数据冗余过来的——单据显示时不必每行都回查物料表。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("erp_bom_item")
public class ErpBomItemEntity extends ErpBaseEntity {

  /** 所属 BOM。 */
  private Long bomId;

  /** 上层组件行ID，为空表示顶层组件（自引用）。 */
  private Long parentBomItemId;

  /** 层级：1 顶层组件，2 次层……写入时确定，查询时直接用。 */
  private Integer lineLevel;

  /** 组件物料ID（可能是原材料，也可能是半成品）。 */
  private Long componentItemId;

  /** 单件用量：生产 1 个上层组件需要多少本组件。 */
  private BigDecimal qtyPer;

  /** 计量单位，冗余自物料主数据。 */
  private String unit;

  /** 损耗率，0~1 的小数，如 0.05 表示损耗 5%。 */
  private BigDecimal lossRate;

  /** 是否半成品：true 需继续展开其 BOM 生产，false 是外购件直接领用。 */
  private Integer semiFinished;

  /** 位号，装配图中组件的位置编号。 */
  private String positionNo;

  /** 同层排序。 */
  private Integer sortOrder;
}
