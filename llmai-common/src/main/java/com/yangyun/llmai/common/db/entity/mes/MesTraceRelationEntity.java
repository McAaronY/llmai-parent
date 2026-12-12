package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 制造执行系统 - 追溯关系表 mes_trace_relation。
 *
 * <p>投入产出关系，一行代表一次「某些原料变成某些产出」；禁止物理删除。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_trace_relation")
public class MesTraceRelationEntity extends MesBaseEntity {

  /** 投入对象类型：BATCH、SN。 */
  private String srcType;

  /** 投入对象值（批次号或序列号）。 */
  private String srcId;

  /** 产出对象类型：BATCH、SN。 */
  private String dstType;

  /** 产出对象值。 */
  private String dstId;

  /** 发生在哪张工单。 */
  private Long orderId;

  /** 哪道工序。 */
  private Long operationPlanId;

  /** 哪张流转卡。 */
  private Long workCardId;

  /** 人工还是机器人执行。 */
  private String execSource;

  private Long robotStationId;

  private String robotProgramVersion;

  /** 发生数量。 */
  private BigDecimal qty;

  /** 发生时间，正向反向查询都按它建索引。 */
  private Date occurredAt;
}
