package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 工单工序计划表 mes_operation_plan。
 *
 * <p>工单拆到工序，是派工、报工、进度统计的共同挂载点。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_operation_plan")
public class MesOperationPlanEntity extends MesStatefulEntity {

  /** 所属工单ID。 */
  private Long orderId;

  /** 工序序号，与 orderId 组合唯一。 */
  private Integer opSeq;

  /** 工序名称。 */
  private String opName;

  /** 来源工序定义，保留标准工时与检验方案。 */
  private Long routingOperationId;

  /** 实际执行工作中心，可不同于默认值。 */
  private Long workCenterId;

  /** 派工班组ID。 */
  private Long workGroupId;

  /** 本次执行方式：MANUAL(人工派工)、AUTO(机器人任务下发)。 */
  private String execMode;

  /** 工序计划数量。 */
  private BigDecimal planQty;

  private Date planStartTime;

  private Date planEndTime;

  /** 报工合格数汇总回写。 */
  private BigDecimal qtyOk;

  /** 报工不良数汇总回写。 */
  private BigDecimal qtyNg;

  /** 报工返工数汇总回写。 */
  private BigDecimal qtyRework;
}
