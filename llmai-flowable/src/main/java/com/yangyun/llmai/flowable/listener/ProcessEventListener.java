package com.yangyun.llmai.flowable.listener;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.service.NodeAssigneeService;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.UserTask;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.event.FlowableActivityEvent;
import org.flowable.engine.delegate.event.FlowableProcessEngineEvent;
import org.flowable.engine.impl.util.CommandContextUtil;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.task.service.impl.persistence.entity.TaskEntityImpl;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 流程引擎全局事件监听器：节点角色绑定 + 节点开始/结果事件记录。
 *
 * <p>设计要点：
 *
 * <ul>
 *   <li>角色/用户绑定发生在任务创建（ENTITY_CREATED）回调内，直接修改内存中的任务实体
 *       （candidateGroups/candidateUsers），由引擎统一持久化——回调处于命令上下文内， 此时调 taskService 读库会读到未提交的脏读状态。公开
 *       Task 接口无候选组 API， 故按引擎实际派发的实现类型 {@link TaskEntityImpl} 处理。
 *   <li>节点开始/结果事件（ACTIVITY_STARTED/COMPLETED/CANCELLED）按节点配置开关写入 flowable_node_events；nodeContext
 *       为事件时刻的流程实例变量 JSON 快照 （"事件返回的节点相关内容"）。仅记录 userTask 节点，避免网关等结构节点产生噪音。
 *   <li>节点配置按 processDefinitionKey 本地缓存（TTL 60s），流程定义ID→key 永久缓存（定义ID不可变）。
 *   <li>事件回调中任何异常只记日志、不抛出，绝不影响流程推进。
 * </ul>
 */
@Slf4j
public class ProcessEventListener implements FlowableEventListener {

  /** 监听的活动事件类型：开始/完成/取消。 */
  private static final FlowableEngineEventType[] ACTIVITY_TYPES = {
    FlowableEngineEventType.ACTIVITY_STARTED,
    FlowableEngineEventType.ACTIVITY_COMPLETED,
    FlowableEngineEventType.ACTIVITY_CANCELLED
  };

  /** 用户任务活动类型（BPMN userTask 节点的 activityType）。 */
  private static final String ACTIVITY_TYPE_USER_TASK = "userTask";

  /** 兜底角色：系统管理员。 */
  private static final String ROLE_ADMIN = "admin";

  /** 用户启用状态（与 users.status 列一致）。 */
  private static final String STATUS_ACTIVE = "enabled";

  /** 兜底自动通过时写入的审批结果变量名。 */
  private static final String VAR_FALLBACK_APPROVED = "approved";

  /** 兜底自动通过时写入的审批人变量名。 */
  private static final String VAR_FALLBACK_APPROVER = "approvedBy";

  /** 兜底自动通过的任务描述标记，便于前端与排查识别。 */
  private static final String DESCRIPTION_AUTO_APPROVED = "范围内无办理人，已由系统管理员自动通过";

  /** 仅转交管理员、等待人工处理的任务描述标记。 */
  private static final String DESCRIPTION_WAITING_ADMIN = "范围内无办理人，已转交系统管理员人工审批";

  /** 节点配置缓存 TTL。 */
  private static final long CONFIG_CACHE_TTL_MILLIS = 60_000L;

  private final JdbcTemplate jdbcTemplate;
  private final ObjectMapper objectMapper;

  /** 节点办理人范围解析（可选：未启用流程配置时为 null）。 */
  private final ObjectProvider<NodeAssigneeService> nodeAssigneeServiceProvider;

  /**
   * 范围内无人可办时是否自动审核通过。
   *
   * <p>默认 false：只把任务派给系统管理员等待人工处理，不会静默放行。 打开后配置错误的节点会直接过审，仅适合测试环境试跑新流程。
   */
  private final boolean fallbackAutoApprove;

  /** 引擎构建完成后由 FlowableConfig 回填（避免与 processEngine 构建循环依赖）。 */
  private volatile RepositoryService repositoryService;

  /** 引擎实例（同样由 FlowableConfig 回填），兜底自动通过时需要 TaskService。 */
  private volatile ProcessEngine processEngine;

  /** processDefinitionKey -> 该定义下全部节点配置。 */
  private final Map<String, ConfigCacheEntry> configCache = new ConcurrentHashMap<>();

