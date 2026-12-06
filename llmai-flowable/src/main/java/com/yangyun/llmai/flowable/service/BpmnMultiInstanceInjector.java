package com.yangyun.llmai.flowable.service;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.FlowElement;
import org.flowable.bpmn.model.MultiInstanceLoopCharacteristics;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.UserTask;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * BPMN 会签（多实例）读取器。
 *
 * <p>会签语义完全由流程图决定：前端在 bpmn-js 里给用户任务画 {@code multiInstanceLoopCharacteristics}，平台<b>不改写</b>用户的
 * BPMN，只负责在发起流程时按图上声明的 collection 变量名写入「具体会签人列表」。
 *
 * <p>读取内容（每个会签用户任务）：
 *
 * <ul>
 *   <li>节点 ID（activityId）；
 *   <li>是否串行（sequential）；
 *   <li>完成条件表达式（completionCondition，如 {@code ${nrOfCompletedInstances == nrOfInstances}}）；
 *   <li>集合变量名（collection，如 {@code ${countersignApprovers}} 中的 countersignApprovers）；
 *   <li>循环变量名（elementVariable，任务 assignee 表达式 {@code ${xxx}} 引用）。
 * </ul>
 *
 * <p>类名沿用历史名称（调用方与测试已引用），职责已由「注入器」改为「读取器」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
public class BpmnMultiInstanceInjector {

  /** 会签人集合流程变量缺失时的历史默认前缀：miAssignees_&lt;activityId&gt;。 */
  public static final String VAR_MI_ASSIGNEES_PREFIX = "miAssignees_";

  /** 会签人循环变量默认名（BPMN 未声明 elementVariable 时使用）。 */
  public static final String DEFAULT_ELEMENT_VARIABLE = "assignee";

  /** 纯变量名（允许 ${xxx} 包裹，用于识别单变量引用的表达式）。 */
  private static final Pattern VARIABLE_EXPRESSION =
      Pattern.compile("^\\$?\\{?\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}?$");

  private final FlowableNodeConfigMapper nodeConfigMapper;

  /** 办理人范围解析（可选：未启用时为空）。 */
  private final ObjectProvider<NodeAssigneeService> nodeAssigneeServiceProvider;

  // ============================================================
  //  读取
  // ============================================================

  /**
   * 解析 BPMN 中所有会签用户任务。
   *
   * @param xml BPMN XML
   * @param processKey 流程定义 key；为空时取 XML 内第一个流程
   * @return 会签节点定义列表（无会签节点返回空列表）
   */
  public List<MultiInstanceDefinition> readDefinitions(String xml, String processKey) {
    BpmnModel model = BpmnModelReader.parse(xml);
    Process process = StringUtils.hasText(processKey) ? model.getProcessById(processKey) : null;
    if (process == null) {
      process = BpmnModelReader.firstProcess(model);
    }
    if (process == null) {
      throw new BusinessException(400, "BPMN XML 中未找到流程定义: " + processKey);
    }
    List<MultiInstanceDefinition> definitions = new ArrayList<>();
    for (UserTask userTask : listUserTasks(process)) {
      MultiInstanceLoopCharacteristics loop = userTask.getLoopCharacteristics();
      if (loop == null) {
        continue;
      }
      definitions.add(toDefinition(userTask, loop));
    }
    log.debug("BPMN 会签节点读取完成: key={} 节点数={}", process.getId(), definitions.size());
    return definitions;
  }

  /** 用户任务 → 会签定义。 */
  private MultiInstanceDefinition toDefinition(
      UserTask userTask, MultiInstanceLoopCharacteristics loop) {
    String collection = expressionVariable(loop.getInputDataItem());
    String elementVariable = expressionVariable(loop.getElementVariable());
    if (elementVariable == null) {
      elementVariable = DEFAULT_ELEMENT_VARIABLE;
    }
    return new MultiInstanceDefinition(
        userTask.getId(),
        userTask.getName(),
        loop.isSequential(),
        loop.getCompletionCondition(),
        collection,
        elementVariable,
        userTask.getAssignee());
  }

  /** 递归收集流程（含子流程）中的全部用户任务。 */
  private List<UserTask> listUserTasks(Process process) {
    Map<String, FlowElement> elements = process.getFlowElementMap();
    return elements.values().stream()
        .filter(UserTask.class::isInstance)
        .map(UserTask.class::cast)
        .toList();
  }

