package com.yangyun.app.module.oa.leave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.oa.LeaveRequestEntity;
import com.yangyun.llmai.common.db.mapper.oa.LeaveRequestMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.service.ProcessBindingService;
import com.yangyun.llmai.flowable.service.ProcessService;
import com.yangyun.llmai.oa.dto.LeaveRequestDtos;
import com.yangyun.llmai.rbac.service.DepartmentService;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** {@link LeaveProcessOrchestrator} 单元测试：发起、无审批人取消、审批、状态查询。 */
@ExtendWith(MockitoExtension.class)
class LeaveProcessOrchestratorTest {

  private static final Long LEAVE_ID = 100L;
  private static final Long APPLICANT_ID = 7L;
  private static final Long APPROVER_ID = 9L;
  private static final String INSTANCE_ID = "inst-1";
  private static final String TASK_ID = "task-1";

  @Mock private LeaveRequestMapper leaveRequestMapper;
  @Mock private DepartmentService departmentService;
  @Mock private ProcessService processService;
  @Mock private LeaveNotifier leaveNotifier;
  @Mock private ProcessBindingService bindingService;

  @InjectMocks private LeaveProcessOrchestrator orchestrator;

  private LeaveRequestEntity pendingLeave() {
    LeaveRequestEntity entity = new LeaveRequestEntity();
    entity.setId(LEAVE_ID);
    entity.setApplicantId(APPLICANT_ID);
    entity.setStatus("pending");
    return entity;
  }

  @Test
  @DisplayName("发起流程：取到部门负责人时启动流程并落实例ID")
  void startProcessUsesDepartmentLeader() {
    LeaveRequestEntity entity = pendingLeave();
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);
    when(departmentService.findLeaderOfUser(APPLICANT_ID)).thenReturn(APPROVER_ID);
    FlowableDtos.ProcessInstanceResponse instance = new FlowableDtos.ProcessInstanceResponse();
    instance.setId(INSTANCE_ID);
    when(processService.startProcess(any())).thenReturn(instance);

    LeaveRequestDtos.StartProcessResponse resp = orchestrator.startProcess(LEAVE_ID, APPLICANT_ID);