  /** 流程定义ID -> processDefinitionKey（定义ID不可变，永久缓存）。 */
  private final Map<String, String> definitionKeyCache = new ConcurrentHashMap<>();

  /**
   * 流程定义ID -> 该定义下多实例（会签）节点的 activityId 集合。
   *
   * <p>为什么需要：会签节点每个子任务由 BPMN 的 collection + elementVariable 决定办理人，
   * 平台不能按「范围取第一个候选」指派，否则会把引擎按循环变量分配好的人覆盖成第一人，导致其他会签人拿不到任务。 定义ID不可变，解析结果可永久缓存。
   */
  private final Map<String, Set<String>> multiInstanceCache = new ConcurrentHashMap<>();

  public ProcessEventListener(
      JdbcTemplate jdbcTemplate,
      ObjectMapper objectMapper,
      ObjectProvider<NodeAssigneeService> nodeAssigneeServiceProvider,
      boolean fallbackAutoApprove) {
    this.jdbcTemplate = jdbcTemplate;
    this.objectMapper = objectMapper;
    this.nodeAssigneeServiceProvider = nodeAssigneeServiceProvider;
    this.fallbackAutoApprove = fallbackAutoApprove;
  }

  /** 引擎构建完成后回填 RepositoryService 与 ProcessEngine。 */
  public void bindRepositoryService(
      RepositoryService repositoryService, ProcessEngine processEngine) {
    this.repositoryService = repositoryService;
    this.processEngine = processEngine;
  }

  @Override
  public void onEvent(FlowableEvent event) {
    // 引擎事件的 type 静态类型是 FlowableEventType 接口，安全转型为 FlowableEngineEventType 枚举后比较
    if (!(event.getType() instanceof FlowableEngineEventType type)) {
      return;
    }
    if (type == FlowableEngineEventType.ENTITY_CREATED
        && event instanceof FlowableEntityEvent entityEvent
        && entityEvent.getEntity() instanceof TaskEntityImpl task) {
      safeRun(() -> bindNodeAssignments(task), "任务角色绑定失败: taskId={}", task.getId());
      return;
    }
    if (event instanceof FlowableActivityEvent activityEvent && isActivityEventType(type)) {
      // 活动事件接口本身无 getExecution()，执行对象在同包的 FlowableProcessEngineEvent 接口上
      // （引擎实现类同时实现两个接口），故做一次安全转型。
      DelegateExecution execution =
          event instanceof FlowableProcessEngineEvent processEvent
              ? processEvent.getExecution()
              : null;
      safeRun(
          () -> recordActivityEvent(activityEvent, type, execution),
          "节点事件记录失败: activityId={}",
          activityEvent.getActivityId());
    }
  }

  /** 事件回调异常不失败：只记日志，不影响流程推进。 */
  @Override
  public boolean isFailOnException() {
    return false;
  }

  @Override
  public boolean isFireOnTransactionLifecycleEvent() {
    return false;
  }

  /** 不走事务生命周期分发（isFireOnTransactionLifecycleEvent=false），本方法不会被调用。 */
  @Override
  public String getOnTransaction() {
    return null;
  }

  // ============================================================
  //  任务创建：按节点配置绑定角色/用户
  // ============================================================

  private void bindNodeAssignments(TaskEntityImpl task) {
    // 会签（多实例）节点：每个子任务的办理人由 BPMN 的 collection + elementVariable 决定，
    // 平台不得按范围取第一个候选覆盖，否则其余会签人拿不到任务
    if (isMultiInstanceTask(task)) {
      log.info(
          "会签子任务跳过范围指派（由 BPMN 循环变量赋办理人）: taskId={} activityId={}",
          task.getId(),
          task.getTaskDefinitionKey());
      return;
    }
    String nodeKey = definitionKeyOf(task.getProcessDefinitionId());
    FlowableNodeConfigEntity config = loadConfig(nodeKey, task.getTaskDefinitionKey());
    if (config == null) {
      return;
    }
    if (!isBlank(config.getRoles())) {
      task.addCandidateGroups(List.of(config.getRoles().split(",")));
    }
    if (!isBlank(config.getUsers())) {
      task.addCandidateUsers(List.of(config.getUsers().split(",")));
    }
    if (!isBlank(config.getRoles()) || !isBlank(config.getUsers())) {
      log.info(
          "任务已绑定节点配置: taskId={} roles={} users={}",
          task.getId(),
          config.getRoles(),
          config.getUsers());
    }
    // 优先级：范围规格 > 办理人变量 > BPMN 静态 assignee > 管理员兜底
    if (!assignFromRange(task, nodeKey)) {
      assignFromVariable(task, config);
    }
  }

