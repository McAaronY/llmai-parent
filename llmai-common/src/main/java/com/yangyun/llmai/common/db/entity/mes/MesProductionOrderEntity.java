package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 生产工单表 mes_production_order。
 *
 * <p>带四个版本快照（物料/BOM/工艺/机器人程序），下达后不再变更；工单禁止物理删除。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_production_order")
public class MesProductionOrderEntity extends MesStatefulEntity {

  /** 工单号，扫码查单高频。 */
  private String orderNo;

  /** 来源类型：SALES_ORDER、MASTER_PLAN、MANUAL。 */
  private String sourceType;

  /** 来源单号。 */
  private String sourceNo;

  /** 产出物料ID。 */
  private Long itemId;

  /** 计划数量。 */
  private BigDecimal planQty;

  /** 下达时锁定的物料版本。 */
  private String itemVersion;

  /** 下达时锁定的BOM版本。 */
  private String bomVersion;

  /** 下达时锁定的工艺版本。 */
  private String routingVersion;

  /** 下达时锁定的机器人程序版本。 */
  private String robotProgramVersion;

  /** 计划开工时间，APS 回写。 */
  private Date planStartTime;

  /** 计划完工时间，APS 回写。 */
  private Date planEndTime;

  /** 首道工序报工时回写。 */
  private Date actualStartTime;

  /** 末道工序完工时回写。 */
  private Date actualEndTime;

  /** 优先级，派工排序依据。 */
  private Integer priority;

  /** 关联的 BPMN 流程实例ID，可空。 */
  private String processInstanceId;
}
