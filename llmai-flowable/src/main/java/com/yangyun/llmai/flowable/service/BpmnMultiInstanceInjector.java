package com.yangyun.llmai.flowable.service;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import java.nio.charset.StandardCharsets;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.bpmn.converter.BpmnXMLConverter;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.UserTask;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * 部署时把节点配置的多实例会签参数注入 BPMN 模型。
 *
 * <p>为什么在部署时注入而不是运行时：会签的并发/串行语义、完成条件判定都由 Flowable 引擎的 {@link MultiInstanceLoopCharacteristics}
 * 保证，比在业务层「补建任务 + 手动聚合」可靠得多。 代价是会签配置变更需要重新部署（部署后是新版本，不影响已在跑的实例）。
 *
 * <p>注入规则（节点配置 multiInstanceType 非 none 时生效）：
 *
 * <ul>
 *   <li>collection：流程变量 {@code miAssignees_<activityId>}（启动流程时按配置写入，见 {@link
 *       #initMultiInstanceVariables}）；
 *   <li>elementVariable：节点配置的 multiInstanceVariable（默认 {@code assignee}），task 的 assignee 写成 {@code
 *       ${assignee}} 表达式即可取到当前会签人；
 *   <li>sequential：并行/串行；
 *   <li>completionCondition：all → {@code ${nrOfCompletedInstances == nrOfInstances}}； ratio(N%) →
 *       {@code ${nrOfCompletedInstances * 100 / nrOfInstances >= N}}。
 * </ul>
 *
 * <p>「any 任一通过」在原生多实例里没有等价条件（Flowable 的完成条件只看到已办数量，看不到每票结论）， 故平台层不支持 any，配置时直接拒绝，避免给出看似可用实则语义错误的能力。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
public class BpmnMultiInstanceInjector {

  /** 会签人集合流程变量前缀：miAssignees_<activityId>。 */
  public static final String VAR_MI_ASSIGNEES_PREFIX = "miAssignees_";

  /** 会签人循环变量默认名（task assignee 表达式引用）。 */
  public static final String DEFAULT_ELEMENT_VARIABLE = "assignee";

  /** 全部通过完成条件。 */
  public static final String CONDITION_ALL = "${nrOfCompletedInstances == nrOfInstances}";

  /** 按比例通过完成条件模板（%d 为百分比，整数运算避免浮点误差）。 */
  public static final String CONDITION_RATIO_TEMPLATE =
      "${nrOfCompletedInstances * 100 / nrOfInstances >= %d}";

  private static final BpmnXMLConverter CONVERTER = new BpmnXMLConverter();

  private final FlowableNodeConfigMapper nodeConfigMapper;

  /** 办理人范围解析（可选：未启用时为空）。 */
  private final org.springframework.beans.factory.ObjectProvider<NodeAssigneeService>
      nodeAssigneeServiceProvider;

  /**
   * 注入会签配置并返回新的 BPMN XML。
   *
   * <p>XML 格式错误、流程 key 对不上等情况抛 400；未配置任何会签节点时原样返回，不产生额外转换开销。
   *
   * @param xml 原始 BPMN XML
   * @param processKey 流程定义 key
   * @return 注入会签配置后的 BPMN XML
   */
  public String inject(String xml, String processKey) {
    List<FlowableNodeConfigEntity> configs = multiInstanceConfigs(processKey);
    if (configs.isEmpty()) {
      return xml;
    }
    BpmnModel model = BpmnModelReader.parse(xml);
    Process process = model.getProcessById(processKey);
    if (process == null) {
      throw new BusinessException(400, "BPMN XML 中未找到流程定义: " + processKey);
    }
    int injected = 0;
    for (FlowableNodeConfigEntity config : configs) {
      UserTask userTask = findUserTask(process, config.getActivityId());
      if (userTask == null) {
        throw new BusinessException(400, "会签配置对应的节点不是用户任务或不存在: " + config.getActivityId());
      }
      applyLoopCharacteristics(userTask, config);
      injected++;
      log.info(
          "会签配置已注入 BPMN: key={} activityId={} type={} completion={}",
          processKey,
          config.getActivityId(),
          config.getMultiInstanceType(),
          config.getMultiInstanceCompletion());
    }
    log.info("会签配置注入完成: key={} 节点数={}", processKey, injected);
    return toXml(model);
  }

  /**
   * 启动流程时写入会签人集合变量。
   *
   * <p>多实例的 collection 引用 {@code miAssignees_<activityId>}，该变量必须在流程走到会签节点前就存在，
   * 故在启动流程时一次性写入全部会签节点的会签人列表。
   *
   * @param processKey 流程定义 key
   * @param variables 调用方传入的初始变量（会被修改，写入会签人集合）
   */
  public void initMultiInstanceVariables(
      String processKey, java.util.Map<String, Object> variables) {
    for (FlowableNodeConfigEntity config : multiInstanceConfigs(processKey)) {
      List<String> assigneeIds = resolveAssigneeIds(processKey, config);
      if (assigneeIds.isEmpty()) {
        throw new BusinessException(400, "会签节点未配置会签人: " + config.getActivityId());
      }
      variables.put(VAR_MI_ASSIGNEES_PREFIX + config.getActivityId(), assigneeIds);
    }
  }

  /**
   * 解析会签人 ID 列表。
   *
   * <p>优先级：countersign* 范围（为空回退 candidate* 范围）→ multiInstanceAssignees → users。
   * 前两者是「部门/角色」范围，需要展开成具体人；后两者是历史的手填 ID 列表，保留兼容。
   */
  private List<String> resolveAssigneeIds(String processKey, FlowableNodeConfigEntity config) {
    NodeAssigneeService service = nodeAssigneeServiceProvider.getIfAvailable();
    if (service != null) {
      List<String> fromRange = service.countersignAssigneeIds(processKey, config.getActivityId());
      if (!fromRange.isEmpty()) {
        log.info("会签人按范围解析: activityId={} 人数={}", config.getActivityId(), fromRange.size());
        return fromRange;
      }
    }
    String assignees = config.getMultiInstanceAssignees();
    if (assignees == null || assignees.isBlank()) {
      assignees = config.getUsers();
    }
    if (assignees == null || assignees.isBlank()) {
      return List.of();
    }
    return java.util.Arrays.stream(assignees.split(","))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .toList();
  }

  /** 取该流程下所有会签节点配置（multiInstanceType 非 none）。 */
  private List<FlowableNodeConfigEntity> multiInstanceConfigs(String processKey) {
    return nodeConfigMapper
        .selectList(
            new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<
                    FlowableNodeConfigEntity>()
                .eq(FlowableNodeConfigEntity::getProcessDefinitionKey, processKey))
        .stream()
        .filter(
            c ->
                c.getMultiInstanceType() != null
                    && !FlowableDtos.MI_TYPE_NONE.equalsIgnoreCase(c.getMultiInstanceType()))
        .toList();
  }

  /** 在流程（含子流程）中按 ID 找用户任务。 */
  private UserTask findUserTask(Process process, String activityId) {
    org.flowable.bpmn.model.FlowElement element = process.getFlowElement(activityId, true);
    return element instanceof UserTask userTask ? userTask : null;
  }

  /** 给用户任务写入多实例定义。 */
  private void applyLoopCharacteristics(UserTask userTask, FlowableNodeConfigEntity config) {
    if (userTask.getLoopCharacteristics() != null) {
      throw new BusinessException(400, "节点 BPMN 中已定义多实例，不能再用节点配置覆盖: " + userTask.getId());
    }
    MultiInstanceLoopCharacteristics loop = new MultiInstanceLoopCharacteristics();
    loop.setSequential(
        FlowableDtos.MI_TYPE_SEQUENTIAL.equalsIgnoreCase(config.getMultiInstanceType()));
    loop.setInputDataItem("${" + VAR_MI_ASSIGNEES_PREFIX + config.getActivityId() + "}");
    loop.setElementVariable(elementVariableOf(config));
    loop.setCompletionCondition(completionConditionOf(config));
    userTask.setLoopCharacteristics(loop);
    // 有 elementVariable 时 assignee 直接用表达式引用当前会签人
    userTask.setAssignee("${" + elementVariableOf(config) + "}");
    userTask.setCandidateUsers(null);
    userTask.setCandidateGroups(null);
  }

  /** 循环变量名：配置值，缺省 assignee。 */
  private String elementVariableOf(FlowableNodeConfigEntity config) {
    String variable = config.getMultiInstanceVariable();
    return variable == null || variable.isBlank() ? DEFAULT_ELEMENT_VARIABLE : variable;
  }

  /** 完成条件表达式。 */
  private String completionConditionOf(FlowableNodeConfigEntity config) {
    String completion = config.getMultiInstanceCompletion();
    if (FlowableDtos.COMPLETION_RATIO.equalsIgnoreCase(completion)) {
      Integer ratio = config.getMultiInstanceRatio();
      if (ratio == null || ratio < 1 || ratio > 100) {
        throw new BusinessException(400, "按比例会签的通过比例必须在 1~100 之间: " + userMessage(config));
      }
      return String.format(CONDITION_RATIO_TEMPLATE, ratio);
    }
    return CONDITION_ALL;
  }

  private String userMessage(FlowableNodeConfigEntity config) {
    return config.getProcessDefinitionKey() + ":" + config.getActivityId();
  }

  /** BpmnModel → XML 字符串。 */
  private String toXml(BpmnModel model) {
    return new String(
        CONVERTER.convertToXML(model, StandardCharsets.UTF_8.name()), StandardCharsets.UTF_8);
  }
}