  /**
   * 按节点配置的「部门/角色/用户」范围指派办理人。
   *
   * <p>范围解析出多个候选时，取第一个作为默认办理人，其他人进候选组 —— 前端待办列表按候选组也能看到该任务，任一人办理即可。
   *
   * @return true 表示已按范围处理（含兜底），false 表示未配置范围
   */
  private boolean assignFromRange(TaskEntityImpl task, String processDefinitionKey) {
    NodeAssigneeService service = nodeAssigneeServiceProvider.getIfAvailable();
    if (service == null) {
      return false;
    }
    FlowableDtos.NodeConfigResponse config =
        service.getNodeConfig(processDefinitionKey, task.getTaskDefinitionKey());
    if (config == null || !hasRanges(config)) {
      // 未配置任何范围：交给后续机制（办理人变量 / BPMN 静态 assignee），不能当兜底处理
      return false;
    }
    FlowableDtos.NodeAssigneeResponse resolved =
        service.resolveAssignees(processDefinitionKey, task.getTaskDefinitionKey());
    List<FlowableDtos.CandidateUser> candidates = resolved.getCandidates();
    if (candidates.isEmpty()) {
      // 配了范围但解析不出人（部门被清空 / 角色无人）：交管理员并自动通过，避免流程卡死
      assignToAdmin(task, config);
      return true;
    }
    if (!isBlank(task.getAssignee())) {
      return false;
    }
    task.setAssignee(String.valueOf(candidates.get(0).getUserId()));
    log.info(
        "任务已按范围指派: taskId={} activityId={} assignee={} 候选数={}",
        task.getId(),
        task.getTaskDefinitionKey(),
        candidates.get(0).getUserId(),
        candidates.size());
    return true;
  }

  /**
   * 管理员兜底：节点范围内无人可办时，把任务交给系统管理员并自动审核通过。
   *
   * <p>为什么自动通过：这是给「新建流程试跑」的保底策略，避免配置空范围导致流程卡死。 正常业务应由前端在发起时校验办理人是否为空，不会走到这里；日志按 WARN 记录便于排查错配。
   */
  private void assignToAdmin(TaskEntityImpl task, FlowableDtos.NodeConfigResponse config) {
    String adminId = resolveAdminUserId();
    if (adminId == null) {
      log.error("节点无人可办且未配置管理员兜底，任务将保持未指派: taskId={}", task.getId());
      return;
    }
    task.setAssignee(adminId);
    if (!fallbackAutoApprove) {
      // 默认策略：只派给管理员，等人工审批。配置错误不能静默放行审批
      task.setDescription(DESCRIPTION_WAITING_ADMIN);
      log.error(
          "节点范围内无人可办，已转交管理员人工处理（未开启自动通过）: taskId={} activityId={} admin={}",
          task.getId(),
          task.getTaskDefinitionKey(),
          adminId);
      return;
    }
    task.setDescription(DESCRIPTION_AUTO_APPROVED);
    // 变量名跟随节点配置：BPMN 网关条件读的是该节点约定的名字，写错名会导致网关取不到值
    String resultVariable =
        blankToDefault(config == null ? null : config.getResultVariable(), VAR_FALLBACK_APPROVED);
    String approverVariable =
        blankToDefault(config == null ? null : config.getApproverVariable(), VAR_FALLBACK_APPROVER);
    log.warn(
        "节点范围内无人可办，已回退管理员并准备自动通过: taskId={} activityId={} admin={}",
        task.getId(),
        task.getTaskDefinitionKey(),
        adminId);
    autoCompleteAfterCommit(task.getId(), adminId, resultVariable, approverVariable);
  }

  /** 节点是否配置了任一审批人范围（部门/角色/用户）。 */
  private boolean hasRanges(FlowableDtos.NodeConfigResponse config) {
    return !isBlank(config.getCandidateDepartments())
        || !isBlank(config.getCandidateRoles())
        || !isBlank(config.getCandidateUsers());
  }

