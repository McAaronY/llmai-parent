package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 制造执行系统 - 工作中心（工位）表 mes_work_center，派工与能力核算的最小单位。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_work_center")
public class MesWorkCenterEntity extends MesStatefulEntity {

  /** 所属车间ID。 */
  private Long workshopId;

  /** 工作中心编码。 */
  private String centerCode;

  /** 工作中心名称。 */
  private String centerName;

  /** 类型：MANUAL(人工工位)、AUTO(自动工位)、HYBRID(人机协同)。 */
  private String centerType;

  /** 每小时产能（件）。 */
  private BigDecimal capacityPerHour;
}
