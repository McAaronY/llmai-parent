package com.yangyun.llmai.flowable.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.entity.FlowableNodeEventEntity;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import com.yangyun.llmai.flowable.mapper.FlowableNodeEventMapper;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ActivityInstance;
import org.flowable.engine.runtime.Execution;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.identitylink.api.IdentityLink;
import org.flowable.identitylink.api.IdentityLinkType;
import org.flowable.task.api.Task;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 流程引擎业务服务：部署、启动、流程图、任务、节点事件查询、审批（通过/退回）。
 *
 * <p>审批约定：
 *
 * <ul>
 *   <li>通过（approve）：写流程变量 {@code approved=true} + 审批意见评论，完成任务， 流程沿 BPMN 正常流转（条件分支可写 {@code
 *       ${approved}}）。
 *   <li>退回（reject）：写 {@code approved=false}；若指定了目标节点（请求参数或节点配置 rejectTarget），用引擎
 *       changeActivityState 直接跳转到该节点；否则完成任务， 由 BPMN 条件分支 {@code ${approved == false}}
 *       决定走向（两种写法都支持）。
 *   <li>权限：当前用户是任务办理人、候选用户之一、候选角色之一（匹配 JWT roles）或 admin。
 * </ul>
 */
@Slf4j
@Service
// 与 FlowableConfig 同一开关：引擎关闭时（默认）不装配本服务，
// 否则 ProcessEngine 缺失导致整个 ApplicationContext 起不来
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class ProcessService {

  /** 审批结果流程变量默认名；节点配置 result_variable 为空时使用。 */
  public static final String VAR_APPROVED = "approved";

  /** 审批人流程变量默认名；节点配置 approver_variable 为空时使用。 */
  public static final String VAR_APPROVED_BY = "approvedBy";

  /** 审批时间流程变量名（固定，不提供自定义：仅用于业务单据回填审批时间）。 */
  public static final String VAR_APPROVED_AT = "approvedAt";

  /**
   * 审批元变量：记录「本次审批的结果与审批人分别写在哪个变量名」。
   *
   * <p>为什么需要：结果/审批人变量名由节点级配置自定义，流程结束时无法靠猜知道是哪个名字。 审批动作把实际使用的名字写进这个元变量，回写侧据此读取，避免遍历节点配置或写死名字。
   */
  public static final String VAR_APPROVAL_SCHEMA = "approvalSchema";

  /** 元变量中「结果变量名」的键。 */
  public static final String SCHEMA_KEY_RESULT = "resultVariable";

  /** 元变量中「审批人变量名」的键。 */
  public static final String SCHEMA_KEY_APPROVER = "approverVariable";

  /** 评论类型：审批意见。 */
  private static final String COMMENT_TYPE_APPROVAL = "approval";

  /** 评论类型：节点跳转。 */
  private static final String COMMENT_TYPE_MOVE = "move";

  /** 评论类型：流程终止。 */
  private static final String COMMENT_TYPE_TERMINATE = "terminate";

  /** 超管角色（RBAC 内置），拥有所有任务的审批权。 */
  private static final String ROLE_ADMIN = "admin";

  /** 流程终止时写入引擎的默认删除原因。 */
  private static final String DEFAULT_TERMINATE_REASON = "用户主动终止";

  private final ProcessEngine processEngine;
  private final NodeConfigService nodeConfigService;
  private final FlowableNodeConfigMapper nodeConfigMapper;
  private final FlowableNodeEventMapper nodeEventMapper;
  private final BpmnMultiInstanceInjector multiInstanceInjector;
  private final BpmnNameWriter nameWriter;

  /** 部署前 BPMN 校验器（结构 + 并行汇聚语义）。 */
  private final BpmnProcessValidator bpmnProcessValidator;

  /** 办理人姓名解析器（app 层实现；未实现时只返回用户 ID）。 */
  private final ObjectProvider<ProcessUserNameResolver> userNameResolverProvider;

  // ============================================================
  //  部署
  // ============================================================

  /** 部署 BPMN XML（JSON 方式）。 */
  public FlowableDtos.DeployResponse deploy(FlowableDtos.DeployRequest req) {
    return doDeploy(req.getXml(), req.getProcessKey(), req.getProcessName());
  }

  /** 部署 BPMN 文件（multipart 方式）。 */
  public FlowableDtos.DeployResponse deploy(
      MultipartFile file, String processKey, String processName) {
    if (file == null || file.isEmpty()) {
      throw new BusinessException(400, "请上传 BPMN 文件");
    }
    String filename = file.getOriginalFilename();
    if (filename != null && !filename.toLowerCase().matches(".*\\.(bpmn|bpmn20\\.xml|xml)")) {
      throw new BusinessException(400, "仅支持 .bpmn / .xml 文件");
    }
    String xml;
    try {
      xml = new String(file.getBytes(), StandardCharsets.UTF_8);
    } catch (Exception e) {
      throw new BusinessException(400, "BPMN 文件读取失败: " + e.getMessage());
    }
    return doDeploy(xml, processKey, processName);
  }

  private FlowableDtos.DeployResponse doDeploy(String xml, String processKey, String processName) {
    if (xml == null || xml.isBlank()) {
      throw new BusinessException(400, "BPMN XML 不能为空");
    }
    // 先用转换器解析校验：XML 非法或无流程定义时快速失败
    String effectiveKey = processKey;
    if (effectiveKey == null || effectiveKey.isBlank()) {
      effectiveKey = BpmnModelReader.firstProcessKey(xml);
      if (effectiveKey == null) {
        throw new BusinessException(400, "BPMN XML 中未找到流程定义");
      }
    }
    // 部署前校验：结构错误与会导致运行时卡死的语义错误（如并行汇聚多入口）直接拒绝，
    // 避免部署出一个永远走不到结束节点的流程。
    List<String> validationErrors = bpmnProcessValidator.validate(xml);
    if (!validationErrors.isEmpty()) {
      throw new BusinessException(400, "BPMN 校验未通过: " + String.join("；", validationErrors));
    }
    // 会签由 BPMN 自身的 multiInstanceLoopCharacteristics 定义，部署时原样使用前端传来的 XML；
    // 仅对验收无范围或无 assignee 的会签节点做拦截/补全（返回补全后的 XML）
    String validatedXml = multiInstanceInjector.validateDefinitions(xml, effectiveKey);
    String effectiveXml = nameWriter.writeProcessName(validatedXml, effectiveKey, processName);
    RepositoryService repositoryService = processEngine.getRepositoryService();
    String resource = effectiveKey + ".bpmn20.xml";
    Deployment deployment;
    try {
      deployment =
          repositoryService
              .createDeployment()
              .name(processName != null && !processName.isBlank() ? processName : effectiveKey)
              .addString(resource, effectiveXml)
              .deploy();
    } catch (Exception e) {
      log.error("流程部署失败: key={}", effectiveKey, e);
      throw new BusinessException(400, "流程部署失败: " + e.getMessage());
    }
    log.info("流程已部署: key={} deploymentId={}", effectiveKey, deployment.getId());
    FlowableDtos.DeployResponse r = new FlowableDtos.DeployResponse();
    r.setId(deployment.getId());
    r.setName(deployment.getName());
    return r;
  }

  // ============================================================
  //  流程定义 / 流程图
  // ============================================================

  /** 流程定义列表（每个 key 取最新版本）。 */
  public List<FlowableDtos.ProcessDefinitionResponse> listProcessDefinitions() {
    List<ProcessDefinition> definitions =
        processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .latestVersion()
            .orderByProcessDefinitionId()
            .desc()
            .list();
    List<FlowableDtos.ProcessDefinitionResponse> result = new ArrayList<>();
    for (ProcessDefinition d : definitions) {
      FlowableDtos.ProcessDefinitionResponse r = new FlowableDtos.ProcessDefinitionResponse();
      r.setId(d.getId());
      r.setKey(d.getKey());
      r.setName(d.getName());
      r.setVersion(String.valueOf(d.getVersion()));
      r.setDeploymentId(d.getDeploymentId());
      result.add(r);
    }
    return result;
  }

  /**
   * 删除单个流程定义（仅该版本；部署下还有其他版本时保留部署）。
   *
   * <p>存在该定义的在跑实例时拒删（否则会断开实例与定义的关联，历史也查不到流程图）。
   */
  @Transactional
  public FlowableDtos.DeleteDefinitionResponse deleteProcessDefinition(String definitionId) {
    ProcessDefinition definition = requireDefinition(definitionId);
    long running = countRunningInstancesOfDefinition(definition.getId());
    if (running > 0) {
      throw new BusinessException(400, "该流程定义下存在运行中的实例 " + running + " 个，请先终止后再删除");
    }
    RepositoryService repositoryService = processEngine.getRepositoryService();
    repositoryService.deleteDeployment(definition.getDeploymentId(), true);
    log.info(
        "流程定义已删除: id={} key={} version={} deploymentId={}",
        definition.getId(),
        definition.getKey(),
        definition.getVersion(),
        definition.getDeploymentId());
    FlowableDtos.DeleteDefinitionResponse r = new FlowableDtos.DeleteDefinitionResponse();
    r.setDefinitionId(definition.getId());
    r.setDeploymentId(definition.getDeploymentId());
    r.setProcessKey(definition.getKey());
    r.setDeleted(true);
    return r;
  }

  /**
   * 删除整个部署（含该部署下的所有版本与流程模型）。
   *
   * <p>存在任意版本的在跑实例时拒删，避免静默杀死业务实例；需要先逐个终止。
   */
  @Transactional
  public FlowableDtos.DeleteDeploymentResponse deleteDeployment(String deploymentId) {
    RepositoryService repositoryService = processEngine.getRepositoryService();
    Deployment deployment =
        repositoryService.createDeploymentQuery().deploymentId(deploymentId).singleResult();
    if (deployment == null) {
      throw new BusinessException(404, "部署不存在: " + deploymentId);
    }
    List<ProcessDefinition> definitions =
        repositoryService.createProcessDefinitionQuery().deploymentId(deploymentId).list();
    for (ProcessDefinition definition : definitions) {
      long running = countRunningInstancesOfDefinition(definition.getId());
      if (running > 0) {
        throw new BusinessException(
            400,
            "流程 "
                + definition.getKey()
                + ":"
                + definition.getVersion()
                + " 存在运行中的实例 "
                + running
                + " 个，请先终止后再删除");
      }
    }
    repositoryService.deleteDeployment(deploymentId, true);
    log.info(
        "部署已删除: deploymentId={} name={} 定义数={}",
        deploymentId,
        deployment.getName(),
        definitions.size());
    FlowableDtos.DeleteDeploymentResponse r = new FlowableDtos.DeleteDeploymentResponse();
    r.setDeploymentId(deploymentId);
    r.setName(deployment.getName());
    r.setDeletedDefinitionCount(definitions.size());
    r.setDeleted(true);
    return r;
  }

  /** 统计指定流程定义版本下的在跑实例数。 */
  private long countRunningInstancesOfDefinition(String definitionId) {
    return processEngine
        .getRuntimeService()
        .createProcessInstanceQuery()
        .processDefinitionId(definitionId)
        .count();
  }

  public FlowableDtos.DiagramResponse getDefinitionDiagram(String definitionId) {
    ProcessDefinition definition = requireDefinition(definitionId);
    FlowableDtos.DiagramResponse r = new FlowableDtos.DiagramResponse();
    r.setXml(readModelXml(definition));
    r.setActiveActivityIds(List.of());
    return r;
  }

  /** 流程实例流程图（BPMN XML + 当前活动节点，前端高亮）。 */
  public FlowableDtos.DiagramResponse getInstanceDiagram(String instanceId) {
    String definitionId = resolveDefinitionIdOfInstance(instanceId);
    if (definitionId == null) {
      throw new BusinessException(404, "流程实例不存在或已结束（历史未保留定义）: " + instanceId);
    }
    ProcessDefinition definition = requireDefinition(definitionId);
    FlowableDtos.DiagramResponse r = new FlowableDtos.DiagramResponse();
    r.setXml(readModelXml(definition));
    r.setActiveActivityIds(activeActivityIds(instanceId));
    r.setCompletedActivityIds(completedActivityIds(instanceId, r.getActiveActivityIds()));
    return r;
  }

  private String readModelXml(ProcessDefinition definition) {
    try (InputStream in =
        processEngine.getRepositoryService().getProcessModel(definition.getId())) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (Exception e) {
      throw new BusinessException(404, "流程模型文件读取失败: " + e.getMessage());
    }
  }

  // ============================================================
  //  流程实例
  // ============================================================

  /** 启动流程实例（POST /start，可带初始变量与业务主键）。 */
  public FlowableDtos.ProcessInstanceResponse startProcess(FlowableDtos.StartProcessRequest req) {
    RepositoryService repositoryService = processEngine.getRepositoryService();
    ProcessDefinition definition =
        repositoryService
            .createProcessDefinitionQuery()
            .processDefinitionKey(req.getProcessKey())
            .latestVersion()
            .singleResult();
    if (definition == null) {
      throw new BusinessException(404, "流程定义不存在: " + req.getProcessKey());
    }
    RuntimeService runtimeService = processEngine.getRuntimeService();
    // 会签节点的集合变量按 BPMN 中声明的变量名写入，必须在流程走到会签节点前就位
    String definitionXml = readModelXml(definition);
    ProcessInstance instance;
    try {
      Map<String, Object> variables =
          req.getVariables() != null
              ? new java.util.HashMap<>(req.getVariables())
              : new java.util.HashMap<>();
      multiInstanceInjector.initMultiInstanceVariables(
          req.getProcessKey(), definitionXml, variables);
      instance =
          runtimeService
              .createProcessInstanceBuilder()
              .processDefinitionKey(req.getProcessKey())
              .businessKey(req.getBusinessKey())
              .variables(variables)
              .start();
    } catch (Exception e) {
      log.error("流程启动失败: key={}", req.getProcessKey(), e);
      throw new BusinessException(400, "流程启动失败: " + e.getMessage());
    }
    log.info("流程已启动: key={} instanceId={}", req.getProcessKey(), instance.getId());
    return instanceResponse(instance);
  }

  /** 启动流程实例（兼容旧接口：POST /start/{processKey}，无变量）。 */
  public FlowableDtos.ProcessInstanceResponse startProcessByKey(String processKey) {
    FlowableDtos.StartProcessRequest req = new FlowableDtos.StartProcessRequest();
    req.setProcessKey(processKey);
    return startProcess(req);
  }

  /** 流程实例状态。 */
  public FlowableDtos.ProcessInstanceResponse getInstance(String instanceId) {
    RuntimeService runtimeService = processEngine.getRuntimeService();
    ProcessInstance instance =
        runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).singleResult();
    if (instance != null) {
      return instanceResponse(instance);
    }
    HistoricProcessInstance historic =
        processEngine
            .getHistoryService()
            .createHistoricProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    if (historic == null) {
      throw new BusinessException(404, "流程实例不存在: " + instanceId);
    }
    FlowableDtos.ProcessInstanceResponse r = new FlowableDtos.ProcessInstanceResponse();
    r.setId(instanceId);
    r.setProcessDefinitionId(historic.getProcessDefinitionId());
    r.setBusinessKey(historic.getBusinessKey());
    r.setActivityIds(List.of());
    r.setActivityNames(List.of());
    r.setFinished(true);
    return r;
  }

  private FlowableDtos.ProcessInstanceResponse instanceResponse(ProcessInstance instance) {
    FlowableDtos.ProcessInstanceResponse r = new FlowableDtos.ProcessInstanceResponse();
    r.setId(instance.getId());
    r.setProcessDefinitionId(instance.getProcessDefinitionId());
    r.setBusinessKey(instance.getBusinessKey());
    List<ActivityInstance> activities =
        processEngine
            .getRuntimeService()
            .createActivityInstanceQuery()
            .processInstanceId(instance.getId())
            .unfinished()
            .list();
    r.setActivityIds(activities.stream().map(ActivityInstance::getActivityId).toList());
    r.setActivityNames(activities.stream().map(ActivityInstance::getActivityName).toList());
    r.setFinished(false);
    return r;
  }

  /** 已走过的历史节点 ID（去重，排除当前激活节点；含连线与网关，用于展示完整路径）， 供流程图着色展示流程路径；已结束流程同样能拿到完整路径。 */
  private List<String> completedActivityIds(String instanceId, List<String> activeIds) {
    return processEngine
        .getHistoryService()
        .createHistoricActivityInstanceQuery()
        .processInstanceId(instanceId)
        .finished()
        .list()
        .stream()
        .map(org.flowable.engine.history.HistoricActivityInstance::getActivityId)
        .filter(id -> !activeIds.contains(id))
        .distinct()
        .toList();
  }

  private List<String> activeActivityIds(String instanceId) {
    return processEngine
        .getRuntimeService()
        .createActivityInstanceQuery()
        .processInstanceId(instanceId)
        .unfinished()
        .list()
        .stream()
        .map(ActivityInstance::getActivityId)
        .toList();
  }

  // ============================================================
  //  任务
  // ============================================================

  /**
   * 任务列表（多条件过滤，全部为空时查全部）。
   *
   * <p>注意：Flowable 6.8 的 taskAssignee(null) / taskCandidateUser(null) 会抛
   * FlowableIllegalArgumentException，必须判空后才可调。
   *
   * @param assignee 办理人
   * @param candidateUser 候选用户（含未被领取的候选任务）
   * @param candidateGroup 候选组（匹配 JWT roles）
   * @param processInstanceId 流程实例 ID
   * @param processDefinitionKey 流程定义 key
   */
  public List<FlowableDtos.TaskResponse> listTasks(
      String assignee,
      String candidateUser,
      String candidateGroup,
      String processInstanceId,
      String processDefinitionKey) {
    TaskService taskService = processEngine.getTaskService();
    var query = taskService.createTaskQuery().orderByTaskCreateTime().desc();
    if (isPresent(assignee)) {
      query = query.taskAssignee(assignee.trim());
    }
    if (isPresent(candidateUser)) {
      query = query.taskCandidateUser(candidateUser.trim());
    }
    if (isPresent(candidateGroup)) {
      query = query.taskCandidateGroup(candidateGroup.trim());
    }
    if (isPresent(processInstanceId)) {
      query = query.processInstanceId(processInstanceId.trim());
    }
    if (isPresent(processDefinitionKey)) {
      query = query.processDefinitionKey(processDefinitionKey.trim());
    }
    List<Task> tasks = query.list();
    // 批量查流程定义名称，避免逐条查库（N+1）
    Map<String, String> definitionNames = new HashMap<>();
    Set<String> definitionIds =
        tasks.stream()
            .map(Task::getProcessDefinitionId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    if (!definitionIds.isEmpty()) {
      for (ProcessDefinition definition :
          processEngine.getRepositoryService().createProcessDefinitionQuery().list()) {
        if (definitionIds.contains(definition.getId())) {
          definitionNames.put(definition.getId(), definition.getName());
        }
      }
    }
    return tasks.stream().map(task -> toTaskResponse(task, definitionNames)).toList();
  }

  /**
   * 流程实例分页列表（含已结束实例）。
   *
   * <p>白名单过滤：流程 key、业务 Key 精确匹配；按开始时间倒序。
   */
  public FlowableDtos.ProcessInstanceListResponse listProcessInstances(
      String processDefinitionKey, String businessKey, int page, int pageSize) {
    int safePage = Math.max(page, 1);
    int safePageSize = Math.min(Math.max(pageSize, 1), 100);
    var query = processEngine.getHistoryService().createHistoricProcessInstanceQuery();
    if (isPresent(processDefinitionKey)) {
      query = query.processDefinitionKey(processDefinitionKey.trim());
    }
    if (isPresent(businessKey)) {
      query = query.processInstanceBusinessKey(businessKey.trim());
    }
    long total = query.count();
    List<HistoricProcessInstance> instances =
        query
            .orderByProcessInstanceStartTime()
            .desc()
            .listPage((safePage - 1) * safePageSize, safePageSize);
    List<FlowableDtos.ProcessInstanceListItem> items =
        instances.stream().map(this::toInstanceListItem).toList();
    FlowableDtos.ProcessInstanceListResponse response =
        new FlowableDtos.ProcessInstanceListResponse();
    response.setTotal(total);
    response.setItems(items);
    return response;
  }

  private FlowableDtos.ProcessInstanceListItem toInstanceListItem(
      HistoricProcessInstance historic) {
    FlowableDtos.ProcessInstanceListItem item = new FlowableDtos.ProcessInstanceListItem();
    item.setId(historic.getId());
    item.setProcessDefinitionKey(historic.getProcessDefinitionKey());
    item.setProcessDefinitionName(historic.getProcessDefinitionName());
    item.setProcessDefinitionVersion(historic.getProcessDefinitionVersion());
    item.setBusinessKey(historic.getBusinessKey());
    item.setStartUserId(historic.getStartUserId());
    item.setStartTime(historic.getStartTime());
    item.setEndTime(historic.getEndTime());
    item.setStatus(resolveStatus(historic));
    return item;
  }

  private static String resolveStatus(HistoricProcessInstance historic) {
    if (historic.getEndTime() == null) {
      return "进行中";
    }
    String reason = historic.getDeleteReason();
    return reason != null && reason.contains("terminate") ? "已终止" : "已完成";
  }

  private String resolveUserName(String userId) {
    if (userId == null || userId.isBlank()) return null;
    ProcessUserNameResolver resolver = userNameResolverProvider.getIfAvailable();
    return resolver == null ? null : resolver.resolveName(userId);
  }

  /** 字符串参数是否有效（非 null 且非空白）。 */
  private static boolean isPresent(String value) {
    return value != null && !value.isBlank();
  }

  /** Task 实体 → 前端 DTO（避开引擎实体在命令上下文外序列化懒加载属性的 NPE）。 */
  private FlowableDtos.TaskResponse toTaskResponse(Task task, Map<String, String> definitionNames) {
    FlowableDtos.TaskResponse r = new FlowableDtos.TaskResponse();
    r.setId(task.getId());
    r.setName(task.getName());
    r.setDescription(task.getDescription());
    r.setAssignee(task.getAssignee());
    r.setAssigneeName(resolveUserName(task.getAssignee()));
    r.setCreateTime(task.getCreateTime());
    r.setProcessInstanceId(task.getProcessInstanceId());
    r.setProcessDefinitionId(task.getProcessDefinitionId());
    String name = definitionNames.get(task.getProcessDefinitionId());
    // 定义名为空时回退到 id 里的流程 key（格式 key:version:deploymentId）
    String definitionId = task.getProcessDefinitionId();
    String fallbackKey = definitionId == null ? null : definitionId.split(":")[0];
    r.setProcessDefinitionName(name == null || name.isBlank() ? fallbackKey : name);
    return r;
  }

  /** 任务详情（含节点配置与流程变量）。 */
  public FlowableDtos.TaskDetailResponse getTaskDetail(String taskId) {
    TaskService taskService = processEngine.getTaskService();
    Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
    if (task == null) {
      throw new BusinessException(404, "任务不存在: " + taskId);
    }
    FlowableDtos.TaskDetailResponse r = new FlowableDtos.TaskDetailResponse();
    r.setId(task.getId());
    r.setName(task.getName());
    r.setDescription(task.getDescription());
    r.setAssignee(task.getAssignee());
    r.setProcessInstanceId(task.getProcessInstanceId());
    r.setProcessDefinitionId(task.getProcessDefinitionId());
    String definitionKey = resolveDefinitionKey(task.getProcessDefinitionId());
    r.setProcessDefinitionKey(definitionKey);
    r.setTaskDefinitionKey(task.getTaskDefinitionKey());
    r.setCreateTime(task.getCreateTime());
    if (definitionKey != null) {
      r.setNodeConfig(nodeConfigService.getConfig(definitionKey, task.getTaskDefinitionKey()));
    }
    r.setVariables(taskService.getVariables(taskId));
    return r;
  }

  /** 兼容旧接口：直接完成任务（不带审批语义）。 */
  @Transactional
  public void completeTask(String taskId) {
    Task task = requireTask(taskId);
    requireApprovalPermission(task);
    processEngine.getTaskService().complete(taskId);
    log.info("任务已完成: taskId={}", taskId);
  }

  // ============================================================
  //  审批（通过 / 退回）
  // ============================================================

  /**
   * 审批：approve 通过 / reject 退回。
   *
   * <p>退回优先走 changeActivityState 跳转（显式目标或节点配置目标）；无目标时完成任务， 交由 BPMN 条件分支决定。
   *
   * <p>会签节点（BPMN 原生 multiInstanceLoopCharacteristics）不需要特殊处理：引擎为每个会签人各创建一个任务， 完成自己的任务后引擎按
   * completionCondition 自动判定是否流出节点。
   */
  @Transactional
  public FlowableDtos.ApprovalResponse approve(String taskId, FlowableDtos.ApprovalRequest req) {
    Task task = requireTask(taskId);
    requireApprovalPermission(task);
    if (!"approve".equals(req.getAction()) && !"reject".equals(req.getAction())) {
      throw new BusinessException(400, "审批动作不合法，仅支持 approve/reject");
    }
    boolean approve = "approve".equals(req.getAction());

    TaskService taskService = processEngine.getTaskService();
    Map<String, Object> vars = new java.util.HashMap<>();
    // 结果/审批人变量名允许每个审批节点自行约定（前端画流程时决定），未配置则用平台默认名
    FlowableNodeConfigEntity nodeConfig = loadNodeConfig(task);
    String resultVariable =
        variableName(nodeConfig == null ? null : nodeConfig.getResultVariable(), VAR_APPROVED);
    String approverVariable =
        variableName(nodeConfig == null ? null : nodeConfig.getApproverVariable(), VAR_APPROVED_BY);
    vars.put(resultVariable, approve);
    vars.put(approverVariable, CurrentUser.id());
    // 记录本次实际使用的变量名，流程结束回写时按此读取（不同节点可各配各的名字）
    vars.put(
        VAR_APPROVAL_SCHEMA,
        Map.of(SCHEMA_KEY_RESULT, resultVariable, SCHEMA_KEY_APPROVER, approverVariable));
    vars.put(VAR_APPROVED_AT, new Date());
    if (req.getVariables() != null) {
      vars.putAll(req.getVariables());
    }
    if (req.getComment() != null && !req.getComment().isBlank()) {
      taskService.addComment(
          taskId, task.getProcessInstanceId(), COMMENT_TYPE_APPROVAL, req.getComment().trim());
    }

    String targetActivityId = resolveRejectTarget(task, nodeConfig, req);
    if (!approve && targetActivityId != null) {
      moveActivity(task.getProcessInstanceId(), task.getTaskDefinitionKey(), targetActivityId);
      log.info("审批退回（跳转）: taskId={} -> {} by={}", taskId, targetActivityId, CurrentUser.id());
    } else {
      taskService.complete(taskId, vars);
      log.info("审批{}: taskId={} by={}", approve ? "通过" : "驳回", taskId, CurrentUser.id());
    }
    return approvalResponse(task, req);
  }

  /** 查任务所在节点的配置；查不到返回 null。 */
  private FlowableNodeConfigEntity loadNodeConfig(Task task) {
    String definitionKey = resolveDefinitionKey(task.getProcessDefinitionId());
    return definitionKey == null
        ? null
        : nodeConfigMapper.selectByNodeKey(definitionKey, task.getTaskDefinitionKey());
  }

  /** 变量名：配置了用配置值，否则用默认名。 */
  private String variableName(String configured, String defaultValue) {
    String value = trimToNull(configured);
    return value == null ? defaultValue : value;
  }

  /** 退回目标：请求显式指定 > 节点配置 rejectTarget > null（走 BPMN 条件分支）。 */
  private String resolveRejectTarget(
      Task task, FlowableNodeConfigEntity nodeConfig, FlowableDtos.ApprovalRequest req) {
    if (req.getTargetActivityId() != null && !req.getTargetActivityId().isBlank()) {
      return req.getTargetActivityId().trim();
    }
    return nodeConfig == null ? null : nodeConfig.getRejectTarget();
  }

  private FlowableDtos.ApprovalResponse approvalResponse(
      Task task, FlowableDtos.ApprovalRequest req) {
    FlowableDtos.ApprovalResponse r = new FlowableDtos.ApprovalResponse();
    r.setTaskId(task.getId());
    r.setAction(req.getAction());
    r.setComment(req.getComment());
    ProcessInstance instance =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(task.getProcessInstanceId())
            .singleResult();
    r.setProcessFinished(instance == null);
    r.setActiveActivityIds(instance == null ? List.of() : activeActivityIds(instance.getId()));
    return r;
  }

  // ============================================================
  //  流程终止 / 节点跳转
  // ============================================================

  /**
   * 终止流程实例（强删运行态，保留历史）。
   *
   * <p>权限：发起人或 admin。终止后流程下所有待办任务消失，历史与节点事件保留（供审计查询）。
   *
   * @param instanceId 流程实例 ID
   * @param req 终止请求（reason 可选）
   */
  @Transactional
  public FlowableDtos.TerminateResponse terminate(
      String instanceId, FlowableDtos.TerminateRequest req) {
    ProcessInstance instance =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    if (instance == null) {
      throw new BusinessException(404, "流程实例不存在或已结束: " + instanceId);
    }
    requireInstancePermission(instance);
    String reason = req == null ? null : trimToNull(req.getReason());
    String deleteReason = reason == null ? DEFAULT_TERMINATE_REASON : reason;
    processEngine.getRuntimeService().deleteProcessInstance(instanceId, deleteReason);
    log.info("流程已终止: instanceId={} reason={} by={}", instanceId, deleteReason, CurrentUser.id());
    FlowableDtos.TerminateResponse r = new FlowableDtos.TerminateResponse();
    r.setProcessInstanceId(instanceId);
    r.setReason(deleteReason);
    r.setFinished(true);
    return r;
  }

  /**
   * 节点自由跳转（与审批驳回解耦）。权限：发起人或 admin。
   *
   * <p>sourceActivityId 缺省取当前活动节点；存在多个当前节点时必须显式指定，避免跳错。 目标节点必须存在于 BPMN 模型中。
   */
  @Transactional
  public FlowableDtos.MoveResponse move(String instanceId, FlowableDtos.MoveRequest req) {
    ProcessInstance instance =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    if (instance == null) {
      throw new BusinessException(404, "流程实例不存在或已结束: " + instanceId);
    }
    requireInstancePermission(instance);
    String target = trimToNull(req.getTargetActivityId());
    if (target == null) {
      throw new BusinessException(400, "目标节点不能为空");
    }
    String source = resolveMoveSource(instanceId, req.getSourceActivityId(), target);
    if (req.getVariables() != null && !req.getVariables().isEmpty()) {
      processEngine.getRuntimeService().setVariables(instanceId, req.getVariables());
    }
    moveActivity(instanceId, source, target);
    if (req.getComment() != null && !req.getComment().isBlank()) {
      log.info(
          "节点跳转: instanceId={} {} -> {} comment={} by={}",
          instanceId,
          source,
          target,
          req.getComment().trim(),
          CurrentUser.id());
    } else {
      log.info("节点跳转: instanceId={} {} -> {} by={}", instanceId, source, target, CurrentUser.id());
    }
    FlowableDtos.MoveResponse r = new FlowableDtos.MoveResponse();
    r.setProcessInstanceId(instanceId);
    r.setSourceActivityId(source);
    r.setTargetActivityId(target);
    ProcessInstance after =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    r.setProcessFinished(after == null);
    r.setActiveActivityIds(after == null ? List.of() : activeActivityIds(instanceId));
    return r;
  }

  /**
   * 查询实例下特设子流程的可执行活动。权限：发起人或 admin。
   *
   * <p>特设子流程（adHocSubProcess）与嵌入式子流程的差异：内部节点没有顺序流， 进入子流程后不会自动生成任务，必须由外部显式选择“执行哪个内部活动”。
   * 本方法返回可选的活动，供前端展示给业务人选择。
   *
   * @param instanceId 流程实例 ID
   */
  public FlowableDtos.AdhocActivitiesResponse listAdhocActivities(String instanceId) {
    ProcessInstance instance = requireRunningInstance(instanceId);
    requireInstancePermission(instance);
    Execution adhoc = requireAdhocExecution(instanceId);
    List<FlowNode> enabled =
        processEngine.getRuntimeService().getEnabledActivitiesFromAdhocSubProcess(adhoc.getId());
    List<FlowableDtos.AdhocActivityResponse> activities = new ArrayList<>();
    for (FlowNode node : enabled) {
      FlowableDtos.AdhocActivityResponse item = new FlowableDtos.AdhocActivityResponse();
      item.setActivityId(node.getId());
      item.setActivityName(node.getName());
      item.setActivityType(activityTypeOf(node));
      activities.add(item);
    }
    FlowableDtos.AdhocActivitiesResponse r = new FlowableDtos.AdhocActivitiesResponse();
    r.setProcessInstanceId(instanceId);
    r.setAdhocActivityId(adhoc.getActivityId());
    r.setActivities(activities);
    return r;
  }

  /**
   * 在特设子流程中执行指定内部活动。权限：发起人或 admin。
   *
   * @param instanceId 流程实例 ID
   * @param req 要执行的活动 ID
   */
  @Transactional
  public FlowableDtos.AdhocOperationResponse executeAdhocActivity(
      String instanceId, FlowableDtos.AdhocExecuteRequest req) {
    ProcessInstance instance = requireRunningInstance(instanceId);
    requireInstancePermission(instance);
    Execution adhoc = requireAdhocExecution(instanceId);
    String adhocActivityId = adhoc.getActivityId();
    String activityId = trimToNull(req.getActivityId());
    boolean enabled =
        processEngine
            .getRuntimeService()
            .getEnabledActivitiesFromAdhocSubProcess(adhoc.getId())
            .stream()
            .anyMatch(node -> activityId != null && activityId.equals(node.getId()));
    if (!enabled) {
      throw new BusinessException(400, "该活动不在特设子流程的可执行列表中: " + activityId);
    }
    processEngine.getRuntimeService().executeActivityInAdhocSubProcess(adhoc.getId(), activityId);
    log.info(
        "特设子流程已执行活动: instanceId={} adhoc={} activity={} by={}",
        instanceId,
        adhocActivityId,
        activityId,
        CurrentUser.id());
    return adhocResult(instanceId, adhocActivityId, activityId);
  }

  /**
   * 完成特设子流程（后续到结束节点）。权限：发起人或 admin。
   *
   * <p>特设子流程不会因内部活动做完而自动结束（它没有顺序流），必须显式完成。
   *
   * @param instanceId 流程实例 ID
   */
  @Transactional
  public FlowableDtos.AdhocOperationResponse completeAdhocSubProcess(String instanceId) {
    ProcessInstance instance = requireRunningInstance(instanceId);
    requireInstancePermission(instance);
    Execution adhoc = requireAdhocExecution(instanceId);
    String adhocActivityId = adhoc.getActivityId();
    ensureNoRunningChildOfAdhoc(instanceId, adhocActivityId);
    processEngine.getRuntimeService().completeAdhocSubProcess(adhoc.getId());
    log.info(
        "特设子流程已完成: instanceId={} adhoc={} by={}", instanceId, adhocActivityId, CurrentUser.id());
    return adhocResult(instanceId, adhocActivityId, null);
  }

  /** 引擎在 ACT_RU_ACTINST.ACT_TYPE_ 中记录的特设子流程类型名（容器实测确认，非 adHocSubProcess）。 */
  private static final String ACTIVITY_TYPE_ADHOC_SUB_PROCESS = "adhocSubProcess";

  /**
   * 校验特设子流程下无未完成的子活动。
   *
   * <p>引擎语义：子执行未完成时不允许结束特设子流程（比如此前已执行的任务还没处理完）。 引擎会抛 FlowableException，这里提前转成 400 与可读提示，避免以 500 暴露。
   */
  private void ensureNoRunningChildOfAdhoc(String instanceId, String adhocActivityId) {
    List<String> runningChildren =
        processEngine
            .getRuntimeService()
            .createActivityInstanceQuery()
            .processInstanceId(instanceId)
            .unfinished()
            .list()
            .stream()
            .map(ActivityInstance::getActivityId)
            .filter(id -> !adhocActivityId.equals(id))
            .distinct()
            .toList();
    if (!runningChildren.isEmpty()) {
      throw new BusinessException(400, "特设子流程还有未完成的活动，请先处理完: " + runningChildren);
    }
  }

  /**
   * 当前实例的特设子流程执行实例；不在特设子流程中抛 400。
   *
   * <p>注意：引擎的 getEnabledActivitiesFromAdhocSubProcess / executeActivityInAdhocSubProcess /
   * completeAdhocSubProcess 参数都是“特设子流程自己的执行实例 ID”，不是流程实例 ID （传流程实例 ID 会报 current flow element is
   * not an ad-hoc sub process）。
   */
  private Execution requireAdhocExecution(String instanceId) {
    ActivityInstance adhocActivity =
        processEngine
            .getRuntimeService()
            .createActivityInstanceQuery()
            .processInstanceId(instanceId)
            .unfinished()
            .activityType(ACTIVITY_TYPE_ADHOC_SUB_PROCESS)
            .list()
            .stream()
            .findFirst()
            .orElse(null);
    if (adhocActivity == null) {
      throw new BusinessException(400, "该流程实例当前不在特设子流程中: " + instanceId);
    }
    Execution execution =
        processEngine
            .getRuntimeService()
            .createExecutionQuery()
            .processInstanceId(instanceId)
            .activityId(adhocActivity.getActivityId())
            .list()
            .stream()
            .findFirst()
            .orElse(null);
    if (execution == null) {
      throw new BusinessException(400, "特设子流程执行实例不存在: " + instanceId);
    }
    return execution;
  }

  /** 组装特设子流程操作结果。 */
  private FlowableDtos.AdhocOperationResponse adhocResult(
      String instanceId, String adhocActivityId, String activityId) {
    ProcessInstance after =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    FlowableDtos.AdhocOperationResponse r = new FlowableDtos.AdhocOperationResponse();
    r.setProcessInstanceId(instanceId);
    r.setAdhocActivityId(adhocActivityId);
    r.setActivityId(activityId);
    r.setProcessFinished(after == null);
    r.setActiveActivityIds(after == null ? List.of() : activeActivityIds(instanceId));
    return r;
  }

  /** 取 FlowNode 的 BPMN 元素类型名（用于前端展示与选择）。 */
  private String activityTypeOf(FlowNode node) {
    String simpleName = node.getClass().getSimpleName();
    return Character.toLowerCase(simpleName.charAt(0)) + simpleName.substring(1);
  }

  /** 取运行中的流程实例（不存在或已结束抛 404）。 */
  private ProcessInstance requireRunningInstance(String instanceId) {
    ProcessInstance instance =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    if (instance == null) {
      throw new BusinessException(404, "流程实例不存在或已结束: " + instanceId);
    }
    return instance;
  }

  /**
   * 触发接收任务（receiveTask）：引擎级 runtimeService.trigger。权限：发起人或 admin。
   *
   * <p>receiveTask 是等待型节点，进入后流程原地暂停，必须外部触发才能继续。 本方法会找出该实例下所有未完成的 receiveTask 活动实例并逐一触发（并行场景一次全部推进），
   * 避免调用方为了并行分支手动触发多次。
   *
   * @param instanceId 流程实例 ID
   * @param req 触发请求（variables / comment 均可选）
   */
  @Transactional
  public FlowableDtos.ReceiveTriggerResponse triggerReceiveTask(
      String instanceId, FlowableDtos.ReceiveTriggerRequest req) {
    ProcessInstance instance =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    if (instance == null) {
      throw new BusinessException(404, "流程实例不存在或已结束: " + instanceId);
    }
    requireInstancePermission(instance);
    List<String> receiveActivityIds = receiveTaskActivityIds(instanceId);
    if (receiveActivityIds.isEmpty()) {
      throw new BusinessException(400, "该流程实例当前没有等待中的接收任务（receiveTask）: " + instanceId);
    }
    Map<String, Object> variables = req == null ? null : req.getVariables();
    for (String activityId : receiveActivityIds) {
      triggerExecutionOf(instanceId, activityId, variables);
    }
    ProcessInstance after =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    log.info(
        "接收任务已触发: instanceId={} activities={} finished={} by={}",
        instanceId,
        receiveActivityIds,
        after == null,
        CurrentUser.id());
    FlowableDtos.ReceiveTriggerResponse r = new FlowableDtos.ReceiveTriggerResponse();
    r.setProcessInstanceId(instanceId);
    r.setTriggeredActivityIds(receiveActivityIds);
    r.setProcessFinished(after == null);
    r.setActiveActivityIds(after == null ? List.of() : activeActivityIds(instanceId));
    return r;
  }

  /** 当前实例下未完成的 receiveTask 节点 activityId 列表。 */
  private List<String> receiveTaskActivityIds(String instanceId) {
    return processEngine
        .getRuntimeService()
        .createActivityInstanceQuery()
        .processInstanceId(instanceId)
        .unfinished()
        .activityType("receiveTask")
        .list()
        .stream()
        .map(ActivityInstance::getActivityId)
        .distinct()
        .toList();
  }

  /** 按 activityId 找执行实例并触发（receiveTask 的执行即其活动实例）。 */
  private void triggerExecutionOf(
      String instanceId, String activityId, Map<String, Object> variables) {
    List<org.flowable.engine.runtime.Execution> executions =
        processEngine
            .getRuntimeService()
            .createExecutionQuery()
            .processInstanceId(instanceId)
            .activityId(activityId)
            .list();
    if (executions.isEmpty()) {
      throw new BusinessException(400, "接收任务执行实例不存在: " + activityId);
    }
    for (org.flowable.engine.runtime.Execution execution : executions) {
      try {
        if (variables == null || variables.isEmpty()) {
          processEngine.getRuntimeService().trigger(execution.getId());
        } else {
          processEngine.getRuntimeService().trigger(execution.getId(), variables);
        }
      } catch (Exception e) {
        log.error("接收任务触发失败: instanceId={} activityId={}", instanceId, activityId, e);
        throw new BusinessException(400, "接收任务触发失败: " + e.getMessage());
      }
    }
  }

  /** 跳转源节点：显式指定优先；否则取当前活动节点（多于 1 个时报错要求指定）。 */
  private String resolveMoveSource(String instanceId, String requested, String target) {
    String source = trimToNull(requested);
    if (source != null) {
      return source;
    }
    List<String> active = activeActivityIds(instanceId);
    if (active.size() == 1) {
      return active.get(0);
    }
    if (active.isEmpty()) {
      throw new BusinessException(400, "流程当前无活动节点（可能已结束），无法跳转");
    }
    throw new BusinessException(400, "流程当前存在多个活动节点，请指定 sourceActivityId: " + active);
  }

  /** 引擎级节点跳转：取消源节点任务并在目标节点重新创建。 */
  private void moveActivity(String instanceId, String sourceActivityId, String targetActivityId) {
    try {
      processEngine
          .getRuntimeService()
          .createChangeActivityStateBuilder()
          .processInstanceId(instanceId)
          .moveActivityIdTo(sourceActivityId, targetActivityId)
          .changeState();
    } catch (Exception e) {
      log.error(
          "节点跳转失败: instanceId={} {} -> {}", instanceId, sourceActivityId, targetActivityId, e);
      throw new BusinessException(400, "节点跳转失败: " + e.getMessage());
    }
  }

  /**
   * 流程实例操作权限：发起人本人或 admin。
   *
   * <p>发起人从历史流程实例的 startUserId 读取（运行态实例不直接带该字段）。
   */
  private void requireInstancePermission(ProcessInstance instance) {
    String userId = CurrentUser.id();
    if (ROLE_ADMIN.equals(userId) || CurrentUser.roles().contains(ROLE_ADMIN)) {
      return;
    }
    HistoricProcessInstance historic =
        processEngine
            .getHistoryService()
            .createHistoricProcessInstanceQuery()
            .processInstanceId(instance.getId())
            .singleResult();
    String startUserId = historic == null ? null : historic.getStartUserId();
    if (userId.equals(startUserId)) {
      return;
    }
    throw new BusinessException(403, "无权操作该流程实例: 仅发起人或管理员可终止/跳转");
  }

  // ============================================================
  //  协助 / 转办
  // ============================================================

  /**
   * 添加协办人。
   *
   * <p>协办人以候选用户身份加入任务：可办理（approve/complete），原办理人仍保留办理权。 对已办结任务、重复添加同一人幂等。
   */
  @Transactional
  public FlowableDtos.AssistResponse addAssistUsers(String taskId, FlowableDtos.AssistRequest req) {
    Task task = requireTask(taskId);
    requireApprovalPermission(task);
    TaskService taskService = processEngine.getTaskService();
    for (String raw : new LinkedHashSet<>(req.getUserIds())) {
      String userId = trimToNull(raw);
      if (userId == null || userId.equals(task.getAssignee())) {
        continue;
      }
      taskService.addUserIdentityLink(taskId, userId, IdentityLinkType.CANDIDATE);
      log.info("已添加协办人: taskId={} userId={} by={}", taskId, userId, CurrentUser.id());
    }
    FlowableDtos.AssistResponse r = new FlowableDtos.AssistResponse();
    r.setTaskId(taskId);
    r.setAssistUserIds(assistUserIds(task));
    return r;
  }

  /** 任务的协办人列表（候选用户，不含当前办理人）。 */
  private List<String> assistUserIds(Task task) {
    Set<String> result = new LinkedHashSet<>();
    for (IdentityLink link : processEngine.getTaskService().getIdentityLinksForTask(task.getId())) {
      if (IdentityLinkType.CANDIDATE.equals(link.getType())
          && link.getUserId() != null
          && !link.getUserId().equals(task.getAssignee())) {
        result.add(link.getUserId());
      }
    }
    return new ArrayList<>(result);
  }

  /** 任务转办：改派给新办理人，原办理人失去办理权。权限：当前办理人或管理员。 */
  @Transactional
  public FlowableDtos.TransferResponse transfer(String taskId, FlowableDtos.TransferRequest req) {
    Task task = requireTask(taskId);
    String targetUserId = trimToNull(req.getTargetUserId());
    if (targetUserId == null) {
      throw new BusinessException(400, "转办目标人不能为空");
    }
    String currentUserId = CurrentUser.id();
    boolean isAdmin = ROLE_ADMIN.equals(currentUserId) || CurrentUser.roles().contains(ROLE_ADMIN);
    if (!isAdmin) {
      if (task.getAssignee() == null) {
        throw new BusinessException(403, "任务尚未领取，不能转办（请先由候选人领取）");
      }
      if (!currentUserId.equals(task.getAssignee())) {
        throw new BusinessException(403, "仅当前办理人或管理员可转办该任务");
      }
    }
    if (targetUserId.equals(task.getAssignee())) {
      throw new BusinessException(400, "转办目标人与当前办理人相同");
    }
    String fromUserId = task.getAssignee();
    processEngine.getTaskService().setAssignee(taskId, targetUserId);
    log.info(
        "任务已转办: taskId={} from={} to={} by={}", taskId, fromUserId, targetUserId, currentUserId);
    FlowableDtos.TransferResponse r = new FlowableDtos.TransferResponse();
    r.setTaskId(taskId);
    r.setFromUserId(fromUserId);
    r.setToUserId(targetUserId);
    return r;
  }

  // ============================================================
  //  节点事件查询
  // ============================================================

  /** 流程实例的节点事件列表（含节点内容）。 */
  public List<FlowableDtos.NodeEventResponse> listNodeEvents(String processInstanceId) {
    List<FlowableNodeEventEntity> entities =
        nodeEventMapper.selectList(
            new LambdaQueryWrapper<FlowableNodeEventEntity>()
                .eq(FlowableNodeEventEntity::getProcessInstanceId, processInstanceId)
                .orderByAsc(FlowableNodeEventEntity::getId));
    return entities.stream().map(this::toEventResponse).toList();
  }

  /** 单条节点事件。 */
  public FlowableDtos.NodeEventResponse getNodeEvent(Long id) {
    FlowableNodeEventEntity entity = nodeEventMapper.selectById(id);
    if (entity == null) {
      throw new BusinessException(404, "节点事件不存在: " + id);
    }
    return toEventResponse(entity);
  }

  private FlowableDtos.NodeEventResponse toEventResponse(FlowableNodeEventEntity e) {
    FlowableDtos.NodeEventResponse r = new FlowableDtos.NodeEventResponse();
    r.setId(e.getId());
    r.setProcessInstanceId(e.getProcessInstanceId());
    r.setProcessDefinitionKey(e.getProcessDefinitionKey());
    r.setActivityId(e.getActivityId());
    r.setActivityName(e.getActivityName());
    r.setEventType(e.getEventType());
    r.setNodeContext(e.getNodeContext());
    r.setOccurredAt(e.getOccurredAt());
    return r;
  }

  // ============================================================
  //  内部工具
  // ============================================================

  private Task requireTask(String taskId) {
    Task task = processEngine.getTaskService().createTaskQuery().taskId(taskId).singleResult();
    if (task == null) {
      throw new BusinessException(404, "任务不存在或已完成: " + taskId);
    }
    return task;
  }

  private ProcessDefinition requireDefinition(String definitionId) {
    ProcessDefinition definition =
        processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionId(definitionId)
            .singleResult();
    if (definition == null) {
      throw new BusinessException(404, "流程定义不存在: " + definitionId);
    }
    return definition;
  }

  /** 审批权限：办理人 / 候选用户 / 候选角色（匹配当前 JWT roles）/ admin。 */
  private void requireApprovalPermission(Task task) {
    String userId = CurrentUser.id();
    List<String> roles = CurrentUser.roles();
    if (ROLE_ADMIN.equals(userId) || roles.contains(ROLE_ADMIN)) {
      return;
    }
    if (userId.equals(task.getAssignee())) {
      return;
    }
    // 候选用户 / 候选角色存于身份关联表，经 taskService 查询（6.8 公开 API 无直接读取方法，
    // 用 taskCandidateUser / taskCandidateGroup 反查当前用户是否可处理该任务）
    TaskService taskService = processEngine.getTaskService();
    boolean candidateUser =
        taskService.createTaskQuery().taskId(task.getId()).taskCandidateUser(userId).count() == 1;
    if (candidateUser) {
      return;
    }
    if (!roles.isEmpty()) {
      boolean candidateGroup =
          roles.stream()
              .anyMatch(
                  role ->
                      taskService
                              .createTaskQuery()
                              .taskId(task.getId())
                              .taskCandidateGroup(role)
                              .count()
                          == 1);
      if (candidateGroup) {
        return;
      }
    }
    throw new BusinessException(403, "无权处理该任务: 不是办理人、候选用户或候选角色");
  }

  private String resolveDefinitionKey(String definitionId) {
    if (definitionId == null || definitionId.isBlank()) {
      return null;
    }
    ProcessDefinition definition =
        processEngine
            .getRepositoryService()
            .createProcessDefinitionQuery()
            .processDefinitionId(definitionId)
            .singleResult();
    return definition == null ? null : definition.getKey();
  }

  private String trimToNull(String s) {
    if (s == null) {
      return null;
    }
    String trimmed = s.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private String resolveDefinitionIdOfInstance(String instanceId) {
    ProcessInstance instance =
        processEngine
            .getRuntimeService()
            .createProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    if (instance != null) {
      return instance.getProcessDefinitionId();
    }
    HistoricProcessInstance historic =
        processEngine
            .getHistoryService()
            .createHistoricProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    return historic == null ? null : historic.getProcessDefinitionId();
  }
}
