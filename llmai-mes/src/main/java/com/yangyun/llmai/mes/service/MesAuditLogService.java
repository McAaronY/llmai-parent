package com.yangyun.llmai.mes.service;

import com.yangyun.llmai.common.db.entity.mes.MesAuditLogEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesAuditLogMapper;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.context.MesOperatorContext;
import java.util.Date;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * MES 操作审计日志服务。
 *
 * <p>依据设计原则 2「状态机」：每次状态迁移都要落日志，而不是随手改 {@code status} 字段。 §4.4 另要求禁止物理删除， 合规审计会查这些记录。
 *
 * <p>写入失败不向上抛：审计是旁路能力，不能因为日志写不进去让业务操作回滚。 失败只记 ERROR 日志，由运维通过日志告警发现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesAuditLogService {

  private final MesAuditLogMapper auditLogMapper;

  /**
   * 记录一次状态迁移。
   *
   * @param bizType 业务类型，如 {@code PRODUCTION_ORDER}
   * @param bizId 业务记录ID
   * @param action 动作，如 {@code RELEASE}
   * @param fromStatus 迁移前状态，可为空
   * @param toStatus 迁移后状态，可为空
   * @param detail 变更明细，可为空
   */
  public void recordTransition(
      String bizType,
      Long bizId,
      String action,
      String fromStatus,
      String toStatus,
      String detail) {
    MesAuditLogEntity entity = new MesAuditLogEntity();
    entity.setTenantId(MesFactoryContext.currentTenantId());
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setBizType(bizType);
    entity.setBizId(bizId);
    entity.setAction(action);
    entity.setFromStatus(fromStatus);
    entity.setToStatus(toStatus);
    entity.setOperatorId(MesOperatorContext.currentOperatorId());
    entity.setOperatorName(MesOperatorContext.currentOperatorName());
    entity.setDetail(detail);
    entity.setOccurredAt(new Date());
    try {
      auditLogMapper.insert(entity);
    } catch (Exception e) {
      log.error(
          "[MES 审计] 写入审计日志失败，业务操作不受影响：bizType={} bizId={} action={}", bizType, bizId, action, e);
    }
  }

  /**
   * 记录一次业务动作（无状态迁移）。
   *
   * @param bizType 业务类型
   * @param bizId 业务记录ID
   * @param action 动作
   * @param detail 变更明细，可为空
   */
  public void record(String bizType, Long bizId, String action, String detail) {
    recordTransition(bizType, bizId, action, null, null, detail);
  }
}