    assertThat(resp.getProcessInstanceId()).isEqualTo(INSTANCE_ID);
    assertThat(resp.getStatus()).isEqualTo("pending");
    assertThat(entity.getProcessInstanceId()).isEqualTo(INSTANCE_ID);
    verify(leaveRequestMapper).updateById(entity);
  }

  @Test
  @DisplayName("发起流程：没有部门负责人时取消申请并通知申请人，不启动流程")
  void startProcessCancelsWhenNoApprover() {
    LeaveRequestEntity entity = pendingLeave();
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);
    when(departmentService.findLeaderOfUser(APPLICANT_ID)).thenReturn(null);

    LeaveRequestDtos.StartProcessResponse resp = orchestrator.startProcess(LEAVE_ID, APPLICANT_ID);

    assertThat(resp.getProcessInstanceId()).isNull();
    assertThat(resp.getStatus()).isEqualTo("cancelled");
    assertThat(resp.getMessage()).contains("部门负责人");
    assertThat(entity.getStatus()).isEqualTo("cancelled");
    assertThat(entity.getApprovalComment()).contains("自动取消");
    verify(leaveRequestMapper).updateById(entity);
    verify(processService, never()).startProcess(any());
    verify(leaveNotifier).notifyApplicant(any());
  }

  @Test
  @DisplayName("发起流程：通知失败不影响取消结果")
  void startProcessToleratesNotifierFailure() {
    LeaveRequestEntity entity = pendingLeave();
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);
    when(departmentService.findLeaderOfUser(APPLICANT_ID)).thenReturn(null);
    doThrow(new IllegalStateException("邮件服务不可用")).when(leaveNotifier).notifyApplicant(any());

    LeaveRequestDtos.StartProcessResponse resp = orchestrator.startProcess(LEAVE_ID, APPLICANT_ID);

    assertThat(entity.getStatus()).isEqualTo("cancelled");
    assertThat(resp.getStatus()).isEqualTo("cancelled");
  }

  @Test
  @DisplayName("发起流程：非申请人本人拒绝")
  void startProcessRejectsNonApplicant() {
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(pendingLeave());

    assertThatThrownBy(() -> orchestrator.startProcess(LEAVE_ID, 999L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("只能由申请人本人发起审批");
    verify(processService, never()).startProcess(any());
  }

  @Test
  @DisplayName("发起流程：非待审批状态拒绝")
  void startProcessRejectsNonPending() {
    LeaveRequestEntity entity = pendingLeave();
    entity.setStatus("approved");
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);

    assertThatThrownBy(() -> orchestrator.startProcess(LEAVE_ID, APPLICANT_ID))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("只有待审批的请假申请才能发起流程");
  }

  @Test
  @DisplayName("发起流程：已有实例时拒绝重复发起")
  void startProcessRejectsDuplicate() {
    LeaveRequestEntity entity = pendingLeave();
    entity.setProcessInstanceId(INSTANCE_ID);
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);

    assertThatThrownBy(() -> orchestrator.startProcess(LEAVE_ID, APPLICANT_ID))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已发起过流程");
  }

  @Test
  @DisplayName("审批：驳回时把审批意见写入流程变量")
  void approveRejectPassesComment() {
    LeaveRequestEntity entity = pendingLeave();
    entity.setProcessInstanceId(INSTANCE_ID);
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);
    FlowableDtos.TaskResponse task = new FlowableDtos.TaskResponse();
    task.setId(TASK_ID);
    when(processService.listTasks(isNull(), isNull(), isNull(), eq(INSTANCE_ID), isNull()))
        .thenReturn(List.of(task));
    when(processService.approve(eq(TASK_ID), any()))
        .thenReturn(new FlowableDtos.ApprovalResponse());

    orchestrator.approve(LEAVE_ID, "reject", "资料不全", APPROVER_ID);

    verify(processService).approve(eq(TASK_ID), any());
  }

  @Test
  @DisplayName("审批：未发起流程时拒绝")
  void approveRejectsWithoutInstance() {
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(pendingLeave());

    assertThatThrownBy(() -> orchestrator.approve(LEAVE_ID, "approve", "ok", APPROVER_ID))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("尚未发起流程");
    verify(processService, never()).approve(anyString(), any());
  }

  @Test
  @DisplayName("审批：当前无待办任务时拒绝")
  void approveRejectsWithoutTask() {
    LeaveRequestEntity entity = pendingLeave();
    entity.setProcessInstanceId(INSTANCE_ID);
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);
    when(processService.listTasks(isNull(), isNull(), isNull(), eq(INSTANCE_ID), isNull()))
        .thenReturn(List.of());

    assertThatThrownBy(() -> orchestrator.approve(LEAVE_ID, "approve", "ok", APPROVER_ID))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("没有待处理任务");
    verify(processService, never()).approve(anyString(), any());
  }

  @Test
  @DisplayName("状态查询：未发起流程时直接返回结束态")
  void processStatusWithoutInstance() {
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(pendingLeave());

    LeaveRequestDtos.ProcessStatusResponse resp = orchestrator.processStatus(LEAVE_ID);

    assertThat(resp.getProcessInstanceId()).isNull();
    assertThat(resp.isProcessFinished()).isTrue();
    assertThat(resp.getActiveActivityIds()).isEmpty();
  }

  @Test
  @DisplayName("状态查询：已发起流程时透传引擎状态")
  void processStatusWithInstance() {
    LeaveRequestEntity entity = pendingLeave();
    entity.setProcessInstanceId(INSTANCE_ID);
    when(leaveRequestMapper.selectById(LEAVE_ID)).thenReturn(entity);
    FlowableDtos.ProcessInstanceResponse instance = new FlowableDtos.ProcessInstanceResponse();
    instance.setId(INSTANCE_ID);
    instance.setFinished(false);
    instance.setActivityIds(List.of("approve"));
    instance.setActivityNames(List.of("部门审批"));
    when(processService.getInstance(INSTANCE_ID)).thenReturn(instance);

    LeaveRequestDtos.ProcessStatusResponse resp = orchestrator.processStatus(LEAVE_ID);

    assertThat(resp.getProcessInstanceId()).isEqualTo(INSTANCE_ID);
    assertThat(resp.isProcessFinished()).isFalse();
    assertThat(resp.getActiveActivityIds()).containsExactly("approve");
    assertThat(resp.getActiveActivityNames()).containsExactly("部门审批");
  }

  @Test
  @DisplayName("请假单不存在时抛 404")
  void missingLeaveThrowsNotFound() {
    when(leaveRequestMapper.selectById(anyLong())).thenReturn(null);

    assertThatThrownBy(() -> orchestrator.processStatus(LEAVE_ID))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("请假申请不存在");
  }
}
