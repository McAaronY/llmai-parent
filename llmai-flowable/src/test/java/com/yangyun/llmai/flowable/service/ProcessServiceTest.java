package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import com.yangyun.llmai.flowable.mapper.FlowableNodeEventMapper;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.DeploymentQuery;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.repository.ProcessDefinitionQuery;
import org.flowable.engine.runtime.ActivityInstance;
import org.flowable.engine.runtime.ActivityInstanceQuery;
import org.flowable.engine.runtime.ChangeActivityStateBuilder;
import org.flowable.engine.runtime.Execution;
import org.flowable.engine.runtime.ExecutionQuery;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.engine.runtime.ProcessInstanceQuery;
import org.flowable.task.api.TaskQuery;
import org.flowable.task.service.impl.persistence.entity.TaskEntityImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * ProcessService 审批单元测试：通过 / 退回（跳转）/ 退回（条件分支）/ 权限与参数校验。
 *
 * <p>引擎全部 mock，不依赖数据库；JWT 登录态用真实 Jwt 对象注入 SecurityContext。 桩较全，采用 LENIENT 宽松模式，避免与用例无关的未用桩触发 strict
 * 断言。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProcessServiceTest {

  private static final String TASK_ID = "tsk-1";
  private static final String ACT_ID = "approve";
  private static final String INSTANCE_ID = "pi-1";

  /** 特设子流程自己的执行实例 ID（引擎相关 API 传的是子执行 ID，不是流程实例 ID）。 */
  private static final String ADHOC_EXECUTION_ID = "exec-adhoc";

  private static final String DEF_ID = "leaveRequest:1:100";
  private static final String DEF_KEY = "leaveRequest";
  private static final String USER_ID = "42";

  @Mock private ProcessEngine processEngine;
  @Mock private RepositoryService repositoryService;
  @Mock private RuntimeService runtimeService;
  @Mock private TaskService taskService;
  @Mock private HistoryService historyService;
  @Mock private FlowableNodeConfigMapper nodeConfigMapper;
  @Mock private FlowableNodeEventMapper nodeEventMapper;

  private ProcessService service;

  /** 真实会签读取器（不 mock），让发起/部署用例验证真实 BPMN 解析行为。 */
  private BpmnMultiInstanceInjector multiInstanceInjector;

  @BeforeEach
  void setUp() {
    multiInstanceInjector =
        new BpmnMultiInstanceInjector(
            nodeConfigMapper,
            new org.springframework.beans.factory.support.DefaultListableBeanFactory()
                .getBeanProvider(NodeAssigneeService.class));
    service =
        new ProcessService(
            processEngine,
            new NodeConfigService(nodeConfigMapper, org.mockito.Mockito.mock(ObjectProvider.class)),
            nodeConfigMapper,
            nodeEventMapper,
            multiInstanceInjector,
            new BpmnNameWriter(),
            new BpmnProcessValidator(),
            org.mockito.Mockito.mock(ObjectProvider.class));
    when(processEngine.getRepositoryService()).thenReturn(repositoryService);
    when(processEngine.getRuntimeService()).thenReturn(runtimeService);
    when(processEngine.getTaskService()).thenReturn(taskService);
    when(processEngine.getHistoryService()).thenReturn(historyService);
    loginAs(USER_ID, "admin");
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void approveCompletesTaskWithApprovedTrue() {
    stubActiveTask();
    FlowableDtos.ApprovalRequest req = new FlowableDtos.ApprovalRequest();
    req.setAction("approve");
    req.setComment("同意");

    FlowableDtos.ApprovalResponse resp = service.approve(TASK_ID, req);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
    verify(taskService).complete(eq(TASK_ID), vars.capture());
    assertThat(vars.getValue()).containsEntry(ProcessService.VAR_APPROVED, true);
    assertThat(vars.getValue()).containsEntry(ProcessService.VAR_APPROVED_BY, USER_ID);
    verify(taskService).addComment(TASK_ID, INSTANCE_ID, "approval", "同意");
    verify(runtimeService, never()).createChangeActivityStateBuilder();
    assertThat(resp.getAction()).isEqualTo("approve");
    assertThat(resp.isProcessFinished()).isFalse();
    assertThat(resp.getActiveActivityIds()).containsExactly(ACT_ID);
  }

  @Test
  void rejectWithTargetMovesActivityAndDoesNotComplete() {
    stubActiveTask();
    FlowableDtos.ApprovalRequest req = new FlowableDtos.ApprovalRequest();
    req.setAction("reject");
    req.setTargetActivityId("apply");

    ChangeActivityStateBuilder[] holder = new ChangeActivityStateBuilder[1];
    when(runtimeService.createChangeActivityStateBuilder())
        .thenAnswer(
            inv -> {
              ChangeActivityStateBuilder builder = mock(ChangeActivityStateBuilder.class);
              when(builder.processInstanceId(anyString())).thenReturn(builder);
              when(builder.moveActivityIdTo(anyString(), anyString())).thenReturn(builder);
              holder[0] = builder;
              return builder;
            });

    service.approve(TASK_ID, req);

    verify(holder[0]).processInstanceId(INSTANCE_ID);
    verify(holder[0]).moveActivityIdTo(ACT_ID, "apply");
    verify(holder[0]).changeState();
    verify(taskService, never()).complete(anyString(), anyMap());
  }

  @Test
  void rejectUsesConfiguredTargetWhenNotInRequest() {
    stubActiveTask();
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID))
        .thenAnswer(
            inv -> {
              com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity e =
                  new com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity();
              e.setRejectTarget("apply");
              return e;
            });
    FlowableDtos.ApprovalRequest req = new FlowableDtos.ApprovalRequest();
    req.setAction("reject");

    ChangeActivityStateBuilder[] holder = new ChangeActivityStateBuilder[1];
    when(runtimeService.createChangeActivityStateBuilder())
        .thenAnswer(
            inv -> {
              ChangeActivityStateBuilder builder = mock(ChangeActivityStateBuilder.class);
              when(builder.processInstanceId(anyString())).thenReturn(builder);
              when(builder.moveActivityIdTo(anyString(), anyString())).thenReturn(builder);
              holder[0] = builder;
              return builder;
            });

    service.approve(TASK_ID, req);

    verify(holder[0]).moveActivityIdTo(ACT_ID, "apply");
  }

  @Test
  void rejectWithoutTargetCompletesWithApprovedFalse() {
    stubActiveTask();
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, ACT_ID)).thenReturn(null);

    FlowableDtos.ApprovalRequest req = new FlowableDtos.ApprovalRequest();
    req.setAction("reject");

    service.approve(TASK_ID, req);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
    verify(taskService).complete(eq(TASK_ID), vars.capture());
    assertThat(vars.getValue()).containsEntry(ProcessService.VAR_APPROVED, false);
    verify(runtimeService, never()).createChangeActivityStateBuilder();
  }

  @Test
  void approveMergesExtraVariables() {
    stubActiveTask();
    FlowableDtos.ApprovalRequest req = new FlowableDtos.ApprovalRequest();
    req.setAction("approve");
    Map<String, Object> extra = new HashMap<>();
    extra.put("dayCount", 3);
    req.setVariables(extra);

    service.approve(TASK_ID, req);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
    verify(taskService).complete(eq(TASK_ID), vars.capture());
    assertThat(vars.getValue()).containsEntry("dayCount", 3);
    assertThat(vars.getValue()).containsEntry(ProcessService.VAR_APPROVED, true);
  }

  @Test
  void approveRejectsIllegalAction() {
    stubActiveTask();
    FlowableDtos.ApprovalRequest req = new FlowableDtos.ApprovalRequest();
    req.setAction("pardon");

    assertThatThrownBy(() -> service.approve(TASK_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("审批动作");
    verify(taskService, never()).complete(anyString(), anyMap());
  }

  @Test
  void approveRejectsMissingTask() {
    TaskQuery query = mock(TaskQuery.class);
    when(taskService.createTaskQuery()).thenReturn(query);
    when(query.taskId(TASK_ID)).thenReturn(query);
    when(query.singleResult()).thenReturn(null);

    FlowableDtos.ApprovalRequest req = new FlowableDtos.ApprovalRequest();
    req.setAction("approve");

    assertThatThrownBy(() -> service.approve(TASK_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("任务不存在");
  }

  @Test
  void completeTaskRejectsWhenNotParticipant() {
    // 非 admin 用户、非办理人、非候选 → 拒绝
    loginAs(USER_ID, "user");
    TaskEntityImpl task = new TaskEntityImpl();
    task.setId(TASK_ID);
    task.setTaskDefinitionKey(ACT_ID);
    task.setProcessInstanceId(INSTANCE_ID);
    task.setProcessDefinitionId(DEF_ID);
    task.setAssignee("someone-else");

    TaskQuery query = mock(TaskQuery.class);
    when(taskService.createTaskQuery()).thenReturn(query);
    when(query.taskId(anyString())).thenReturn(query);
    when(query.singleResult()).thenReturn(task);
    when(query.taskCandidateUser(anyString())).thenReturn(query);
    when(query.taskCandidateGroup(anyString())).thenReturn(query);
    when(query.count()).thenReturn(0L);

    assertThatThrownBy(() -> service.completeTask(TASK_ID))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("无权处理该任务");
  }

  @Test
  void completeTaskAllowsCandidateUser() {
    // 候选用户命中 → 放行
    loginAs(USER_ID, "user");
    TaskEntityImpl task = new TaskEntityImpl();
    task.setId(TASK_ID);
    task.setTaskDefinitionKey(ACT_ID);
    task.setProcessInstanceId(INSTANCE_ID);
    task.setProcessDefinitionId(DEF_ID);
    task.setAssignee("someone-else");

    TaskQuery query = mock(TaskQuery.class);
    when(taskService.createTaskQuery()).thenReturn(query);
    when(query.taskId(anyString())).thenReturn(query);
    when(query.singleResult()).thenReturn(task);
    when(query.taskCandidateUser(anyString())).thenReturn(query);
    when(query.count()).thenReturn(1L);

    service.completeTask(TASK_ID);

    verify(taskService).complete(TASK_ID);
  }

  // ============================================================
  //  终止 / 跳转 / 协助 / 转办
  // ============================================================

  @Test
  void terminateDeletesInstanceWithReason() {
    loginAs(USER_ID, "admin");
    stubInstance();

    FlowableDtos.TerminateRequest req = new FlowableDtos.TerminateRequest();
    req.setReason("  需求取消  ");

    FlowableDtos.TerminateResponse resp = service.terminate(INSTANCE_ID, req);

    verify(runtimeService).deleteProcessInstance(INSTANCE_ID, "需求取消");
    assertThat(resp.getProcessInstanceId()).isEqualTo(INSTANCE_ID);
    assertThat(resp.getReason()).isEqualTo("需求取消");
    assertThat(resp.isFinished()).isTrue();
  }

  @Test
  void terminateRejectsMissingInstance() {
    stubMissingInstance();

    assertThatThrownBy(() -> service.terminate(INSTANCE_ID, new FlowableDtos.TerminateRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("流程实例不存在");
    verify(runtimeService, never()).deleteProcessInstance(anyString(), anyString());
  }

  @Test
  void terminateRejectsNonStarter() {
    loginAs(USER_ID, "user");
    stubInstance();
    stubStarter("other-user");

    assertThatThrownBy(() -> service.terminate(INSTANCE_ID, new FlowableDtos.TerminateRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("无权操作该流程实例");
    verify(runtimeService, never()).deleteProcessInstance(anyString(), anyString());
  }

  @Test
  void terminateAllowsStarter() {
    loginAs(USER_ID, "user");
    stubInstance();
    stubStarter(USER_ID);

    service.terminate(INSTANCE_ID, new FlowableDtos.TerminateRequest());

    verify(runtimeService).deleteProcessInstance(eq(INSTANCE_ID), anyString());
  }

  // ============================================================
  //  接收任务（receiveTask）触发
  // ============================================================

  @Test
  void triggerReceiveTaskTriggersAllWaitingActivities() {
    loginAs(USER_ID, "admin");
    stubInstance();
    stubReceiveActivities(List.of("waitA", "waitB"));
    stubExecution("exec-a1", "exec-b1");

    FlowableDtos.ReceiveTriggerRequest req = new FlowableDtos.ReceiveTriggerRequest();
    req.setVariables(Map.of("approved", true));

    FlowableDtos.ReceiveTriggerResponse resp = service.triggerReceiveTask(INSTANCE_ID, req);

    verify(runtimeService).trigger(eq("exec-a1"), anyMap());
    verify(runtimeService).trigger(eq("exec-b1"), anyMap());
    assertThat(resp.getTriggeredActivityIds()).containsExactly("waitA", "waitB");
    assertThat(resp.getProcessInstanceId()).isEqualTo(INSTANCE_ID);
  }

  @Test
  void triggerReceiveTaskWithoutWaitingTaskThrows() {
    loginAs(USER_ID, "admin");
    stubInstance();
    stubReceiveActivities(List.of());

    assertThatThrownBy(
            () -> service.triggerReceiveTask(INSTANCE_ID, new FlowableDtos.ReceiveTriggerRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("没有等待中的接收任务");
    verify(runtimeService, never()).trigger(anyString());
  }

  @Test
  void triggerReceiveTaskRejectsMissingInstance() {
    stubMissingInstance();

    assertThatThrownBy(
            () -> service.triggerReceiveTask(INSTANCE_ID, new FlowableDtos.ReceiveTriggerRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("流程实例不存在");
  }

  @Test
  void triggerReceiveTaskRejectsNonStarter() {
    loginAs(USER_ID, "user");
    stubInstance();
    stubStarter("other-user");

    assertThatThrownBy(
            () -> service.triggerReceiveTask(INSTANCE_ID, new FlowableDtos.ReceiveTriggerRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("无权操作该流程实例");
    verify(runtimeService, never()).trigger(anyString());
  }

  // ============================================================
  //  特设子流程（adHocSubProcess）
  // ============================================================

  @Test
  void listAdhocActivitiesReturnsEnabledNodes() {
    loginAs(USER_ID, "admin");
    stubInstance();
    stubAdhocSubProcess();
    org.flowable.bpmn.model.UserTask taskA = new org.flowable.bpmn.model.UserTask();
    taskA.setId("taskA");
    taskA.setName("特设任务A");
    when(runtimeService.getEnabledActivitiesFromAdhocSubProcess(ADHOC_EXECUTION_ID))
        .thenReturn(List.of(taskA));

    FlowableDtos.AdhocActivitiesResponse resp = service.listAdhocActivities(INSTANCE_ID);

    assertThat(resp.getAdhocActivityId()).isEqualTo("adhoc");
    assertThat(resp.getActivities()).hasSize(1);
    assertThat(resp.getActivities().get(0).getActivityId()).isEqualTo("taskA");
    assertThat(resp.getActivities().get(0).getActivityType()).isEqualTo("userTask");
  }

  @Test
  void listAdhocActivitiesRejectsWhenNotInAdhoc() {
    loginAs(USER_ID, "admin");
    stubInstance();
    stubActivityTypeEmpty();

    assertThatThrownBy(() -> service.listAdhocActivities(INSTANCE_ID))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不在特设子流程中");
  }

  @Test
  void executeAdhocActivityRejectsDisabledActivity() {
    loginAs(USER_ID, "admin");
    stubInstance();
    stubAdhocSubProcess();
    when(runtimeService.getEnabledActivitiesFromAdhocSubProcess(ADHOC_EXECUTION_ID))
        .thenReturn(List.of());

    FlowableDtos.AdhocExecuteRequest req = new FlowableDtos.AdhocExecuteRequest();
    req.setActivityId("taskX");

    assertThatThrownBy(() -> service.executeAdhocActivity(INSTANCE_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不在特设子流程的可执行列表中");
    verify(runtimeService, never()).executeActivityInAdhocSubProcess(anyString(), anyString());
  }

  @Test
  void executeAdhocActivityRunsEnabledActivity() {
    loginAs(USER_ID, "admin");
    stubInstance();
    stubAdhocSubProcess();
    org.flowable.bpmn.model.UserTask taskA = new org.flowable.bpmn.model.UserTask();
    taskA.setId("taskA");
    when(runtimeService.getEnabledActivitiesFromAdhocSubProcess(ADHOC_EXECUTION_ID))
        .thenReturn(List.of(taskA));

    FlowableDtos.AdhocExecuteRequest req = new FlowableDtos.AdhocExecuteRequest();
    req.setActivityId("taskA");

    FlowableDtos.AdhocOperationResponse resp = service.executeAdhocActivity(INSTANCE_ID, req);

    verify(runtimeService).executeActivityInAdhocSubProcess(ADHOC_EXECUTION_ID, "taskA");
    assertThat(resp.getActivityId()).isEqualTo("taskA");
    assertThat(resp.getAdhocActivityId()).isEqualTo("adhoc");
  }

  @Test
  void completeAdhocSubProcessRejectsRunningChildren() {
    loginAs(USER_ID, "admin");
    stubInstance();
    stubAdhocSubProcess();
    // 追加一个未完成的子活动实例，模拟“之前执行的任务还没处理完”
    ActivityInstanceQuery activityQuery = runtimeService.createActivityInstanceQuery();
    ActivityInstance child = mock(ActivityInstance.class);
    when(child.getActivityId()).thenReturn("adhocB");
    ActivityInstance adhoc = mock(ActivityInstance.class);
    when(adhoc.getActivityId()).thenReturn("adhoc");
    when(activityQuery.list()).thenReturn(List.of(adhoc, child));

    assertThatThrownBy(() -> service.completeAdhocSubProcess(INSTANCE_ID))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("还有未完成的活动");
    verify(runtimeService, never()).completeAdhocSubProcess(anyString());
  }

  @Test
  void completeAdhocSubProcessCallsEngine() {
    loginAs(USER_ID, "admin");
    stubInstance();
    stubAdhocSubProcess();

    FlowableDtos.AdhocOperationResponse resp = service.completeAdhocSubProcess(INSTANCE_ID);

    verify(runtimeService).completeAdhocSubProcess(ADHOC_EXECUTION_ID);
    assertThat(resp.getAdhocActivityId()).isEqualTo("adhoc");
    assertThat(resp.getActivityId()).isNull();
  }

  @Test
  void moveUsesCurrentActivityAsSourceWhenNotSpecified() {
    stubInstance();
    stubActiveActivity(List.of(ACT_ID));
    stubModelXml("<definitions/>");

    ChangeActivityStateBuilder builder = stubMoveBuilder();
    FlowableDtos.MoveRequest req = new FlowableDtos.MoveRequest();
    req.setTargetActivityId("end");

    FlowableDtos.MoveResponse resp = service.move(INSTANCE_ID, req);

    verify(builder).moveActivityIdTo(ACT_ID, "end");
    assertThat(resp.getSourceActivityId()).isEqualTo(ACT_ID);
    assertThat(resp.getTargetActivityId()).isEqualTo("end");
  }

  @Test
  void moveRejectsAmbiguousSource() {
    stubInstance();
    stubActiveActivity(List.of("a1", "a2"));
    stubModelXml("<definitions/>");

    FlowableDtos.MoveRequest req = new FlowableDtos.MoveRequest();
    req.setTargetActivityId("end");

    assertThatThrownBy(() -> service.move(INSTANCE_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("多个活动节点");
  }

  @Test
  void moveRejectsBlankTarget() {
    stubInstance();

    FlowableDtos.MoveRequest req = new FlowableDtos.MoveRequest();

    assertThatThrownBy(() -> service.move(INSTANCE_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("目标节点不能为空");
  }

  @Test
  void addAssistSkipsAssigneeAndDuplicates() {
    stubActiveTask();
    FlowableDtos.AssistRequest req = new FlowableDtos.AssistRequest();
    req.setUserIds(List.of(USER_ID, "7", "7", "8"));

    FlowableDtos.AssistResponse resp = service.addAssistUsers(TASK_ID, req);

    verify(taskService, never()).addUserIdentityLink(eq(TASK_ID), eq(USER_ID), anyString());
    verify(taskService).addUserIdentityLink(TASK_ID, "7", "candidate");
    verify(taskService).addUserIdentityLink(TASK_ID, "8", "candidate");
    assertThat(resp.getTaskId()).isEqualTo(TASK_ID);
  }

  @Test
  void transferRejectsWhenNotAssignee() {
    loginAs(USER_ID, "user");
    stubActiveTaskAs("other-user");

    FlowableDtos.TransferRequest req = new FlowableDtos.TransferRequest();
    req.setTargetUserId("9");

    assertThatThrownBy(() -> service.transfer(TASK_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("仅当前办理人或管理员可转办");
    verify(taskService, never()).setAssignee(anyString(), anyString());
  }

  @Test
  void transferRejectsSameUser() {
    stubActiveTask();

    FlowableDtos.TransferRequest req = new FlowableDtos.TransferRequest();
    req.setTargetUserId(USER_ID);

    assertThatThrownBy(() -> service.transfer(TASK_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("与当前办理人相同");
  }

  @Test
  void transferChangesAssignee() {
    stubActiveTask();

    FlowableDtos.TransferRequest req = new FlowableDtos.TransferRequest();
    req.setTargetUserId("9");

    FlowableDtos.TransferResponse resp = service.transfer(TASK_ID, req);

    verify(taskService).setAssignee(TASK_ID, "9");
    assertThat(resp.getFromUserId()).isEqualTo(USER_ID);
    assertThat(resp.getToUserId()).isEqualTo("9");
  }

  // ============================================================
  //  测试桩
  // ============================================================

  /** 流程实例查询桩：返回一个存在的运行态实例。 */
  private void stubInstance() {
    ProcessInstance instance = mock(ProcessInstance.class);
    when(instance.getId()).thenReturn(INSTANCE_ID);
    when(instance.getProcessDefinitionId()).thenReturn(DEF_ID);
    ProcessInstanceQuery instanceQuery = mock(ProcessInstanceQuery.class);
    when(runtimeService.createProcessInstanceQuery()).thenReturn(instanceQuery);
    when(instanceQuery.processInstanceId(anyString())).thenReturn(instanceQuery);
    when(instanceQuery.singleResult()).thenReturn(instance);
  }

  /** 流程实例查询桩：实例不存在（singleResult 返回 null）。 */
  private void stubMissingInstance() {
    ProcessInstanceQuery instanceQuery = mock(ProcessInstanceQuery.class);
    when(runtimeService.createProcessInstanceQuery()).thenReturn(instanceQuery);
    when(instanceQuery.processInstanceId(anyString())).thenReturn(instanceQuery);
    when(instanceQuery.singleResult()).thenReturn(null);
  }

  /** 特设子流程查询桩：活动实例返回 adhoc 节点，执行实例返回其子执行 ID（引擎要求传子执行 ID）。 */
  private void stubAdhocSubProcess() {
    ActivityInstanceQuery activityQuery = mock(ActivityInstanceQuery.class);
    when(runtimeService.createActivityInstanceQuery()).thenReturn(activityQuery);
    when(activityQuery.processInstanceId(anyString())).thenReturn(activityQuery);
    when(activityQuery.unfinished()).thenReturn(activityQuery);
    when(activityQuery.activityType("adhocSubProcess")).thenReturn(activityQuery);
    ActivityInstance adhoc = mock(ActivityInstance.class);
    when(adhoc.getActivityId()).thenReturn("adhoc");
    when(activityQuery.list()).thenReturn(List.of(adhoc));

    Execution adhocExecution = mock(Execution.class);
    when(adhocExecution.getId()).thenReturn(ADHOC_EXECUTION_ID);
    when(adhocExecution.getActivityId()).thenReturn("adhoc");
    ExecutionQuery executionQuery = mock(ExecutionQuery.class);
    when(runtimeService.createExecutionQuery()).thenReturn(executionQuery);
    when(executionQuery.processInstanceId(anyString())).thenReturn(executionQuery);
    when(executionQuery.activityId(anyString())).thenReturn(executionQuery);
    when(executionQuery.list()).thenReturn(List.of(adhocExecution));
  }

  /** 活动实例查询桩：任何 activityType 都返回空列表（表示不在特设子流程中）。 */
  private void stubActivityTypeEmpty() {
    ActivityInstanceQuery activityQuery = mock(ActivityInstanceQuery.class);
    when(runtimeService.createActivityInstanceQuery()).thenReturn(activityQuery);
    when(activityQuery.processInstanceId(anyString())).thenReturn(activityQuery);
    when(activityQuery.unfinished()).thenReturn(activityQuery);
    when(activityQuery.activityType(anyString())).thenReturn(activityQuery);
    when(activityQuery.list()).thenReturn(List.of());
  }

  /** 接收任务查询桩：按 activityType=receiveTask 返回指定活动 ID。 */
  private void stubReceiveActivities(List<String> activityIds) {
    ActivityInstanceQuery activityQuery = mock(ActivityInstanceQuery.class);
    when(runtimeService.createActivityInstanceQuery()).thenReturn(activityQuery);
    when(activityQuery.processInstanceId(anyString())).thenReturn(activityQuery);
    when(activityQuery.unfinished()).thenReturn(activityQuery);
    when(activityQuery.activityType("receiveTask")).thenReturn(activityQuery);
    List<ActivityInstance> activities = new java.util.ArrayList<>();
    for (String id : activityIds) {
      ActivityInstance a = mock(ActivityInstance.class);
      when(a.getActivityId()).thenReturn(id);
      activities.add(a);
    }
    when(activityQuery.list()).thenReturn(activities);
  }

  /** 执行实例查询桩：每次查询依次返回一个执行实例，执行 ID 按传入顺序给出。 */
  private void stubExecution(String... executionIds) {
    ExecutionQuery executionQuery = mock(org.flowable.engine.runtime.ExecutionQuery.class);
    when(runtimeService.createExecutionQuery()).thenReturn(executionQuery);
    when(executionQuery.processInstanceId(anyString())).thenReturn(executionQuery);
    when(executionQuery.activityId(anyString())).thenReturn(executionQuery);
    List<List<Execution>> answers = new java.util.ArrayList<>();
    for (String id : executionIds) {
      Execution e = mock(Execution.class);
      when(e.getId()).thenReturn(id);
      List<Execution> single = new java.util.ArrayList<>();
      single.add(e);
      answers.add(single);
    }
    when(executionQuery.list())
        .thenReturn(answers.get(0), answers.subList(1, answers.size()).toArray(new List[0]));
  }

  private void stubStarter(String startUserId) {
    org.flowable.engine.history.HistoricProcessInstance historic =
        mock(org.flowable.engine.history.HistoricProcessInstance.class);
    when(historic.getStartUserId()).thenReturn(startUserId);
    org.flowable.engine.history.HistoricProcessInstanceQuery query =
        mock(org.flowable.engine.history.HistoricProcessInstanceQuery.class);
    when(historyService.createHistoricProcessInstanceQuery()).thenReturn(query);
    when(query.processInstanceId(anyString())).thenReturn(query);
    when(query.singleResult()).thenReturn(historic);
  }

  private void stubActiveActivity(List<String> ids) {
    ActivityInstanceQuery activityQuery = mock(ActivityInstanceQuery.class);
    when(runtimeService.createActivityInstanceQuery()).thenReturn(activityQuery);
    when(activityQuery.processInstanceId(anyString())).thenReturn(activityQuery);
    when(activityQuery.unfinished()).thenReturn(activityQuery);
    // 先建好 ActivityInstance 桩再整体 when(...)，避免在 when() 参数里嵌套 mock 触发 UnfinishedStubbing
    List<ActivityInstance> activities = new java.util.ArrayList<>();
    for (String id : ids) {
      ActivityInstance a = mock(ActivityInstance.class);
      when(a.getActivityId()).thenReturn(id);
      when(a.getActivityName()).thenReturn(id);
      activities.add(a);
    }
    when(activityQuery.list()).thenReturn(activities);
  }

  private void stubModelXml(String xml) {
    ProcessDefinitionQuery defQuery = mock(ProcessDefinitionQuery.class);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(defQuery);
    when(defQuery.processDefinitionId(anyString())).thenReturn(defQuery);
    ProcessDefinition definition = mock(ProcessDefinition.class);
    when(definition.getKey()).thenReturn(DEF_KEY);
    when(defQuery.singleResult()).thenReturn(definition);
    when(repositoryService.getProcessModel(anyString()))
        .thenAnswer(
            inv ->
                new java.io.ByteArrayInputStream(
                    xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }

  private ChangeActivityStateBuilder stubMoveBuilder() {
    ChangeActivityStateBuilder builder = mock(ChangeActivityStateBuilder.class);
    when(runtimeService.createChangeActivityStateBuilder()).thenReturn(builder);
    when(builder.processInstanceId(anyString())).thenReturn(builder);
    when(builder.moveActivityIdTo(anyString(), anyString())).thenReturn(builder);
    return builder;
  }

  /** 构造指定办理人的活动任务。 */
  private void stubActiveTaskAs(String assignee) {
    stubActiveTask(assignee);
  }

  /** 构造“当前 admin 用户是办理人”的活动任务，并接好审批流程所需的全部查询桩。 */
  private void stubActiveTask() {
    stubActiveTask(USER_ID);
  }

  private void stubActiveTask(String assignee) {
    TaskEntityImpl task = new TaskEntityImpl();
    task.setId(TASK_ID);
    task.setTaskDefinitionKey(ACT_ID);
    task.setProcessInstanceId(INSTANCE_ID);
    task.setProcessDefinitionId(DEF_ID);
    task.setAssignee(assignee);

    TaskQuery query = mock(TaskQuery.class);
    when(taskService.createTaskQuery()).thenReturn(query);
    when(query.taskId(anyString())).thenReturn(query);
    when(query.singleResult()).thenReturn(task);

    ProcessDefinitionQuery defQuery = mock(ProcessDefinitionQuery.class);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(defQuery);
    when(defQuery.processDefinitionId(anyString())).thenReturn(defQuery);
    ProcessDefinition definition = mock(ProcessDefinition.class);
    when(definition.getKey()).thenReturn(DEF_KEY);
    when(defQuery.singleResult()).thenReturn(definition);

    ProcessInstance instance = mock(ProcessInstance.class);
    when(instance.getId()).thenReturn(INSTANCE_ID);
    ProcessInstanceQuery instanceQuery = mock(ProcessInstanceQuery.class);
    when(runtimeService.createProcessInstanceQuery()).thenReturn(instanceQuery);
    when(instanceQuery.processInstanceId(anyString())).thenReturn(instanceQuery);
    when(instanceQuery.singleResult()).thenReturn(instance);

    ActivityInstanceQuery activityQuery = mock(ActivityInstanceQuery.class);
    when(runtimeService.createActivityInstanceQuery()).thenReturn(activityQuery);
    when(activityQuery.processInstanceId(anyString())).thenReturn(activityQuery);
    when(activityQuery.unfinished()).thenReturn(activityQuery);
    ActivityInstance activity = mock(ActivityInstance.class);
    when(activity.getActivityId()).thenReturn(ACT_ID);
    when(activity.getActivityName()).thenReturn("审批");
    when(activityQuery.list()).thenReturn(List.of(activity));
  }

  // ============================================================
  //  任务多条件过滤
  // ============================================================

  @Test
  @DisplayName("任务列表：无任何条件时不调用过滤方法，返回全部")
  void listTasksWithoutFilter() {
    TaskQuery taskQuery = mock(TaskQuery.class);
    when(taskService.createTaskQuery()).thenReturn(taskQuery);
    when(taskQuery.orderByTaskCreateTime()).thenReturn(taskQuery);
    when(taskQuery.desc()).thenReturn(taskQuery);
    when(taskQuery.list()).thenReturn(List.of());

    service.listTasks(null, null, null, null, null);

    verify(taskQuery, never()).taskAssignee(anyString());
    verify(taskQuery, never()).taskCandidateUser(anyString());
    verify(taskQuery, never()).taskCandidateGroup(anyString());
    verify(taskQuery, never()).processInstanceId(anyString());
    verify(taskQuery, never()).processDefinitionKey(anyString());
  }

  @Test
  @DisplayName("任务列表：五个条件全部生效")
  void listTasksWithAllFilters() {
    TaskQuery taskQuery = mock(TaskQuery.class);
    when(taskService.createTaskQuery()).thenReturn(taskQuery);
    when(taskQuery.orderByTaskCreateTime()).thenReturn(taskQuery);
    when(taskQuery.desc()).thenReturn(taskQuery);
    when(taskQuery.taskAssignee(anyString())).thenReturn(taskQuery);
    when(taskQuery.taskCandidateUser(anyString())).thenReturn(taskQuery);
    when(taskQuery.taskCandidateGroup(anyString())).thenReturn(taskQuery);
    when(taskQuery.processInstanceId(anyString())).thenReturn(taskQuery);
    when(taskQuery.processDefinitionKey(anyString())).thenReturn(taskQuery);
    when(taskQuery.list()).thenReturn(List.of());

    service.listTasks("2", "3", "hr", INSTANCE_ID, DEF_KEY);

    verify(taskQuery).taskAssignee("2");
    verify(taskQuery).taskCandidateUser("3");
    verify(taskQuery).taskCandidateGroup("hr");
    verify(taskQuery).processInstanceId(INSTANCE_ID);
    verify(taskQuery).processDefinitionKey(DEF_KEY);
  }

  @Test
  @DisplayName("任务列表：空白条件被忽略，避免引擎抛 IllegalArgumentException")
  void listTasksIgnoresBlankFilters() {
    TaskQuery taskQuery = mock(TaskQuery.class);
    when(taskService.createTaskQuery()).thenReturn(taskQuery);
    when(taskQuery.orderByTaskCreateTime()).thenReturn(taskQuery);
    when(taskQuery.desc()).thenReturn(taskQuery);
    when(taskQuery.list()).thenReturn(List.of());

    service.listTasks("  ", "", null, " ", null);

    verify(taskQuery, never()).taskAssignee(anyString());
    verify(taskQuery, never()).taskCandidateUser(anyString());
    verify(taskQuery, never()).taskCandidateGroup(anyString());
    verify(taskQuery, never()).processInstanceId(anyString());
    verify(taskQuery, never()).processDefinitionKey(anyString());
  }

  // ============================================================
  //  删除流程定义 / 部署
  // ============================================================

  @Test
  @DisplayName("删除流程定义：无在跑实例时删除其部署")
  void deleteDefinitionWithoutRunningInstance() {
    ProcessDefinition definition = definition(DEF_ID, DEF_KEY, 1, "dep-1");
    ProcessDefinitionQuery processDefinitionQuery = mock(ProcessDefinitionQuery.class);
    ProcessInstanceQuery processInstanceQuery = mock(ProcessInstanceQuery.class);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(processDefinitionQuery);
    when(processDefinitionQuery.processDefinitionId(DEF_ID)).thenReturn(processDefinitionQuery);
    when(processDefinitionQuery.singleResult()).thenReturn(definition);
    when(runtimeService.createProcessInstanceQuery()).thenReturn(processInstanceQuery);
    when(processInstanceQuery.processDefinitionId(DEF_ID)).thenReturn(processInstanceQuery);
    when(processInstanceQuery.count()).thenReturn(0L);

    FlowableDtos.DeleteDefinitionResponse resp = service.deleteProcessDefinition(DEF_ID);

    assertTrue(resp.getDeleted());
    assertEquals(DEF_KEY, resp.getProcessKey());
    verify(repositoryService).deleteDeployment("dep-1", true);
  }

  @Test
  @DisplayName("删除流程定义：有在跑实例时拒绝删除")
  void deleteDefinitionRejectedWhenRunning() {
    ProcessDefinition definition = definition(DEF_ID, DEF_KEY, 1, "dep-1");
    ProcessDefinitionQuery processDefinitionQuery = mock(ProcessDefinitionQuery.class);
    ProcessInstanceQuery processInstanceQuery = mock(ProcessInstanceQuery.class);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(processDefinitionQuery);
    when(processDefinitionQuery.processDefinitionId(DEF_ID)).thenReturn(processDefinitionQuery);
    when(processDefinitionQuery.singleResult()).thenReturn(definition);
    when(runtimeService.createProcessInstanceQuery()).thenReturn(processInstanceQuery);
    when(processInstanceQuery.processDefinitionId(DEF_ID)).thenReturn(processInstanceQuery);
    when(processInstanceQuery.count()).thenReturn(2L);

    BusinessException ex =
        assertThrows(BusinessException.class, () -> service.deleteProcessDefinition(DEF_ID));

    assertEquals(400, ex.getCode());
    assertTrue(ex.getMessage().contains("2"));
    verify(repositoryService, never()).deleteDeployment(anyString(), anyBoolean());
  }

  @Test
  @DisplayName("删除流程定义：定义不存在返回 404")
  void deleteDefinitionNotFound() {
    ProcessDefinitionQuery processDefinitionQuery = mock(ProcessDefinitionQuery.class);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(processDefinitionQuery);
    when(processDefinitionQuery.processDefinitionId(DEF_ID)).thenReturn(processDefinitionQuery);
    when(processDefinitionQuery.singleResult()).thenReturn(null);

    BusinessException ex =
        assertThrows(BusinessException.class, () -> service.deleteProcessDefinition(DEF_ID));

    assertEquals(404, ex.getCode());
  }

  @Test
  @DisplayName("删除部署：部署不存在返回 404")
  void deleteDeploymentNotFound() {
    DeploymentQuery deploymentQuery = mock(DeploymentQuery.class);
    when(repositoryService.createDeploymentQuery()).thenReturn(deploymentQuery);
    when(deploymentQuery.deploymentId("dep-9")).thenReturn(deploymentQuery);
    when(deploymentQuery.singleResult()).thenReturn(null);

    BusinessException ex =
        assertThrows(BusinessException.class, () -> service.deleteDeployment("dep-9"));

    assertEquals(404, ex.getCode());
  }

  @Test
  @DisplayName("删除部署：任一版本有在跑实例时拒绝")
  void deleteDeploymentRejectedWhenRunning() {
    DeploymentQuery deploymentQuery = mock(DeploymentQuery.class);
    ProcessDefinitionQuery processDefinitionQuery = mock(ProcessDefinitionQuery.class);
    ProcessInstanceQuery processInstanceQuery = mock(ProcessInstanceQuery.class);
    when(repositoryService.createDeploymentQuery()).thenReturn(deploymentQuery);
    when(deploymentQuery.deploymentId("dep-1")).thenReturn(deploymentQuery);
    Deployment deployment = deployment();
    when(deploymentQuery.singleResult()).thenReturn(deployment);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(processDefinitionQuery);
    when(processDefinitionQuery.deploymentId("dep-1")).thenReturn(processDefinitionQuery);
    ProcessDefinition v1 = definition("d1", DEF_KEY, 1, "dep-1");
    ProcessDefinition v2 = definition("d2", DEF_KEY, 2, "dep-1");
    when(processDefinitionQuery.list()).thenReturn(List.of(v1, v2));
    when(runtimeService.createProcessInstanceQuery()).thenReturn(processInstanceQuery);
    when(processInstanceQuery.processDefinitionId(anyString())).thenReturn(processInstanceQuery);
    when(processInstanceQuery.count()).thenReturn(0L, 1L);

    BusinessException ex =
        assertThrows(BusinessException.class, () -> service.deleteDeployment("dep-1"));

    assertEquals(400, ex.getCode());
    verify(repositoryService, never()).deleteDeployment(anyString(), anyBoolean());
  }

  @Test
  @DisplayName("删除部署：无在跑实例时删除并返回定义数")
  void deleteDeploymentSucceeds() {
    DeploymentQuery deploymentQuery = mock(DeploymentQuery.class);
    ProcessDefinitionQuery processDefinitionQuery = mock(ProcessDefinitionQuery.class);
    ProcessInstanceQuery processInstanceQuery = mock(ProcessInstanceQuery.class);
    when(repositoryService.createDeploymentQuery()).thenReturn(deploymentQuery);
    when(deploymentQuery.deploymentId("dep-1")).thenReturn(deploymentQuery);
    Deployment deployment = deployment();
    when(deploymentQuery.singleResult()).thenReturn(deployment);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(processDefinitionQuery);
    when(processDefinitionQuery.deploymentId("dep-1")).thenReturn(processDefinitionQuery);
    ProcessDefinition v1 = definition("d1", DEF_KEY, 1, "dep-1");
    ProcessDefinition v2 = definition("d2", DEF_KEY, 2, "dep-1");
    when(processDefinitionQuery.list()).thenReturn(List.of(v1, v2));
    when(runtimeService.createProcessInstanceQuery()).thenReturn(processInstanceQuery);
    when(processInstanceQuery.processDefinitionId(anyString())).thenReturn(processInstanceQuery);
    when(processInstanceQuery.count()).thenReturn(0L);

    FlowableDtos.DeleteDeploymentResponse resp = service.deleteDeployment("dep-1");

    assertTrue(resp.getDeleted());
    assertEquals(2, resp.getDeletedDefinitionCount());
    verify(repositoryService).deleteDeployment("dep-1", true);
  }

  /** 构造流程定义 mock。 */
  private static ProcessDefinition definition(
      String id, String key, int version, String deploymentId) {
    ProcessDefinition definition = mock(ProcessDefinition.class);
    when(definition.getId()).thenReturn(id);
    when(definition.getKey()).thenReturn(key);
    when(definition.getVersion()).thenReturn(version);
    when(definition.getDeploymentId()).thenReturn(deploymentId);
    return definition;
  }

  /** 构造部署 mock。 */
  private static Deployment deployment() {
    Deployment deployment = mock(Deployment.class);
    when(deployment.getId()).thenReturn("dep-1");
    when(deployment.getName()).thenReturn("请假流程");
    return deployment;
  }

  // ============================================================
  //  部署 / 发起：会签完全由 BPMN 定义
  // ============================================================

  /** 单节点 BPMN（无会签）。 */
  private static final String PLAIN_BPMN =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:flowable="http://flowable.org/bpmn"
                   targetNamespace="http://llmai.com/flowable">
        <process id="leaveRequest" name="请假申请" isExecutable="true">
          <startEvent id="start"/>
          <sequenceFlow id="f1" sourceRef="start" targetRef="approve"/>
          <userTask id="approve" name="审批"/>
          <sequenceFlow id="f2" sourceRef="approve" targetRef="end"/>
          <endEvent id="end"/>
        </process>
      </definitions>
      """;

  @Test
  @DisplayName("部署时原样使用前端 BPMN：会签定义不被平台改写")
  void deployKeepsBpmnMultiInstanceAsIs() {
    Deployment deployment = deployment();
    org.flowable.engine.repository.DeploymentBuilder builder =
        mock(org.flowable.engine.repository.DeploymentBuilder.class);
    when(repositoryService.createDeployment()).thenReturn(builder);
    when(builder.name("请假申请")).thenReturn(builder);
    ArgumentCaptor<String> xml = ArgumentCaptor.forClass(String.class);
    when(builder.addString(anyString(), xml.capture())).thenReturn(builder);
    when(builder.deploy()).thenReturn(deployment);

    FlowableDtos.DeployRequest req = new FlowableDtos.DeployRequest();
    req.setXml(PLAIN_BPMN);
    req.setProcessKey(DEF_KEY);
    req.setProcessName("请假申请");
    service.deploy(req);

    // 无会签节点时部署的 XML 与传入完全一致（仅流程名写入不影响原文）
    assertThat(xml.getValue()).isEqualTo(PLAIN_BPMN);
    verify(repositoryService, never()).getProcessModel(anyString());
  }

  @Test
  @DisplayName("部署时会签节点缺少 assignee 的 XML 被自动补全后落库")
  void deployPatchesMissingAssigneeOnCounterSignNode() {
    String counterSignBpmnWithoutAssignee =
        PLAIN_BPMN.replace(
            "<userTask id=\"approve\" name=\"审批\"/>",
            "<userTask id=\"approve\" name=\"审批\">"
                + "<multiInstanceLoopCharacteristics isSequential=\"false\" "
                + "flowable:collection=\"${countersignApprovers}\" flowable:elementVariable=\"assignee\"/>"
                + "</userTask>");
    Deployment deployment = deployment();
    org.flowable.engine.repository.DeploymentBuilder builder =
        mock(org.flowable.engine.repository.DeploymentBuilder.class);
    when(repositoryService.createDeployment()).thenReturn(builder);
    when(builder.name("请假申请")).thenReturn(builder);
    ArgumentCaptor<String> deployed = ArgumentCaptor.forClass(String.class);
    when(builder.addString(anyString(), deployed.capture())).thenReturn(builder);
    when(builder.deploy()).thenReturn(deployment);

    FlowableDtos.DeployRequest req = new FlowableDtos.DeployRequest();
    req.setXml(counterSignBpmnWithoutAssignee);
    req.setProcessKey(DEF_KEY);
    req.setProcessName("请假申请");
    service.deploy(req);

    // 落库的 XML 已补上 assignee=${assignee}，否则会签子任务无人可办
    assertThat(deployed.getValue()).contains("flowable:assignee=\"${assignee}\"");
    assertThat(deployed.getValue()).contains("flowable:collection=\"${countersignApprovers}\"");
  }

  @Test
  @DisplayName("发起流程按 BPMN 的 collection 变量名写入会签人")
  void startWritesCountersignersByBpmnVariableName() {
    String counterSignBpmn =
        PLAIN_BPMN.replace(
            "<userTask id=\"approve\" name=\"审批\"/>",
            "<userTask id=\"approve\" name=\"审批\" flowable:assignee=\"${assignee}\">"
                + "<multiInstanceLoopCharacteristics isSequential=\"false\" "
                + "flowable:collection=\"${countersignApprovers}\" flowable:elementVariable=\"assignee\"/>"
                + "</userTask>");
    ProcessDefinitionQuery defQuery = mock(ProcessDefinitionQuery.class);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(defQuery);
    when(defQuery.processDefinitionKey(DEF_KEY)).thenReturn(defQuery);
    when(defQuery.latestVersion()).thenReturn(defQuery);
    ProcessDefinition definition = mock(ProcessDefinition.class);
    when(definition.getKey()).thenReturn(DEF_KEY);
    when(definition.getId()).thenReturn(DEF_ID);
    when(defQuery.singleResult()).thenReturn(definition);
    when(repositoryService.getProcessModel(anyString()))
        .thenAnswer(
            inv ->
                new java.io.ByteArrayInputStream(
                    counterSignBpmn.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

    com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity config =
        new com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity();
    config.setProcessDefinitionKey(DEF_KEY);
    config.setActivityId("approve");
    config.setMultiInstanceAssignees("5,6");
    when(nodeConfigMapper.selectByNodeKey(DEF_KEY, "approve")).thenReturn(config);

    org.flowable.engine.runtime.ProcessInstanceBuilder builder =
        mock(org.flowable.engine.runtime.ProcessInstanceBuilder.class);
    when(runtimeService.createProcessInstanceBuilder()).thenReturn(builder);
    when(builder.processDefinitionKey(anyString())).thenReturn(builder);
    when(builder.businessKey(anyString())).thenReturn(builder);
    org.flowable.engine.runtime.ProcessInstance instance =
        mock(org.flowable.engine.runtime.ProcessInstance.class);
    when(instance.getId()).thenReturn(INSTANCE_ID);
    when(instance.getProcessDefinitionId()).thenReturn(DEF_ID);
    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> vars = ArgumentCaptor.forClass(Map.class);
    when(builder.variables(vars.capture())).thenReturn(builder);
    when(builder.start()).thenReturn(instance);
    stubActiveActivity(List.of());

    FlowableDtos.StartProcessRequest req = new FlowableDtos.StartProcessRequest();
    req.setProcessKey(DEF_KEY);
    req.setBusinessKey("leave-1");
    service.startProcess(req);

    assertThat(vars.getValue()).containsEntry("countersignApprovers", List.of("5", "6"));
    assertThat(vars.getValue()).doesNotContainKey("miAssignees_approve");
  }

  /** 注入 JWT 登录态：user_id + username + roles（与 llmai-auth JwtService 签发口径一致）。 */
  private static void loginAs(String userId, String... roles) {
    Map<String, Object> claims = new HashMap<>();
    claims.put("user_id", userId);
    claims.put("username", "tester");
    claims.put("roles", List.of(roles));
    Jwt jwt =
        Jwt.withTokenValue("test-token")
            .header("alg", "HS256")
            .claims(c -> c.putAll(claims))
            .subject(userId)
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(3600))
            .build();
    JwtAuthenticationToken token = new JwtAuthenticationToken(jwt);
    token.setAuthenticated(true);
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @Test
  void listProcessInstancesMapsFieldsAndClampsPageSize() {
    org.flowable.engine.history.HistoricProcessInstanceQuery query =
        mock(org.flowable.engine.history.HistoricProcessInstanceQuery.class);
    when(historyService.createHistoricProcessInstanceQuery()).thenReturn(query);
    when(query.count()).thenReturn(1L);
    when(query.orderByProcessInstanceStartTime()).thenReturn(query);
    when(query.desc()).thenReturn(query);
    when(query.processDefinitionKey(anyString())).thenReturn(query);
    org.flowable.engine.history.HistoricProcessInstance historic =
        mock(org.flowable.engine.history.HistoricProcessInstance.class);
    when(historic.getId()).thenReturn("i-1");
    when(historic.getProcessDefinitionName()).thenReturn("离职审批");
    when(historic.getProcessDefinitionKey()).thenReturn("resign");
    when(historic.getProcessDefinitionVersion()).thenReturn(2);
    when(historic.getBusinessKey()).thenReturn("RES-1");
    when(historic.getEndTime()).thenReturn(new java.util.Date());
    when(query.listPage(0, 100)).thenReturn(List.of(historic));

    var response = service.listProcessInstances("resign", null, 0, 1000);

    assertThat(response.getTotal()).isEqualTo(1);
    assertThat(response.getItems()).hasSize(1);
    var item = response.getItems().get(0);
    assertThat(item.getProcessDefinitionName()).isEqualTo("离职审批");
    assertThat(item.getStatus()).isEqualTo("已完成");
    verify(query).processDefinitionKey("resign");
    verify(query).listPage(0, 100);
  }

  @Test
  void listProcessInstancesMarksRunningInstance() {
    org.flowable.engine.history.HistoricProcessInstanceQuery query =
        mock(org.flowable.engine.history.HistoricProcessInstanceQuery.class);
    when(historyService.createHistoricProcessInstanceQuery()).thenReturn(query);
    when(query.count()).thenReturn(1L);
    when(query.orderByProcessInstanceStartTime()).thenReturn(query);
    when(query.desc()).thenReturn(query);
    org.flowable.engine.history.HistoricProcessInstance historic =
        mock(org.flowable.engine.history.HistoricProcessInstance.class);
    when(query.listPage(0, 20)).thenReturn(List.of(historic));

    var response = service.listProcessInstances(null, null, 1, 20);

    assertThat(response.getItems().get(0).getStatus()).isEqualTo("进行中");
  }
}
