package com.yangyun.llmai.common.db.entity.mes;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.Date;
import lombok.Data;

/** 制造执行系统 - 操作审计日志表 mes_audit_log，独立表，不承载业务语义。 */
@Data
@TableName("mes_audit_log")
public class MesAuditLogEntity {

  @TableId(type = IdType.AUTO)
  private Long id;

  private Long tenantId;

  private Long factoryId;

  /** 业务类型：PRODUCTION_ORDER、OPERATION_PLAN、WORK_CARD、OPERATION_REPORT、STOCK 等。 */
  private String bizType;

  /** 业务记录ID。 */
  private Long bizId;

  /** 动作：CREATE、UPDATE、RELEASE、PAUSE、RESUME、COMPLETE、REPORT 等。 */
  private String action;

  /** 迁移前状态。 */
  private String fromStatus;

  /** 迁移后状态。 */
  private String toStatus;

  private Long operatorId;

  private String operatorName;

  /** 变更明细（字段级差异，JSON 文本）。 */
  private String detail;

  /** 发生时间。 */
  private Date occurredAt;

  private Date createdAt;
}
