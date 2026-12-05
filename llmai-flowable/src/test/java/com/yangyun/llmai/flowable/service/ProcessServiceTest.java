package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.repository.ProcessDefinitionQuery;
import org.flowable.engine.runtime.ActivityInstance;
import org.flowable.engine.runtime.ActivityInstanceQuery;
import org.flowable.engine.runtime.ChangeActivityStateBuilder;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.engine.runtime.ProcessInstanceQuery;
import org.flowable.task.api.TaskQuery;
import org.flowable.task.service.impl.persistence.entity.TaskEntityImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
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
  @Mock private BpmnMultiInstanceInjector multiInstanceInjector;

  private ProcessService service;

  @BeforeEach
  void setUp() {
    service =
        new ProcessService(
            processEngine,
            new NodeConfigService(nodeConfigMapper),
            nodeConfigMapper,
            nodeEventMapper,
            multiInstanceInjector);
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
}
