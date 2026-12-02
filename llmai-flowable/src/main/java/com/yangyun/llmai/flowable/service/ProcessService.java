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
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.engine.runtime.ActivityInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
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

  /** 审批结果流程变量名（BPMN 条件分支引用）。 */
  public static final String VAR_APPROVED = "approved";

  /** 审批人流程变量名。 */
  public static final String VAR_APPROVED_BY = "approvedBy";

  /** 审批时间流程变量名。 */
  public static final String VAR_APPROVED_AT = "approvedAt";

  /** 评论类型：审批意见。 */
  private static final String COMMENT_TYPE_APPROVAL = "approval";

  /** 超管角色（RBAC 内置），拥有所有任务的审批权。 */
  private static final String ROLE_ADMIN = "admin";

  private final ProcessEngine processEngine;
  private final NodeConfigService nodeConfigService;
  private final FlowableNodeConfigMapper nodeConfigMapper;
  private final FlowableNodeEventMapper nodeEventMapper;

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
    RepositoryService repositoryService = processEngine.getRepositoryService();
    String resource = effectiveKey + ".bpmn20.xml";
    Deployment deployment;
    try {
      deployment =
          repositoryService
              .createDeployment()
              .name(processName != null && !processName.isBlank() ? processName : effectiveKey)
              .addString(resource, xml)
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

  /** 流程定义流程图（BPMN XML）。 */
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
    ProcessInstance instance;
    try {
      instance =
          runtimeService
              .createProcessInstanceBuilder()
              .processDefinitionKey(req.getProcessKey())
              .businessKey(req.getBusinessKey())
              .variables(req.getVariables() != null ? req.getVariables() : Map.of())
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
   * 任务列表（assignee 为空时查全部）。 注意：Flowable 6.8 的 taskAssignee(null) 会抛
   * FlowableIllegalArgumentException，必须判空后才可调。
   */
  public List<FlowableDtos.TaskResponse> listTasks(String assignee) {
    TaskService taskService = processEngine.getTaskService();
    var query = taskService.createTaskQuery().orderByTaskCreateTime().desc();
    if (assignee != null && !assignee.isBlank()) {
      query = query.taskAssignee(assignee.trim());
    }
    return query.list().stream().map(this::toTaskResponse).toList();
  }

  /** Task 实体 → 前端 DTO（避开引擎实体在命令上下文外序列化懒加载属性的 NPE）。 */
  private FlowableDtos.TaskResponse toTaskResponse(Task task) {
    FlowableDtos.TaskResponse r = new FlowableDtos.TaskResponse();
    r.setId(task.getId());
    r.setName(task.getName());
    r.setDescription(task.getDescription());
    r.setAssignee(task.getAssignee());
    r.setCreateTime(task.getCreateTime());
    r.setProcessInstanceId(task.getProcessInstanceId());
    r.setProcessDefinitionId(task.getProcessDefinitionId());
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
    vars.put(VAR_APPROVED, approve);
    vars.put(VAR_APPROVED_BY, CurrentUser.id());
    vars.put(VAR_APPROVED_AT, new Date());
    if (req.getVariables() != null) {
      vars.putAll(req.getVariables());
    }
    if (req.getComment() != null && !req.getComment().isBlank()) {
      taskService.addComment(
          taskId, task.getProcessInstanceId(), COMMENT_TYPE_APPROVAL, req.getComment().trim());
    }

    String targetActivityId = resolveRejectTarget(task, req);
    if (!approve && targetActivityId != null) {
      // 退回：跳转到目标节点（引擎会取消当前任务并在新节点创建任务）
      processEngine
          .getRuntimeService()
          .createChangeActivityStateBuilder()
          .processInstanceId(task.getProcessInstanceId())
          .moveActivityIdTo(task.getTaskDefinitionKey(), targetActivityId)
          .changeState();
      log.info("审批退回（跳转）: taskId={} -> {} by={}", taskId, targetActivityId, CurrentUser.id());
    } else {
      taskService.complete(taskId, vars);
      log.info("审批通过: taskId={} by={}", taskId, CurrentUser.id());
    }
    return approvalResponse(task, req);
  }

  /** 退回目标：请求显式指定 > 节点配置 rejectTarget > null（走 BPMN 条件分支）。 */
  private String resolveRejectTarget(Task task, FlowableDtos.ApprovalRequest req) {
    if (req.getTargetActivityId() != null && !req.getTargetActivityId().isBlank()) {
      return req.getTargetActivityId().trim();
    }
    String definitionKey = resolveDefinitionKey(task.getProcessDefinitionId());
    if (definitionKey == null) {
      return null;
    }
    FlowableNodeConfigEntity config =
        nodeConfigMapper.selectByNodeKey(definitionKey, task.getTaskDefinitionKey());
    return config == null ? null : config.getRejectTarget();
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