  /** 表达式取变量名：{@code ${foo}} / {@code foo} → foo；非常量变量表达式返回 null。 */
  private String expressionVariable(String raw) {
    if (!StringUtils.hasText(raw)) {
      return null;
    }
    Matcher matcher = VARIABLE_EXPRESSION.matcher(raw.trim());
    return matcher.matches() ? matcher.group(1) : null;
  }

  // ============================================================
  //  部署校验
  // ============================================================

  /**
   * 部署前校验与自动补全，返回可部署的 BPMN XML。
   *
   * <p>规则：
   *
   * <ul>
   *   <li>集合变量：会签节点的 collection 若为单变量表达式，则发起流程时平台会把解析出的会签人写入该变量； 若 collection 缺失（或不是单变量表达式），
   *       节点配置里必须配了会签人范围（countersign* / candidate* / 旧字段），否则运行时无人可办，直接 400 拒绝部署。
   *   <li>任务办理人：会签节点的 {@code userTask.assignee} 为空时（手写 XML、导入外部 BPMN、老流程文件常见）， 部署前在内存中补成 {@code
   *       ${elementVariable}} 并把补全后的 XML 落库，否则引擎生成的子任务没有办理人，流程会静默卡死。
   * </ul>
   *
   * <p>无会签节点或无需修正时原样返回传入的 XML（不做 XML 重写，避免无谓的格式变化）。
   *
   * @param xml BPMN XML
   * @param processKey 流程定义 key
   * @return 可部署的 BPMN XML（可能已补全会签节点 assignee）
   */
  public String validateDefinitions(String xml, String processKey) {
    List<MultiInstanceDefinition> definitions = readDefinitions(xml, processKey);
    if (definitions.isEmpty()) {
      // 无会签节点：原样部署，不做任何改写
      return xml;
    }
    boolean patched = false;
    for (MultiInstanceDefinition definition : definitions) {
      checkCollection(processKey, definition);
      if (StringUtils.hasText(definition.assigneeExpression())) {
        // 已经声明了办理人，保持用户写法不动
        continue;
      }
      log.info(
          "会签节点未声明 assignee，已按元素变量自动补全: key={} activityId={} assignee=${{{}}}",
          processKey,
          definition.activityId(),
          definition.elementVariable());
      patched = true;
    }
    return patched ? patchAssigneeExpressions(xml, processKey, definitions) : xml;
  }

  /** 集合变量校验：缺失且无节点配置范围时拒部署。 */
  private void checkCollection(String processKey, MultiInstanceDefinition definition) {
    if (definition.collectionVariable() != null) {
      return;
    }
    if (!hasCountersignRange(processKey, definition.activityId())) {
      throw new BusinessException(
          400, "会签节点未在 BPMN 中声明集合变量（collection），节点配置也未配置会签人范围: " + definition.activityId());
    }
    log.warn(
        "会签节点 BPMN 未声明集合变量，将仅依赖节点配置的会签人范围: key={} activityId={}",
        processKey,
        definition.activityId());
  }

  /**
   * 在 BPMN 模型上给 assignee 为空的会签节点补上 {@code ${elementVariable}}，回写为 XML。
   *
   * <p>只在内存态改写并落库，不回写用户的源文件；已声明 assignee 的节点不动。
   */
  private String patchAssigneeExpressions(
      String xml, String processKey, List<MultiInstanceDefinition> definitions) {
    BpmnModel model = BpmnModelReader.parse(xml);
    Process process = StringUtils.hasText(processKey) ? model.getProcessById(processKey) : null;
    if (process == null) {
      process = BpmnModelReader.firstProcess(model);
    }
    if (process == null) {
      throw new BusinessException(400, "BPMN XML 中未找到流程定义: " + processKey);
    }
    for (MultiInstanceDefinition definition : definitions) {
      if (StringUtils.hasText(definition.assigneeExpression())) {
        continue;
      }
      for (UserTask userTask : listUserTasks(process)) {
        if (userTask.getId().equals(definition.activityId())) {
          userTask.setAssignee("${" + definition.elementVariable() + "}");
          break;
        }
      }
    }
    return BpmnModelReader.toXml(model);
  }

  /** 节点配置是否配置了会签人范围（countersign* 或 candidate*）。 */
  private boolean hasCountersignRange(String processKey, String activityId) {
    FlowableNodeConfigEntity config = nodeConfigMapper.selectByNodeKey(processKey, activityId);
    if (config == null) {
      return false;
    }
    return StringUtils.hasText(config.getCountersignDepartments())
        || StringUtils.hasText(config.getCountersignRoles())
        || StringUtils.hasText(config.getCountersignUsers())
        || StringUtils.hasText(config.getCandidateDepartments())
        || StringUtils.hasText(config.getCandidateRoles())
        || StringUtils.hasText(config.getCandidateUsers())
        || StringUtils.hasText(config.getMultiInstanceAssignees())
        || StringUtils.hasText(config.getUsers());
  }

