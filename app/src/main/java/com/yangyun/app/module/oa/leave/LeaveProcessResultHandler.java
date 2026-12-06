package com.yangyun.app.module.oa.leave;

import com.yangyun.app.module.flow.ProcessFinishedEvent;
import com.yangyun.app.module.flow.ProcessResultHandler;
import com.yangyun.llmai.common.db.entity.oa.LeaveRequestEntity;
import com.yangyun.llmai.common.db.mapper.oa.LeaveRequestMapper;
import java.util.Date;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 请假流程结果处理器：流程结束时把审批结果回写到请假单。
 *
 * <p>业务类型 {@value #BUSINESS_TYPE} 需与 {@code flowable_process_bindings.business_type} 一致；
 * 单据由框架按绑定配置定位后传入，本类不关心流程变量叫什么名字。
 *
 * <p>回写规则：
 *
 * <ul>
 *   <li>流程正常结束：按审批结果决定 approved / rejected，同时回写审批人、审批时间；
 *   <li>流程被终止/删除：仅当请假单仍是 pending 时置为 cancelled，避免覆盖已处理结果。
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LeaveProcessResultHandler implements ProcessResultHandler<LeaveRequestEntity> {

  /** 业务类型编码，与 flowable_process_bindings.business_type 对应。 */
  public static final String BUSINESS_TYPE = "oa_leave";

  private static final String STATUS_PENDING = "pending";
  private static final String STATUS_APPROVED = "approved";
  private static final String STATUS_REJECTED = "rejected";
  private static final String STATUS_CANCELLED = "cancelled";

  private final LeaveRequestMapper leaveRequestMapper;

  @Override
  public String businessType() {
    return BUSINESS_TYPE;
  }

  @Override
  public LeaveRequestEntity load(String businessId) {
    Long leaveRequestId = parseLong(businessId);
    if (leaveRequestId == null) {
      return null;
    }
    return leaveRequestMapper.selectById(leaveRequestId);
  }

  @Override
  public void onFinished(LeaveRequestEntity entity, ProcessFinishedEvent event) {
    if (event.cancelled()) {
      applyCancelled(entity);
    } else if (!applyApprovalResult(entity, event)) {
      return;
    }
    entity.setUpdatedAt(new Date());
    leaveRequestMapper.updateById(entity);
    log.info("[请假流程] 已回写请假单: leaveRequestId={} status={}", entity.getId(), entity.getStatus());
  }

  /** 流程被取消：只处理仍在待审批的单据。 */
  private void applyCancelled(LeaveRequestEntity entity) {
    if (!STATUS_PENDING.equals(entity.getStatus())) {
      log.info(
          "[请假流程] 请假单已不是待审批，忽略撤销回写: leaveRequestId={} status={}",
          entity.getId(),
          entity.getStatus());
      return;
    }
    entity.setStatus(STATUS_CANCELLED);
  }

  /**
   * 正常结束：按审批结果回写。
   *
   * @return false 表示缺少审批结论、不应改单据
   */
  private boolean applyApprovalResult(LeaveRequestEntity entity, ProcessFinishedEvent event) {
    Boolean approved = event.result();
    if (approved == null) {
      log.warn("[请假流程] 流程结束但缺少审批结果变量，跳过回写: leaveRequestId={}", entity.getId());
      return false;
    }
    entity.setStatus(approved ? STATUS_APPROVED : STATUS_REJECTED);
    entity.setApproverId(event.approverId());
    Date approveTime = event.approveTime();
    entity.setApproveTime(approveTime == null ? new Date() : approveTime);
    return true;
  }

  /** 业务单据 ID 转主键；非法返回 null。 */
  private Long parseLong(String businessId) {
    if (businessId == null || businessId.isBlank()) {
      return null;
    }
    try {
      return Long.parseLong(businessId.trim());
    } catch (NumberFormatException ignored) {
      return null;
    }
  }
}
