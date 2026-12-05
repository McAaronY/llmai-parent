package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableCcRecordEntity;
import com.yangyun.llmai.flowable.mapper.FlowableCcRecordMapper;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.repository.ProcessDefinitionQuery;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.engine.runtime.ProcessInstanceQuery;
import org.flowable.task.api.Task;
import org.flowable.task.api.TaskQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * CcService 单元测试：抄送创建（跳过自己、去重、重复插入幂等）、标记已读权限、实例不存在拒绝。
 *
 * <p>引擎与 Mapper 全部 mock；登录态用真实 Jwt 注入 SecurityContext。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CcServiceTest {

  private static final String INSTANCE_ID = "pi-1";
  private static final String DEF_ID = "leaveApproval:1:100";
  private static final String DEF_KEY = "leaveApproval";
  private static final String TASK_ID = "tsk-1";
  private static final String USER_ID = "42";

  @Mock private ProcessEngine processEngine;
  @Mock private RuntimeService runtimeService;
  @Mock private TaskService taskService;
  @Mock private RepositoryService repositoryService;
  @Mock private FlowableCcRecordMapper ccRecordMapper;

  private CcService service;

  @BeforeEach
  void setUp() {
    service = new CcService(processEngine, ccRecordMapper);
    when(processEngine.getRuntimeService()).thenReturn(runtimeService);
    when(processEngine.getTaskService()).thenReturn(taskService);
    when(processEngine.getRepositoryService()).thenReturn(repositoryService);
    loginAs(USER_ID);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void createSkipsSelfAndInsertsReceivers() {
    stubInstance();
    FlowableDtos.CcRequest req = new FlowableDtos.CcRequest();
    req.setReceiverIds(List.of(USER_ID, "7", " 7 ", "8"));
    req.setContent("  请知悉  ");

    FlowableDtos.CcCreateResponse resp = service.create(INSTANCE_ID, req);

    ArgumentCaptor<FlowableCcRecordEntity> captor =
        ArgumentCaptor.forClass(FlowableCcRecordEntity.class);
    verify(ccRecordMapper, org.mockito.Mockito.times(2)).insert(captor.capture());
    assertThat(captor.getAllValues())
        .extracting(FlowableCcRecordEntity::getReceiverId)
        .containsExactly("7", "8");
    assertThat(captor.getAllValues())
        .allSatisfy(
            e -> {
              assertThat(e.getProcessDefinitionKey()).isEqualTo(DEF_KEY);
              assertThat(e.getSenderId()).isEqualTo(USER_ID);
              assertThat(e.getContent()).isEqualTo("请知悉");
              assertThat(e.getReadStatus()).isZero();
            });
    assertThat(resp.getCreated()).hasSize(2);
  }

  @Test
  void createRejectsWhenOnlySelf() {
    stubInstance();
    FlowableDtos.CcRequest req = new FlowableDtos.CcRequest();
    req.setReceiverIds(List.of(USER_ID));

    assertThatThrownBy(() -> service.create(INSTANCE_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不能为空");
  }

  @Test
  void createRejectsMissingInstance() {
    stubMissingInstance();
    FlowableDtos.CcRequest req = new FlowableDtos.CcRequest();
    req.setReceiverIds(List.of("7"));

    assertThatThrownBy(() -> service.create(INSTANCE_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("流程实例不存在");
    verify(ccRecordMapper, never()).insert(any(FlowableCcRecordEntity.class));
  }

  @Test
  void createWithTaskIdValidatesTaskBelongsToInstance() {
    stubInstance();
    Task task = mock(Task.class);
    when(task.getProcessInstanceId()).thenReturn("other-pi");
    stubTaskQuery(task);
    FlowableDtos.CcRequest req = new FlowableDtos.CcRequest();
    req.setReceiverIds(List.of("7"));
    req.setTaskId(TASK_ID);

    assertThatThrownBy(() -> service.create(INSTANCE_ID, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("任务不属于该流程实例");
  }

  @Test
  void createIsIdempotentOnDuplicateKey() {
    stubInstance();
    when(ccRecordMapper.insert(any(FlowableCcRecordEntity.class)))
        .thenThrow(new DuplicateKeyException("uk_flowable_cc_records"));
    // 先查未命中（模拟并发），插入撞唯一键后按幂等跳过
    when(ccRecordMapper.selectOne(any())).thenReturn(null);
    FlowableDtos.CcRequest req = new FlowableDtos.CcRequest();
    req.setReceiverIds(List.of("7"));

    FlowableDtos.CcCreateResponse resp = service.create(INSTANCE_ID, req);

    assertThat(resp.getCreated()).isEmpty();
    assertThat(resp.getSkipped()).isEqualTo(1);
  }

  @Test
  void createSkipsExistingRecordBeforeInsert() {
    stubInstance();
    // 流程级抄送 task_id 为 NULL，MySQL 唯一索引不约束 NULL，必须靠先查去重
    FlowableCcRecordEntity existing = new FlowableCcRecordEntity();
    existing.setId(9L);
    existing.setReceiverId("7");
    existing.setReadStatus(0);
    when(ccRecordMapper.selectOne(any())).thenReturn(existing);
    FlowableDtos.CcRequest req = new FlowableDtos.CcRequest();
    req.setReceiverIds(List.of("7"));

    FlowableDtos.CcCreateResponse resp = service.create(INSTANCE_ID, req);

    verify(ccRecordMapper, never()).insert(any(FlowableCcRecordEntity.class));
    assertThat(resp.getCreated()).isEmpty();
    assertThat(resp.getSkipped()).isEqualTo(1);
  }

  @Test
  void markReadRejectsOtherReceiver() {
    FlowableCcRecordEntity entity = new FlowableCcRecordEntity();
    entity.setId(1L);
    entity.setReceiverId("7");
    entity.setReadStatus(0);
    when(ccRecordMapper.selectById(1L)).thenReturn(entity);

    assertThatThrownBy(() -> service.markRead(1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("无权标记他人抄送记录");
    verify(ccRecordMapper, never()).updateById(any(FlowableCcRecordEntity.class));
  }

  @Test
  void markReadUpdatesOwnRecord() {
    FlowableCcRecordEntity entity = new FlowableCcRecordEntity();
    entity.setId(1L);
    entity.setReceiverId(USER_ID);
    entity.setReadStatus(0);
    when(ccRecordMapper.selectById(1L)).thenReturn(entity);

    FlowableDtos.CcRecordResponse resp = service.markRead(1L);

    verify(ccRecordMapper).updateById(entity);
    assertThat(resp.getReadStatus()).isEqualTo(1);
    assertThat(resp.getReadAt()).isNotNull();
  }

  @Test
  void markReadRejectsMissingRecord() {
    when(ccRecordMapper.selectById(99L)).thenReturn(null);

    assertThatThrownBy(() -> service.markRead(99L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("抄送记录不存在");
  }

  // ============================================================
  //  测试桩
  // ============================================================

  private void stubInstance() {
    ProcessInstance instance = mock(ProcessInstance.class);
    when(instance.getProcessDefinitionId()).thenReturn(DEF_ID);
    ProcessInstanceQuery query = mock(ProcessInstanceQuery.class);
    when(runtimeService.createProcessInstanceQuery()).thenReturn(query);
    when(query.processInstanceId(any())).thenReturn(query);
    when(query.singleResult()).thenReturn(instance);

    ProcessDefinitionQuery defQuery = mock(ProcessDefinitionQuery.class);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(defQuery);
    when(defQuery.processDefinitionId(any())).thenReturn(defQuery);
    ProcessDefinition definition = mock(ProcessDefinition.class);
    when(definition.getKey()).thenReturn(DEF_KEY);
    when(defQuery.singleResult()).thenReturn(definition);
  }

  private void stubMissingInstance() {
    ProcessInstanceQuery query = mock(ProcessInstanceQuery.class);
    when(runtimeService.createProcessInstanceQuery()).thenReturn(query);
    when(query.processInstanceId(any())).thenReturn(query);
    when(query.singleResult()).thenReturn(null);
  }

  private void stubTaskQuery(Task task) {
    TaskQuery query = mock(TaskQuery.class);
    when(taskService.createTaskQuery()).thenReturn(query);
    when(query.taskId(any())).thenReturn(query);
    when(query.singleResult()).thenReturn(task);
  }

  /** 注入 JWT 登录态（与 llmai-auth 签发口径一致）。 */
  private static void loginAs(String userId) {
    Map<String, Object> claims = new HashMap<>();
    claims.put("user_id", userId);
    claims.put("username", "tester");
    claims.put("roles", List.of("user"));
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