  // ============================================================
  //  发起流程：写入会签人变量
  // ============================================================

  /**
   * 启动流程时按 BPMN 声明的 collection 变量名写入会签人列表。
   *
   * <p>会签人来源优先级：countersign* 范围 → candidate* 范围 → 节点配置的旧字段（multiInstanceAssignees / users）。 变量名来自
   * BPMN，不再读数据库的结构字段；变量值必须在流程走到会签节点前就位，故在发起流程时一次性写入。
   *
   * @param processKey 流程定义 key
   * @param xml 流程定义 BPMN XML
   * @param variables 调用方传入的初始变量（会被修改，写入会签人集合）
   */
  public void initMultiInstanceVariables(
      String processKey, String xml, Map<String, Object> variables) {
    for (MultiInstanceDefinition definition : readDefinitions(xml, processKey)) {
      String collectionVariable = definition.collectionVariable();
      if (collectionVariable == null) {
        // collection 不是单变量表达式（如固定列表 / 复杂表达式），由流程图自行负责，平台不写入
        log.debug(
            "会签节点集合变量不是单变量表达式，跳过写入: key={} activityId={}", processKey, definition.activityId());
        continue;
      }
      List<String> assigneeIds = resolveAssigneeIds(processKey, definition.activityId());
      if (assigneeIds.isEmpty()) {
        throw new BusinessException(400, "会签节点未配置会签人: " + definition.activityId());
      }
      variables.put(collectionVariable, assigneeIds);
      if (!StringUtils.hasText(definition.assigneeExpression())) {
        // 部署时已补全 assignee=${elementVariable}；此处元素变量由引擎从其 collection 迭代写入
        log.info(
            "会签节点 assignee 为空，已使用元素变量指向当前会签人: key={} activityId={} elementVariable={}",
            processKey,
            definition.activityId(),
            definition.elementVariable());
      }
      log.info(
          "会签人变量已写入: key={} activityId={} var={} 人数={} 串行={}",
          processKey,
          definition.activityId(),
          collectionVariable,
          assigneeIds.size(),
          definition.sequential());
    }
  }

  /**
   * 解析会签人 ID 列表。
   *
   * <p>优先级：countersign* 范围（为空回退 candidate* 范围）→ multiInstanceAssignees → users。
   * 前两者是「部门/角色」范围，需要展开成具体人；后两者是历史的手填 ID 列表，保留兼容。
   */
  private List<String> resolveAssigneeIds(String processKey, String activityId) {
    NodeAssigneeService service = nodeAssigneeServiceProvider.getIfAvailable();
    if (service != null) {
      List<String> fromRange = service.countersignAssigneeIds(processKey, activityId);
      if (!fromRange.isEmpty()) {
        log.info("会签人按范围解析: activityId={} 人数={}", activityId, fromRange.size());
        return fromRange;
      }
    }
    FlowableNodeConfigEntity config = nodeConfigMapper.selectByNodeKey(processKey, activityId);
    if (config == null) {
      return List.of();
    }
    String assignees = config.getMultiInstanceAssignees();
    if (!StringUtils.hasText(assignees)) {
      assignees = config.getUsers();
    }
    if (!StringUtils.hasText(assignees)) {
      return List.of();
    }
    return Arrays.stream(assignees.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
  }

  // ============================================================
  //  模型
  // ============================================================

  /**
   * BPMN 中一个会签用户任务的定义。
   *
   * @param activityId 节点 ID
   * @param activityName 节点名称
   * @param sequential 是否串行（false 为并行）
   * @param completionCondition 完成条件表达式（BPMN 原值，可为空）
   * @param collectionVariable 集合变量名（单变量表达式时的变量名，否则为 null）
   * @param elementVariable 循环变量名（默认 assignee）
   * @param assigneeExpression 任务办理人表达式（BPMN 原值，可为空；为空时部署阶段自动补成 ${elementVariable}）
   */
  public record MultiInstanceDefinition(
      String activityId,
      String activityName,
      boolean sequential,
      String completionCondition,
      String collectionVariable,
      String elementVariable,
      String assigneeExpression) {}
}
