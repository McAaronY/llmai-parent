package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 制造执行系统 - 不良明细表 mes_nonconform，记录报工产生的不良。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_nonconform")
public class MesNonconformEntity extends MesStatefulEntity {

  /** 来源报工记录ID。 */
  private Long reportId;

  /** 工单ID。 */
  private Long orderId;

  /** 流转卡ID。 */
  private Long workCardId;

  /** 物料ID。 */
  private Long itemId;

  private String batchNo;

  private String sn;

  /** 不良代码（取 mes_dict）。 */
  private String defectCode;

  private String defectDesc;

  /** 不良数量。 */
  private BigDecimal qty;

  /** 处置方式：REWORK、CONCESSION、SCRAP、RETURN，审批完成后回写。 */
  private String disposition;

  /** 关联的 BPMN 流程实例ID。 */
  private String processInstanceId;
}
