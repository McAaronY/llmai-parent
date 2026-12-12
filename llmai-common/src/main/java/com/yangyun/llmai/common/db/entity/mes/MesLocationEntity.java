package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 制造执行系统 - 线边库位表 mes_location，MES 只关心「工位旁边有什么」。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_location")
public class MesLocationEntity extends MesStatefulEntity {

  /** 库位编码。 */
  private String locationCode;

  /** 库位名称。 */
  private String locationName;

  /** 绑定的工作中心ID，线边库位必填。 */
  private Long workCenterId;

  /** 类型：LINE_SIDE(线边库)、WAREHOUSE(暂存区)、QC_HOLD(待检区)。 */
  private String locationType;

  /** 最大容量。 */
  private BigDecimal maxCapacity;
}
