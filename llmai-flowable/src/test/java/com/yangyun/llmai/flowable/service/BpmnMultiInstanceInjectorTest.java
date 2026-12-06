package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

/**
 * BpmnMultiInstanceInjector（会签读取器）单元测试。
 *
 * <p>覆盖：BPMN 会签定义解析（串行/集合变量/循环变量/完成条件）、非会签节点忽略、子流程内会签、 部署校验（无集合变量且无范围时拒绝）、发起流程按 BPMN 变量名写入会签人。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BpmnMultiInstanceInjectorTest {

  private static final String PROCESS_KEY = "leaveApproval";

  /** 并行会签：collection 引用流程变量 countersignApprovers，elementVariable 为 approver。 */
  private static final String BPMN_PARALLEL =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:flowable="http://flowable.org/bpmn"
                   targetNamespace="http://llmai.com/flowable">
        <process id="leaveApproval" name="请假审批" isExecutable="true">
          <startEvent id="start"/>
          <sequenceFlow id="f1" sourceRef="start" targetRef="single"/>
          <userTask id="single" name="单人审批"/>
          <sequenceFlow id="f2" sourceRef="single" targetRef="counterSign"/>
          <userTask id="counterSign" name="会签" flowable:assignee="${approver}">
            <multiInstanceLoopCharacteristics isSequential="false" flowable:collection="${countersignApprovers}" flowable:elementVariable="approver">
              <completionCondition>${nrOfCompletedInstances == nrOfInstances}</completionCondition>
            </multiInstanceLoopCharacteristics>
          </userTask>
          <sequenceFlow id="f3" sourceRef="counterSign" targetRef="end"/>
          <endEvent id="end"/>
        </process>
      </definitions>
      """;

  /** 串行会签：无 elementVariable（默认 assignee），无完成条件。 */
  private static final String BPMN_SEQUENTIAL =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:flowable="http://flowable.org/bpmn"
                   targetNamespace="http://llmai.com/flowable">
        <process id="leaveApproval" name="请假审批" isExecutable="true">
          <startEvent id="start"/>
          <sequenceFlow id="f1" sourceRef="start" targetRef="serialsign"/>
          <userTask id="serialsign" name="串行会签">
            <multiInstanceLoopCharacteristics isSequential="true" flowable:collection="serialApprovers"/>
          </userTask>
          <sequenceFlow id="f2" sourceRef="serialsign" targetRef="end"/>
          <endEvent id="end"/>
        </process>
      </definitions>
      """;

  /** 无任何会签节点。 */
  private static final String BPMN_NO_MULTI_INSTANCE =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:flowable="http://flowable.org/bpmn"
                   targetNamespace="http://llmai.com/flowable">
        <process id="leaveApproval" name="请假审批" isExecutable="true">
          <startEvent id="start"/>
          <sequenceFlow id="f1" sourceRef="start" targetRef="single"/>
          <userTask id="single" name="单人审批"/>
          <sequenceFlow id="f2" sourceRef="single" targetRef="end"/>
          <endEvent id="end"/>
        </process>
      </definitions>
      """;

  /** 会签节点既无 collection 表达式（固定列表）也无配置范围。 */
  private static final String BPMN_FIXED_COLLECTION =
      BPMN_SEQUENTIAL.replace(
          "flowable:collection=\"serialApprovers\"", "flowable:collection=\"a,b\"");

  /** 前端 bpmn-js 默认写法：collection 与 elementVariable 均为 ${xxx} 表达式。 */
  private static final String BPMN_FRONTEND_DEFAULT =
      """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:flowable="http://flowable.org/bpmn"
                   targetNamespace="http://llmai.com/flowable">
        <process id="leaveApproval" name="请假审批" isExecutable="true">
          <startEvent id="start"/>
          <sequenceFlow id="f1" sourceRef="start" targetRef="counterSign"/>
          <userTask id="counterSign" name="会签" flowable:assignee="${assignee}">
            <multiInstanceLoopCharacteristics isSequential="false" flowable:collection="${assigneeList}" flowable:elementVariable="${assignee}"/>
          </userTask>
          <sequenceFlow id="f2" sourceRef="counterSign" targetRef="end"/>
          <endEvent id="end"/>
        </process>
      </definitions>
      """;

  @Mock private FlowableNodeConfigMapper nodeConfigMapper;

  private BpmnMultiInstanceInjector reader;

  @BeforeEach
  void setUp() {
    // 未注入范围解析器：会签人走 multiInstanceAssignees / users 的历史路径
    reader =
        new BpmnMultiInstanceInjector(
            nodeConfigMapper,
            new DefaultListableBeanFactory().getBeanProvider(NodeAssigneeService.class));
  }

  @Test
  @DisplayName("读取并行会签：串行标记、集合变量、循环变量、完成条件")
  void readsParallelDefinition() {
    List<BpmnMultiInstanceInjector.MultiInstanceDefinition> definitions =
        reader.readDefinitions(BPMN_PARALLEL, PROCESS_KEY);

    assertThat(definitions).hasSize(1);
    BpmnMultiInstanceInjector.MultiInstanceDefinition d = definitions.get(0);
    assertThat(d.activityId()).isEqualTo("counterSign");
    assertThat(d.activityName()).isEqualTo("会签");
    assertThat(d.sequential()).isFalse();
    assertThat(d.collectionVariable()).isEqualTo("countersignApprovers");
    assertThat(d.elementVariable()).isEqualTo("approver");
    assertThat(d.completionCondition()).contains("nrOfCompletedInstances");
    assertThat(d.assigneeExpression()).isEqualTo("${approver}");
  }

  @Test
  @DisplayName("读取串行会签：无循环变量时默认 assignee，无完成条件为空")
  void readsSequentialDefinitionWithDefaults() {
    List<BpmnMultiInstanceInjector.MultiInstanceDefinition> definitions =
        reader.readDefinitions(BPMN_SEQUENTIAL, PROCESS_KEY);

    assertThat(definitions).hasSize(1);
    BpmnMultiInstanceInjector.MultiInstanceDefinition d = definitions.get(0);
    assertThat(d.activityId()).isEqualTo("serialsign");
    assertThat(d.sequential()).isTrue();
    assertThat(d.collectionVariable()).isEqualTo("serialApprovers");
    assertThat(d.elementVariable()).isEqualTo(BpmnMultiInstanceInjector.DEFAULT_ELEMENT_VARIABLE);
    assertThat(d.completionCondition()).isNull();
    // 无 assignee 的会签节点读出为空值（部署时由 validateDefinitions 补全）
    assertThat(d.assigneeExpression()).isNull();
  }

  @Test
  @DisplayName("无会签节点时返回空列表且部署放行")
  void ignoresNonMultiInstanceTasks() {
    assertThat(reader.readDefinitions(BPMN_NO_MULTI_INSTANCE, PROCESS_KEY)).isEmpty();

    assertThat(reader.validateDefinitions(BPMN_NO_MULTI_INSTANCE, PROCESS_KEY))
        .isEqualTo(BPMN_NO_MULTI_INSTANCE);
  }

  @Test
  @DisplayName("前端默认写法 ${assigneeList} / ${assignee} 能正确取出纯变量名")
  void readsFrontendDefaultExpressions() {
    List<BpmnMultiInstanceInjector.MultiInstanceDefinition> definitions =
        reader.readDefinitions(BPMN_FRONTEND_DEFAULT, PROCESS_KEY);

    assertThat(definitions).hasSize(1);
    BpmnMultiInstanceInjector.MultiInstanceDefinition d = definitions.get(0);
    // 不能带 ${} 或尾括号
    assertThat(d.collectionVariable()).isEqualTo("assigneeList");
    assertThat(d.elementVariable()).isEqualTo("assignee");
    assertThat(d.assigneeExpression()).isEqualTo("${assignee}");
  }

  @Test
  @DisplayName("前端默认写法发起时写入 assigneeList，且已有 assignee 不被改写")
  void initWritesFrontendDefaultVariableAndKeepsXml() {
    FlowableNodeConfigEntity config = new FlowableNodeConfigEntity();
    config.setProcessDefinitionKey(PROCESS_KEY);
    config.setActivityId("counterSign");
    config.setMultiInstanceAssignees("9,10");
    when(nodeConfigMapper.selectByNodeKey(PROCESS_KEY, "counterSign")).thenReturn(config);
    Map<String, Object> variables = new HashMap<>();

    reader.initMultiInstanceVariables(PROCESS_KEY, BPMN_FRONTEND_DEFAULT, variables);

    assertThat(variables).containsEntry("assigneeList", List.of("9", "10"));
    // 部署校验不改写已有 assignee 的 XML
    assertThat(reader.validateDefinitions(BPMN_FRONTEND_DEFAULT, PROCESS_KEY))
        .isEqualTo(BPMN_FRONTEND_DEFAULT);
  }

  @Test
  @DisplayName("会签节点有集合变量、已有 assignee 时部署 XML 原样返回")
  void validateKeepsXmlWhenCollectionAndAssigneeDeclared() {
    assertThat(reader.validateDefinitions(BPMN_PARALLEL, PROCESS_KEY)).isEqualTo(BPMN_PARALLEL);
  }

  @Test
  @DisplayName("会签节点无 assignee 时部署 XML 补成 ${elementVariable}")
  void validatePatchesMissingAssignee() {
    String patched = reader.validateDefinitions(BPMN_SEQUENTIAL, PROCESS_KEY);

    assertThat(patched).contains("flowable:assignee=\"${assignee}\"");
    // 补全后的 XML 重新解析仍能正确读出会签定义
    List<BpmnMultiInstanceInjector.MultiInstanceDefinition> definitions =
        reader.readDefinitions(patched, PROCESS_KEY);
    assertThat(definitions).hasSize(1);
    assertThat(definitions.get(0).assigneeExpression()).isEqualTo("${assignee}");
    assertThat(definitions.get(0).collectionVariable()).isEqualTo("serialApprovers");
  }

  @Test
  @DisplayName("会签节点已有 assignee 时不被改写")
  void validateKeepsExistingAssignee() {
    String patched = reader.validateDefinitions(BPMN_PARALLEL, PROCESS_KEY);

    assertThat(patched).isEqualTo(BPMN_PARALLEL);
    assertThat(patched).contains("flowable:assignee=\"${approver}\"");
    assertThat(patched).doesNotContain("${assignee}\"");
  }

  @Test
  @DisplayName("无会签节点时部署校验原样返回")
  void validateReturnsSameXmlWhenNoMultiInstance() {
    assertThat(reader.validateDefinitions(BPMN_NO_MULTI_INSTANCE, PROCESS_KEY))
        .isEqualTo(BPMN_NO_MULTI_INSTANCE);
  }

  @Test
  @DisplayName("会签节点无集合变量且节点未配会签人范围时拒绝部署")
  void validateRejectsWhenNoCollectionAndNoRange() {
    when(nodeConfigMapper.selectByNodeKey(PROCESS_KEY, "serialsign")).thenReturn(null);

    assertThatThrownBy(() -> reader.validateDefinitions(BPMN_FIXED_COLLECTION, PROCESS_KEY))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("未在 BPMN 中声明集合变量")
        .hasMessageContaining("serialsign");
  }

  @Test
  @DisplayName("会签节点无集合变量但配置了 countersign 范围时放行")
  void validatePassesWhenRangeConfigured() {
    FlowableNodeConfigEntity config = new FlowableNodeConfigEntity();
    config.setProcessDefinitionKey(PROCESS_KEY);
    config.setActivityId("serialsign");
    config.setCountersignRoles("ceo");
    when(nodeConfigMapper.selectByNodeKey(PROCESS_KEY, "serialsign")).thenReturn(config);

    assertThat(reader.validateDefinitions(BPMN_FIXED_COLLECTION, PROCESS_KEY)).isNotBlank();
  }

  @Test
  @DisplayName("发起流程按 BPMN 声明的变量名写入会签人列表")
  void initWritesAssigneesByBpmnVariableName() {
    FlowableNodeConfigEntity config = new FlowableNodeConfigEntity();
    config.setProcessDefinitionKey(PROCESS_KEY);
    config.setActivityId("counterSign");
    config.setMultiInstanceAssignees("20, 21 ,,");
    when(nodeConfigMapper.selectByNodeKey(PROCESS_KEY, "counterSign")).thenReturn(config);
    Map<String, Object> variables = new HashMap<>();

    reader.initMultiInstanceVariables(PROCESS_KEY, BPMN_PARALLEL, variables);

    // 变量名完全来自 BPMN 声明，平台不再拼接/生成变量名
    assertThat(variables).containsOnlyKeys("countersignApprovers");
    assertThat(variables).containsEntry("countersignApprovers", List.of("20", "21"));
  }

  @Test
  @DisplayName("会签人范围为空时回退节点配置 users 旧字段")
  void initFallsBackToUsersWhenAssigneesBlank() {
    FlowableNodeConfigEntity config = new FlowableNodeConfigEntity();
    config.setProcessDefinitionKey(PROCESS_KEY);
    config.setActivityId("serialsign");
    config.setUsers("30,31");
    when(nodeConfigMapper.selectByNodeKey(PROCESS_KEY, "serialsign")).thenReturn(config);
    Map<String, Object> variables = new HashMap<>();

    reader.initMultiInstanceVariables(PROCESS_KEY, BPMN_SEQUENTIAL, variables);

    assertThat(variables).containsEntry("serialApprovers", List.of("30", "31"));
  }

  @Test
  @DisplayName("会签节点解析不出会签人时拒绝发起")
  void initRejectsEmptyAssignees() {
    when(nodeConfigMapper.selectByNodeKey(PROCESS_KEY, "serialsign")).thenReturn(null);

    assertThatThrownBy(
            () -> reader.initMultiInstanceVariables(PROCESS_KEY, BPMN_SEQUENTIAL, new HashMap<>()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("未配置会签人");
  }

  @Test
  @DisplayName("集合不是单变量表达式时由流程自管，平台跳过写入")
  void initSkipsNonVariableCollection() {
    Map<String, Object> variables = new HashMap<>();

    reader.initMultiInstanceVariables(PROCESS_KEY, BPMN_FIXED_COLLECTION, variables);

    assertThat(variables).isEmpty();
  }

  @Test
  @DisplayName("processKey 与 XML 不一致时回退到 XML 内第一个流程")
  void fallsBackToFirstProcessWhenKeyUnknown() {
    assertThat(reader.readDefinitions(BPMN_PARALLEL, "noSuchProcess"))
        .extracting(BpmnMultiInstanceInjector.MultiInstanceDefinition::activityId)
        .containsExactly("counterSign");
  }

  @Test
  @DisplayName("XML 内无流程定义时抛 400")
  void rejectsXmlWithoutProcess() {
    String empty =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\""
            + " targetNamespace=\"http://llmai.com/flowable\"></definitions>";

    assertThatThrownBy(() -> reader.readDefinitions(empty, PROCESS_KEY))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("未找到流程定义");
  }

  @Test
  @DisplayName("会签人优先按 countersign 范围解析")
  void initPrefersCountersignRange() {
    NodeAssigneeService nodeAssigneeService = org.mockito.Mockito.mock(NodeAssigneeService.class);
    when(nodeAssigneeService.countersignAssigneeIds(PROCESS_KEY, "counterSign"))
        .thenReturn(List.of("77", "88"));
    DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
    factory.registerSingleton("nodeAssigneeService", nodeAssigneeService);
    BpmnMultiInstanceInjector withRange =
        new BpmnMultiInstanceInjector(
            nodeConfigMapper, factory.getBeanProvider(NodeAssigneeService.class));
    Map<String, Object> variables = new HashMap<>();

    withRange.initMultiInstanceVariables(PROCESS_KEY, BPMN_PARALLEL, variables);

    assertThat(variables).containsEntry("countersignApprovers", List.of("77", "88"));
    // 范围命中时不再读节点配置
    org.mockito.Mockito.verify(nodeConfigMapper, org.mockito.Mockito.never())
        .selectByNodeKey(
            org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString());
  }

  /** 确保 DTO 常量仍可用（会签类型常量供其它模块引用）。 */
  @Test
  void dtoConstantsRemainAvailable() {
    assertThat(FlowableDtos.MI_TYPE_NONE).isEqualTo("none");
  }
}
