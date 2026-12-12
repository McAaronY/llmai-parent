package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 工序报工记录表 mes_operation_report。
 *
 * <p>人与机器人共用的报工表，靠 execSource 区分，不另建机器人报工表；报工禁止物理删除，只能冲销。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_operation_report")
public class MesOperationReportEntity extends MesStatefulEntity {

  /** 报工单号，唯一。 */
  private String reportNo;

  /** 工单ID，追溯的关键锚点。 */
  private Long orderId;

  /** 工序计划ID。 */
  private Long operationPlanId;

  /** 流转卡ID。 */
  private Long workCardId;

  /** 工位ID。 */
  private Long workCenterId;

  /** 操作工ID，自动执行可空。 */
  private Long operatorId;

  /** 机器人工作站ID，自动执行必填。 */
  private Long robotStationId;

  /** 执行来源：MANUAL(人工扫码)、ROBOT(机器人推送)、PLC(设备直连)。 */
  private String execSource;

  /** 合格数量。 */
  private BigDecimal qtyOk;

  /** 不良数量。 */
  private BigDecimal qtyNg;

  /** 报废数量。 */
  private BigDecimal qtyScrap;

  /** 返工数量，四者之和等于投入。 */
  private BigDecimal qtyRework;

  /** 人工工时（分钟）。 */
  private BigDecimal laborMinutes;

  /** 设备工时（分钟）。 */
  private BigDecimal machineMinutes;

  /** 加工开始时间。 */
  private Date startTime;

  /** 加工结束时间。 */
  private Date endTime;

  /** 机器人任务号，幂等去重用，人工报工为空。 */
  private String robotTaskId;

  /** 实际运行的机器人程序版本。 */
  private String robotProgramVersion;

  /** 关键工艺参数快照（JSON 文本），焊接电流、扭矩、压力等。 */
  private String paramSnapshot;
}