  /** 空值取默认名。 */
  private String blankToDefault(String value, String defaultValue) {
    return isBlank(value) ? defaultValue : value.trim();
  }

  /**
   * 事务提交后自动完成兜底任务。
   *
   * <p>为什么不能当场完成：本方法处于引擎的任务创建回调内，同一命令上下文中再发起完成任务会产生 嵌套命令，引擎不允许；因此等当前事务提交后再单独执行一次完成命令。
   *
   * <p>为什么用 afterCommit 而非新开异步线程：afterCommit 保证任务已落库、可见，且顺序确定， 避免异步线程与原事务竞争。
   */
  private void autoCompleteAfterCommit(
      String taskId, String adminId, String resultVariable, String approverVariable) {
    Runnable action =
        () -> {
          ProcessEngine engine = processEngine;
          if (engine == null) {
            log.error("自动通过失败：引擎未初始化 taskId={}", taskId);
            return;
          }
          try {
            Map<String, Object> variables = new java.util.HashMap<>();
            variables.put(resultVariable, Boolean.TRUE);
            variables.put(approverVariable, adminId);
            engine.getTaskService().complete(taskId, variables);
            log.warn("兜底任务已自动通过: taskId={} admin={}", taskId, adminId);
          } catch (Exception e) {
            log.error("兜底任务自动通过失败（任务仍在待办，可人工处理）: taskId={}", taskId, e);
          }
        };
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              action.run();
            }
          });
      return;
    }
    action.run();
  }

  /** 取系统管理员用户 ID（role=admin 的最小 ID）。 */
  private String resolveAdminUserId() {
    try {
      List<String> ids =
          jdbcTemplate.queryForList(
              "SELECT id FROM users WHERE role = ? AND status = ? ORDER BY id LIMIT 1",
              String.class,
              ROLE_ADMIN,
              STATUS_ACTIVE);
      return ids.isEmpty() ? null : ids.get(0);
    } catch (Exception e) {
      log.warn("查询管理员用户失败", e);
      return null;
    }
  }

  /**
   * 动态办理人：节点配置了 assignee_variable 时，取该流程变量的值作为任务办理人。
   *
   * <p>为什么用变量：审批人常在运行时才知道（如「申请人的部门负责人」）， 业务发起时把算好的人写进变量，节点配置只声明「去哪个变量取」。 已有办理人的任务不覆盖（尊重 BPMN 里
   * flowable:assignee 的静态配置）。
   */
  private void assignFromVariable(TaskEntityImpl task, FlowableNodeConfigEntity config) {
    String variableName = config.getAssigneeVariable();
    if (isBlank(variableName) || !isBlank(task.getAssignee())) {
      return;
    }
    Object value = variableOf(task, variableName);
    if (value == null) {
      log.warn(
          "节点配置了办理人变量但流程中不存在该变量: taskId={} activityId={} variable={}",
          task.getId(),
          task.getTaskDefinitionKey(),
          variableName);
      return;
    }
    task.setAssignee(String.valueOf(value));
    log.info(
        "任务办理人已按变量指派: taskId={} activityId={} variable={} assignee={}",
        task.getId(),
        task.getTaskDefinitionKey(),
        variableName,
        value);
  }

  /** 读任务所属执行上的流程变量。 */
  private Object variableOf(TaskEntityImpl task, String variableName) {
    DelegateExecution execution = executionOf(task);
    return execution == null ? null : execution.getVariable(variableName);
  }

  /** 写流程变量（作用域为任务所属的执行，随当前命令一起提交）。 */
  private void setVariable(TaskEntityImpl task, String variableName, Object value) {
    DelegateExecution execution = executionOf(task);
    if (execution == null) {
      log.warn("写流程变量失败：任务没有可用的执行对象 taskId={}", task.getId());
      return;
    }
    execution.setVariable(variableName, value);
  }

  /** 任务所属执行对象；取不到返回 null。 */
  private DelegateExecution executionOf(TaskEntityImpl task) {
    if (task.getExecutionId() == null) {
      return null;
    }
    return CommandContextUtil.getExecutionEntityManager().findById(task.getExecutionId());
  }

  // ============================================================
  //  节点开始/结果事件记录
  // ============================================================

  private void recordActivityEvent(
      FlowableActivityEvent event, FlowableEngineEventType type, DelegateExecution execution) {
    if (!ACTIVITY_TYPE_USER_TASK.equals(event.getActivityType())) {
      return;
    }
    FlowableNodeConfigEntity config =
        loadConfig(definitionKeyOf(event.getProcessDefinitionId()), event.getActivityId());
    if (config == null) {
      return;
    }
    boolean isStart = type == FlowableEngineEventType.ACTIVITY_STARTED;
    boolean isResult =
        type == FlowableEngineEventType.ACTIVITY_COMPLETED
            || type == FlowableEngineEventType.ACTIVITY_CANCELLED;
    if (isStart && !Integer.valueOf(1).equals(config.getEventStart())) {
      return;
    }
    if (isResult && !Integer.valueOf(1).equals(config.getEventResult())) {
      return;
    }

    String processInstanceId = event.getProcessInstanceId();
    String contextJson = null;
    if (!isBlank(processInstanceId)) {
      try {
        contextJson = objectMapper.writeValueAsString(variablesSnapshot(execution));
      } catch (Exception e) {
        log.warn("节点变量序列化失败，事件仍记录但内容为空: processInstanceId={}", processInstanceId, e);
      }
    }

    jdbcTemplate.update(
        "INSERT INTO flowable_node_events "
            + "(process_instance_id, process_definition_key, activity_id, activity_name, "
            + "event_type, node_context, occurred_at, created_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        processInstanceId,
        definitionKeyOf(event.getProcessDefinitionId()),
        event.getActivityId(),
        event.getActivityName(),
        eventTypeOf(type),
        contextJson,
        new Date(),
        new Date());
    log.info(
        "节点事件已记录: processInstanceId={} activityId={} type={}",
        processInstanceId,
        event.getActivityId(),
        eventTypeOf(type));
  }

  /** 变量快照：事件内取执行对象（内存态最新）；执行对象不可用时返回空快照，不阻塞记录。 */
  private Map<String, Object> variablesSnapshot(DelegateExecution execution) {
    if (execution != null) {
      Map<String, Object> variables = execution.getVariables();
      if (variables != null && !variables.isEmpty()) {
        return variables;
      }
    }
    return Map.of();
  }

  // ============================================================
  //  配置加载（本地缓存）
  // ============================================================

  /**
   * 清除指定流程的节点配置缓存，下次访问重新读库。
   *
   * <p>为什么需要：缓存 TTL 60 秒是为了减少高频回调的查库次数，但配置刚保存时用户立刻发起流程 会用到旧缓存（如清空了绑定角色仍按旧角色派单）。保存/删除配置后主动失效，配置即刻生效。
   */
  public void evictConfigCache(String processDefinitionKey) {
    if (isBlank(processDefinitionKey)) {
      return;
    }
    configCache.remove(processDefinitionKey);
  }

  private FlowableNodeConfigEntity loadConfig(String processDefinitionKey, String activityId) {
    if (isBlank(processDefinitionKey) || isBlank(activityId)) {
      return null;
    }
    ConfigCacheEntry entry = configCache.get(processDefinitionKey);
    long now = System.currentTimeMillis();
    if (entry == null || now - entry.loadedAt > CONFIG_CACHE_TTL_MILLIS) {
      entry = loadAllConfigs(processDefinitionKey);
      configCache.put(processDefinitionKey, entry);
    }
    for (FlowableNodeConfigEntity config : entry.configs) {
      if (activityId.equals(config.getActivityId())) {
        return config;
      }
    }
    return null;
  }

  private ConfigCacheEntry loadAllConfigs(String processDefinitionKey) {
    ConfigCacheEntry entry = new ConfigCacheEntry();
    entry.loadedAt = System.currentTimeMillis();
    try {
      entry.configs =
          jdbcTemplate.query(
              // 用 BeanPropertyRowMapper 自动按列名映射：手写逐列映射每加一个字段都要改这里，
              // 漏改会导致新字段恒为 null（动态办理人取不到变量这类隐性问题）。
              "SELECT id, process_definition_key, activity_id, activity_name, roles, users, "
                  + "event_start, event_result, reject_target, multi_instance_type, "
                  + "multi_instance_assignees, multi_instance_completion, multi_instance_ratio, "
                  + "multi_instance_variable, assignee_variable, result_variable, approver_variable "
                  + "FROM flowable_node_configs WHERE process_definition_key = ?",
              new BeanPropertyRowMapper<>(FlowableNodeConfigEntity.class),
              processDefinitionKey);
    } catch (Exception e) {
      // 表未初始化等场景：返回空配置，事件回调不抛错
      log.warn("读取节点配置失败（表可能未初始化）: {}", processDefinitionKey, e);
      entry.configs = List.of();
    }
    return entry;
  }

  /** 流程定义ID -> processDefinitionKey（配置按 key 存储，跨版本复用）。 */
  private String definitionKeyOf(String processDefinitionId) {
    if (isBlank(processDefinitionId) || repositoryService == null) {
      return null;
    }
    return definitionKeyCache.computeIfAbsent(
        processDefinitionId,
        id -> {
          try {
            ProcessDefinition definition =
                repositoryService
                    .createProcessDefinitionQuery()
                    .processDefinitionId(id)
                    .singleResult();
            return definition == null ? null : definition.getKey();
          } catch (Exception e) {
            log.warn("查询流程定义失败: processDefinitionId={}", id, e);
            return null;
          }
        });
  }

  /** 任务所在节点是否为多实例（会签）节点。 */
  private boolean isMultiInstanceTask(TaskEntityImpl task) {
    String definitionId = task.getProcessDefinitionId();
    if (isBlank(definitionId) || isBlank(task.getTaskDefinitionKey())) {
      return false;
    }
    return multiInstanceActivities(definitionId).contains(task.getTaskDefinitionKey());
  }

  /**
   * 取流程定义下全部多实例（会签）节点的 activityId。
   *
   * <p>直接读流程定义模型判断 {@link UserTask} 是否带 multiInstanceLoopCharacteristics，
   * 不依赖平台自己拼的变量名；解析失败时返回空集（降级为原逻辑，不阻断流程）。
   */
  private Set<String> multiInstanceActivities(String processDefinitionId) {
    return multiInstanceCache.computeIfAbsent(
        processDefinitionId, this::parseMultiInstanceActivities);
  }

  /** 解析流程定义模型中的会签节点 ID；读不到模型时返回空集。 */
  private Set<String> parseMultiInstanceActivities(String processDefinitionId) {
    if (repositoryService == null) {
      return Set.of();
    }
    try {
      BpmnModel model = repositoryService.getBpmnModel(processDefinitionId);
      if (model == null) {
        return Set.of();
      }
      Set<String> ids = new java.util.HashSet<>();
      for (Process process : model.getProcesses()) {
        for (org.flowable.bpmn.model.FlowElement element : process.getFlowElementMap().values()) {
          if (element instanceof UserTask userTask && userTask.getLoopCharacteristics() != null) {
            ids.add(userTask.getId());
          }
        }
      }
      if (!ids.isEmpty()) {
        log.info("流程定义中的会签节点已识别: processDefinitionId={} nodes={}", processDefinitionId, ids);
      }
      return ids;
    } catch (Exception e) {
      log.warn("解析流程定义会签节点失败，降级为范围指派: processDefinitionId={}", processDefinitionId, e);
      return Set.of();
    }
  }

  private String eventTypeOf(FlowableEngineEventType type) {
    return switch (type) {
      case ACTIVITY_STARTED -> "start";
      case ACTIVITY_COMPLETED -> "complete";
      case ACTIVITY_CANCELLED -> "cancel";
      default -> type.name().toLowerCase();
    };
  }

  private boolean isActivityEventType(FlowableEngineEventType type) {
    for (FlowableEngineEventType t : ACTIVITY_TYPES) {
      if (t == type) {
        return true;
      }
    }
    return false;
  }

  private void safeRun(Runnable action, String logTemplate, Object arg) {
    try {
      action.run();
    } catch (Exception e) {
      // 事件回调失败绝不影响流程推进，只记录
      log.error(logTemplate, arg, e);
    }
  }

  private static boolean isBlank(String s) {
    return s == null || s.trim().isEmpty();
  }

  /** 配置缓存条目：整定义下全部节点配置 + 加载时间。 */
  private static final class ConfigCacheEntry {
    long loadedAt;
    List<FlowableNodeConfigEntity> configs = List.of();
  }
}
