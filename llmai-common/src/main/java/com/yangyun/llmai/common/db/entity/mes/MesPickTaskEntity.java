package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 制造执行系统 - 领料任务表 mes_pick_task，记录齐套结果。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_pick_task")
public class MesPickTaskEntity extends MesStatefulEntity {

  /** 所属工单ID。 */
  private Long orderId;

  /** 所属工序计划ID，空表示整单领料。 */
  private Long operationPlanId;

  /** 物料ID。 */
  private Long itemId;

  /** 需求数量（按 BOM 用量 ×(1+损耗率) 折算）。 */
  private BigDecimal requiredQty;

  /** 已领数量。 */
  private BigDecimal pickedQty;

  /** 目标库位ID。 */
  private Long locationId;

  /** 齐套校验时间。 */
  private Date checkedAt;
}
