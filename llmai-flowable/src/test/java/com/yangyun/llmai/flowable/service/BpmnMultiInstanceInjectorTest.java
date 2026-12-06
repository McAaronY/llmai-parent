package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.UserTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * BpmnMultiInstanceInjector 单元测试：会签参数注入 BPMN、会签人变量初始化、非法配置拒绝。
 *
 * <p>断言落在重新解析后的 BpmnModel 上（而不是字符串匹配），避免 XML 格式细节导致测试脆弱。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BpmnMultiInstanceInjectorTest {

  private static final String PROCESS_KEY = "leaveApproval";

  private static final String BPMN =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:flowable="http://flowable.org/bpmn"
                   targetNamespace="http://llmai.com/flowable">
        <process id="leaveApproval" name="请假审批" isExecutable="true">
          <startEvent id="start"/>
          <sequenceFlow id="f1" sourceRef="start" targetRef="counterSign"/>
          <userTask id="counterSign" name="会签"/>
          <sequenceFlow id="f2" sourceRef="counterSign" targetRef="end"/>
          <endEvent id="end"/>
        </process>
      </definitions>
      """;

  @Mock private FlowableNodeConfigMapper nodeConfigMapper;

  private BpmnMultiInstanceInjector injector;

  @BeforeEach
  void setUp() {
    // 未注入范围解析器：走 multiInstanceAssignees / users 的历史路径
    injector =
        new BpmnMultiInstanceInjector(
            nodeConfigMapper,
            new org.springframework.beans.factory.support.DefaultListableBeanFactory()
                .getBeanProvider(NodeAssigneeService.class));
  }

  @Test
  void injectsParallelAllLoopCharacteristics() {
    stubConfigs(config("parallel", "all", null, "20,21"));

    BpmnModel model = BpmnModelReader.parse(injector.inject(BPMN, PROCESS_KEY));
    UserTask task = userTaskOf(model);

    MultiInstanceLoopCharacteristics loop = task.getLoopCharacteristics();
    assertThat(loop).isNotNull();
    assertThat(loop.isSequential()).isFalse();
    assertThat(loop.getInputDataItem()).isEqualTo("${miAssignees_" + "counterSign" + "}");
    assertThat(loop.getElementVariable()).isEqualTo("assignee");
    assertThat(loop.getCompletionCondition()).isEqualTo(BpmnMultiInstanceInjector.CONDITION_ALL);
    assertThat(task.getAssignee()).isEqualTo("${assignee}");
    // 候选人在会签节点上已无意义（assignee 由循环变量决定），注入时必须清空
    assertThat(task.getCandidateUsers()).isEmpty();
    assertThat(task.getCandidateGroups()).isEmpty();
  }

  @Test
  void injectsSequentialRatioCondition() {
    stubConfigs(config("sequential", "ratio", 60, "20,21,22"));

    BpmnModel model = BpmnModelReader.parse(injector.inject(BPMN, PROCESS_KEY));
    MultiInstanceLoopCharacteristics loop = userTaskOf(model).getLoopCharacteristics();

    assertThat(loop.isSequential()).isTrue();
    assertThat(loop.getCompletionCondition()).contains(">= 60");
  }

  @Test
  void keepsXmlWhenNoMultiInstanceConfig() {
    stubConfigs(config("none", "all", null, null));

    assertThat(injector.inject(BPMN, PROCESS_KEY)).isEqualTo(BPMN);
  }

  @Test
  void rejectsWhenNodeAlreadyHasBpmnLoopCharacteristics() {
    String withLoop =
        BPMN.replace(
            "<userTask id=\"counterSign\" name=\"会签\"/>",
            "<userTask id=\"counterSign\" name=\"会签\">"
                + "<multiInstanceLoopCharacteristics isSequential=\"true\"/></userTask>");
    stubConfigs(config("parallel", "all", null, "20"));

    assertThatThrownBy(() -> injector.inject(withLoop, PROCESS_KEY))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已定义多实例");
  }

  @Test
  void rejectsRatioWithoutValue() {
    stubConfigs(config("parallel", "ratio", null, "20"));

    assertThatThrownBy(() -> injector.inject(BPMN, PROCESS_KEY))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("通过比例必须在 1~100 之间");
  }

  @Test
  void rejectsWhenConfiguredNodeIsNotUserTask() {
    FlowableNodeConfigEntity c = config("parallel", "all", null, "20");
    c.setActivityId("start");
    stubConfigs(c);

    assertThatThrownBy(() -> injector.inject(BPMN, PROCESS_KEY))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不是用户任务");
  }

  @Test
  void initVariablesWritesAssigneeListPerNode() {
    stubConfigs(config("parallel", "all", null, "20, 21 ,,"));
    Map<String, Object> variables = new HashMap<>();

    injector.initMultiInstanceVariables(PROCESS_KEY, variables);

    assertThat(variables)
        .containsEntry(
            BpmnMultiInstanceInjector.VAR_MI_ASSIGNEES_PREFIX + "counterSign", List.of("20", "21"));
  }

  @Test
  void initVariablesFallsBackToUsersWhenAssigneesBlank() {
    FlowableNodeConfigEntity c = config("sequential", "all", null, null);
    c.setUsers("30,31");
    stubConfigs(c);
    Map<String, Object> variables = new HashMap<>();

    injector.initMultiInstanceVariables(PROCESS_KEY, variables);

    assertThat(variables)
        .containsEntry(
            BpmnMultiInstanceInjector.VAR_MI_ASSIGNEES_PREFIX + "counterSign", List.of("30", "31"));
  }

  @Test
  void initVariablesRejectsEmptyAssignees() {
    stubConfigs(config("parallel", "all", null, null));

    assertThatThrownBy(() -> injector.initMultiInstanceVariables(PROCESS_KEY, new HashMap<>()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("未配置会签人");
  }

  /** 构造一个会签节点配置。 */
  private FlowableNodeConfigEntity config(
      String type, String completion, Integer ratio, String assignees) {
    FlowableNodeConfigEntity c = new FlowableNodeConfigEntity();
    c.setProcessDefinitionKey(PROCESS_KEY);
    c.setActivityId("counterSign");
    c.setMultiInstanceType(type);
    c.setMultiInstanceCompletion(completion);
    c.setMultiInstanceRatio(ratio);
    c.setMultiInstanceAssignees(assignees);
    c.setMultiInstanceVariable("assignee");
    return c;
  }

  private void stubConfigs(FlowableNodeConfigEntity config) {
    when(nodeConfigMapper.selectList(any())).thenReturn(List.of(config));
  }

  private UserTask userTaskOf(BpmnModel model) {
    Process process = model.getProcessById(PROCESS_KEY);
    return (UserTask) process.getFlowElement("counterSign");
  }
}
