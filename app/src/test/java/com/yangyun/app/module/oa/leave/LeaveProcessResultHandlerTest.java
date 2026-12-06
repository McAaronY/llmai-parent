package com.yangyun.app.module.oa.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.app.module.flow.ProcessFinishedEvent;
import com.yangyun.llmai.common.db.entity.oa.LeaveRequestEntity;
import com.yangyun.llmai.common.db.mapper.oa.LeaveRequestMapper;
import com.yangyun.llmai.flowable.entity.FlowableProcessBindingEntity;
import java.util.Date;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** {@link LeaveProcessResultHandler} 单元测试：流程结束回写请假单。 */
@ExtendWith(MockitoExtension.class)
class LeaveProcessResultHandlerTest {

  private static final Long LEAVE_ID = 100L;
  private static final Long APPROVER_ID = 9L;

  @Mock private LeaveRequestMapper leaveRequestMapper;

  @InjectMocks private LeaveProcessResultHandler handler;

  private LeaveRequestEntity pendingLeave() {
    LeaveRequestEntity entity = new LeaveRequestEntity();
    entity.setId(LEAVE_ID);
    entity.setStatus("pending");
    return entity;
  }

  private FlowableProcessBindingEntity binding() {
    FlowableProcessBindingEntity entity = new FlowableProcessBindingEntity();
    entity.setProcessDefinitionKey("leaveRequest");
    entity.setBusinessType(LeaveProcessResultHandler.BUSINESS_TYPE);
    entity.setStatus(1);
    return entity;
  }

  private ProcessFinishedEvent event(boolean cancelled, Map<String, Object> variables) {
    return new ProcessFinishedEvent("inst-1", "100", cancelled, binding(), variables, new Date());
  }

  /** 捕获回写的请假单实体。 */
  private LeaveRequestEntity capturedUpdate() {
    ArgumentCaptor<LeaveRequestEntity> captor = ArgumentCaptor.forClass(LeaveRequestEntity.class);
    verify(leaveRequestMapper).updateById(captor.capture());
    return captor.getValue();
  }

  @Test
  @DisplayName("业务类型为 oa_leave")
  void businessTypeIsOaLeave() {
    assertThat(handler.businessType()).isEqualTo("oa_leave");
  }

  @Test
  @DisplayName("加载单据：按 businessId 查库")
  void loadsByBusinessId() {
    LeaveRequestEntity entity = pendingLeave();
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);

    assertThat(handler.load("100")).isSameAs(entity);
    assertThat(handler.load("abc")).isNull();
    assertThat(handler.load(null)).isNull();
  }

  @Test
  @DisplayName("审批通过：默认变量名 approved/approvedBy 回写")
  void writesApprovedWithDefaultVariables() {
    Date approveTime = new Date();

    handler.onFinished(
        pendingLeave(),
        event(
            false, Map.of("approved", true, "approvedBy", APPROVER_ID, "approvedAt", approveTime)));

    LeaveRequestEntity saved = capturedUpdate();
    assertThat(saved.getStatus()).isEqualTo("approved");
    assertThat(saved.getApproverId()).isEqualTo(APPROVER_ID);
    assertThat(saved.getApproveTime()).isEqualTo(approveTime);
  }

  @Test
  @DisplayName("审批通过：自定义变量名按 approvalSchema 读取")
  void writesApprovedWithCustomVariables() {
    handler.onFinished(
        pendingLeave(),
        event(
            false,
            Map.of(
                "myResult",
                true,
                "myApprover",
                APPROVER_ID,
                "approvalSchema",
                Map.of("resultVariable", "myResult", "approverVariable", "myApprover"))));

    LeaveRequestEntity saved = capturedUpdate();
    assertThat(saved.getStatus()).isEqualTo("approved");
    assertThat(saved.getApproverId()).isEqualTo(APPROVER_ID);
  }

  @Test
  @DisplayName("驳回：回写 rejected")
  void writesRejected() {
    handler.onFinished(pendingLeave(), event(false, Map.of("approved", false)));

    assertThat(capturedUpdate().getStatus()).isEqualTo("rejected");
  }

  @Test
  @DisplayName("流程被取消：待审批单据置为已撤销")
  void writesCancelled() {
    handler.onFinished(pendingLeave(), event(true, Map.of()));

    assertThat(capturedUpdate().getStatus()).isEqualTo("cancelled");
  }

  @Test
  @DisplayName("流程被取消：已处理单据不被覆盖")
  void cancelledKeepsProcessedStatus() {
    LeaveRequestEntity approved = pendingLeave();
    approved.setStatus("approved");

    handler.onFinished(approved, event(true, Map.of()));

    assertThat(approved.getStatus()).isEqualTo("approved");
  }

  @Test
  @DisplayName("流程结束但缺少审批结果时跳过回写")
  void skipsWithoutResult() {
    handler.onFinished(pendingLeave(), event(false, Map.of()));

    verify(leaveRequestMapper, never()).updateById(any(LeaveRequestEntity.class));
  }
}
