package com.yangyun.llmai.flowable.listener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.service.NodeAssigneeService;
import java.util.List;
import org.flowable.bpmn.converter.BpmnXMLConverter;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.engine.RepositoryService;
import org.flowable.task.service.impl.persistence.entity.TaskEntityImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * ProcessEventListener 单测：聚焦「会签（多实例）节点不得被范围指派覆盖」。
 *
 * <p>缺陷场景：会签子任务创建时引擎尚未按 elementVariable 赋 assignee， 旧逻辑取 candidates.get(0)
 * 会把所有子任务都指派给第一个人，其他人拿不到任务。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ProcessEventListenerTest {

  private static final String DEF_ID = "csE2e:1:500";
  private static final String DEF_KEY = "csE2e";
  private static final String ACT_ID = "approve";
  private static final String INSTANCE_ID = "pi-1";

  /** 会签节点：collection=${assigneeList}，elementVariable=assignee。 */
  private static final String BPMN_COUNTER_SIGN =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:flowable="http://flowable.org/bpmn"
                   targetNamespace="http://llmai.com/flowable">
        <process id="csE2e" name="会签流程" isExecutable="true">
          <startEvent id="start"/>
          <sequenceFlow id="f1" sourceRef="start" targetRef="approve"/>
          <userTask id="approve" name="会签" flowable:assignee="${assignee}">
            <multiInstanceLoopCharacteristics isSequential="false"
                flowable:collection="${assigneeList}" flowable:elementVariable="assignee"/>
          </userTask>
          <sequenceFlow id="f2" sourceRef="approve" targetRef="end"/>
          <endEvent id="end"/>
        </process>
      </definitions>
      """;

  /** 普通单实例审批节点（用于对照：仍应走范围指派）。 */
  private static final String BPMN_SINGLE =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:flowable="http://flowable.org/bpmn"
                   targetNamespace="http://llmai.com/flowable">
        <process id="csE2e" name="会签流程" isExecutable="true">
          <startEvent id="start"/>
          <sequenceFlow id="f1" sourceRef="start" targetRef="approve"/>
          <userTask id="approve" name="审批"/>
          <sequenceFlow id="f2" sourceRef="approve" targetRef="end"/>
          <endEvent id="end"/>
        </process>
      </definitions>
      """;

  @Mock private JdbcTemplate jdbcTemplate;
  @Mock private RepositoryService repositoryService;
  @Mock private NodeAssigneeService nodeAssigneeService;

  private ProcessEventListener listener;

  @BeforeEach
  void setUp() {
    DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
    factory.registerSingleton("nodeAssigneeService", nodeAssigneeService);
    listener =
        new ProcessEventListener(
            jdbcTemplate,
            new ObjectMapper(),
            factory.getBeanProvider(NodeAssigneeService.class),
            false);
    listener.bindRepositoryService(repositoryService, null);
  }

  @Test
  @DisplayName("会签子任务不被范围指派覆盖：assignee 保持为空，交给 BPMN 循环变量")
  void counterSignTaskIsNotOverwrittenByRange() {
    stubDefinition(BPMN_COUNTER_SIGN);
    stubRangeConfig();

    TaskEntityImpl task = newTask();

    listener.onEvent(entityCreated(task));

    // 引擎随后按 elementVariable 赋值，监听器不得抢先写 candidates.get(0)
    assertThat(task.getAssignee()).isNull();
    verify(nodeAssigneeService, never()).resolveAssignees(anyString(), anyString());
  }

  @Test
  @DisplayName("非会签节点仍按范围指派第一候选")
  void singleInstanceTaskStillAssignedFromRange() {
    stubDefinition(BPMN_SINGLE);
    stubRangeConfig();

    TaskEntityImpl task = newTask();

    listener.onEvent(entityCreated(task));

    assertThat(task.getAssignee()).isEqualTo("2");
  }

  @Test
  @DisplayName("会签节点判断按节点 ID 命中：同定义下其它节点不受影响")
  void onlyCounterSignNodeSkipped() {
    stubDefinition(BPMN_COUNTER_SIGN);
    stubRangeConfig();

    TaskEntityImpl other = newTask();
    other.setTaskDefinitionKey("otherNode");

    listener.onEvent(entityCreated(other));

    // 非会签节点仍按范围指派第一候选
    assertThat(other.getAssignee()).isEqualTo("2");
  }

  /** 注册流程定义：key + BPMN 模型（供监听器解析多实例节点）。 */
  private void stubDefinition(String xml) {
    org.flowable.engine.repository.ProcessDefinition definition =
        org.mockito.Mockito.mock(org.flowable.engine.repository.ProcessDefinition.class);
    when(definition.getKey()).thenReturn(DEF_KEY);
    org.flowable.engine.repository.ProcessDefinitionQuery query =
        org.mockito.Mockito.mock(org.flowable.engine.repository.ProcessDefinitionQuery.class);
    when(repositoryService.createProcessDefinitionQuery()).thenReturn(query);
    when(query.processDefinitionId(anyString())).thenReturn(query);
    when(query.singleResult()).thenReturn(definition);
    when(repositoryService.getBpmnModel(DEF_ID)).thenReturn(parse(xml));
  }

  /** 解析 BPMN XML 为模型。 */
  private static BpmnModel parse(String xml) {
    return new BpmnXMLConverter()
        .convertToBpmnModel(
            () ->
                new java.io.ByteArrayInputStream(
                    xml.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
            true,
            true);
  }

  /** 节点配置了技术部范围（用户 2、3），范围解析结果为 2、3。 */
  private void stubRangeConfig() {
    // 监听器从库里加载完整节点配置（只用到 candidate_departments）
    FlowableNodeConfigEntity entity = new FlowableNodeConfigEntity();
    entity.setProcessDefinitionKey(DEF_KEY);
    entity.setActivityId(ACT_ID);
    entity.setCandidateDepartments("5");
    // 同一定义下的另一个普通节点：验证会签判断按节点 ID 而非整个定义
    FlowableNodeConfigEntity otherEntity = new FlowableNodeConfigEntity();
    otherEntity.setProcessDefinitionKey(DEF_KEY);
    otherEntity.setActivityId("otherNode");
    otherEntity.setCandidateDepartments("5");
    when(jdbcTemplate.query(
            anyString(),
            org.mockito.ArgumentMatchers.any(org.springframework.jdbc.core.RowMapper.class),
            org.mockito.ArgumentMatchers.any()))
        .thenReturn(List.of(entity, otherEntity));
    FlowableDtos.NodeConfigResponse config = new FlowableDtos.NodeConfigResponse();
    config.setProcessDefinitionKey(DEF_KEY);
    config.setActivityId(ACT_ID);
    config.setCandidateDepartments("5");
    when(nodeAssigneeService.getNodeConfig(DEF_KEY, ACT_ID)).thenReturn(config);
    FlowableDtos.NodeConfigResponse otherConfig = new FlowableDtos.NodeConfigResponse();
    otherConfig.setCandidateDepartments("5");
    when(nodeAssigneeService.getNodeConfig(DEF_KEY, "otherNode")).thenReturn(otherConfig);
    FlowableDtos.NodeAssigneeResponse resolved = new FlowableDtos.NodeAssigneeResponse();
    resolved.setCandidates(List.of(candidate(2L), candidate(3L)));
    when(nodeAssigneeService.resolveAssignees(DEF_KEY, ACT_ID)).thenReturn(resolved);
    FlowableDtos.NodeAssigneeResponse otherResolved = new FlowableDtos.NodeAssigneeResponse();
    otherResolved.setCandidates(List.of(candidate(2L), candidate(3L)));
    when(nodeAssigneeService.resolveAssignees(DEF_KEY, "otherNode")).thenReturn(otherResolved);
  }

  /** 构造候选人员。 */
  private static FlowableDtos.CandidateUser candidate(Long userId) {
    FlowableDtos.CandidateUser c = new FlowableDtos.CandidateUser();
    c.setUserId(userId);
    c.setSource(NodeAssigneeService.SOURCE_DEPARTMENT);
    c.setSourceKey("5");
    return c;
  }

  /** 构造引擎任务实体（assignee 初始为空，模拟引擎尚未按 elementVariable 赋值）。 */
  private TaskEntityImpl newTask() {
    TaskEntityImpl task = new TaskEntityImpl();
    task.setId("t-" + System.nanoTime());
    task.setTaskDefinitionKey(ACT_ID);
    task.setProcessDefinitionId(DEF_ID);
    task.setProcessInstanceId(INSTANCE_ID);
    return task;
  }

  /** 构造 ENTITY_CREATED 事件。 */
  private static org.flowable.common.engine.api.delegate.event.FlowableEntityEvent entityCreated(
      TaskEntityImpl task) {
    org.flowable.common.engine.api.delegate.event.FlowableEntityEvent event =
        org.mockito.Mockito.mock(
            org.flowable.common.engine.api.delegate.event.FlowableEntityEvent.class);
    when(event.getType())
        .thenReturn(
            org.flowable.common.engine.api.delegate.event.FlowableEngineEventType.ENTITY_CREATED);
    when(event.getEntity()).thenReturn(task);
    return event;
  }
}
