package com.yangyun.llmai.flowable.listener;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEntityEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.common.engine.api.delegate.event.FlowableEventListener;
import org.flowable.engine.RepositoryService;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.event.FlowableActivityEvent;
import org.flowable.engine.delegate.event.FlowableProcessEngineEvent;
import org.flowable.engine.impl.util.CommandContextUtil;
import org.flowable.engine.repository.ProcessDefinition;
import org.flowable.task.service.impl.persistence.entity.TaskEntityImpl;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;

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

  /** 节点配置缓存 TTL。 */
  private static final long CONFIG_CACHE_TTL_MILLIS = 60_000L;

  private final JdbcTemplate jdbcTemplate;
  private final ObjectMapper objectMapper;

  /** 引擎构建完成后由 FlowableConfig 回填（避免与 processEngine 构建循环依赖）。 */
  private volatile RepositoryService repositoryService;

  /** processDefinitionKey -> 该定义下全部节点配置。 */
  private final Map<String, ConfigCacheEntry> configCache = new ConcurrentHashMap<>();

  /** 流程定义ID -> processDefinitionKey（定义ID不可变，永久缓存）。 */
  private final Map<String, String> definitionKeyCache = new ConcurrentHashMap<>();

  public ProcessEventListener(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
    this.jdbcTemplate = jdbcTemplate;
    this.objectMapper = objectMapper;
  }

  /** 引擎构建完成后回填 RepositoryService。 */
  public void bindRepositoryService(RepositoryService repositoryService) {
    this.repositoryService = repositoryService;
  }

  @Override
  public void onEvent(FlowableEvent event) {
    // 引擎事件的 type 静态类型是 FlowableEventType 接口，安全转型为 FlowableEngineEventType 枚举后比较
    if (!(event.getType() instanceof FlowableEngineEventType type)) {
      return;
    }
    log.info(
        "DEBUG-EVT type={} entity={}",
        type,
        event instanceof FlowableEntityEvent fe ? fe.getEntity().getClass().getName() : "n/a");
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
    String nodeKey = definitionKeyOf(task.getProcessDefinitionId());
    FlowableNodeConfigEntity config = loadConfig(nodeKey, task.getTaskDefinitionKey());
    log.info(
        "DEBUG-BIND nodeKey={} act={} config={} av={}",
        nodeKey,
        task.getTaskDefinitionKey(),
        config,
        config == null ? null : config.getAssigneeVariable());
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
    assignFromVariable(task, config);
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
    if (task.getExecutionId() == null) {
      return null;
    }
    DelegateExecution execution =
        CommandContextUtil.getExecutionEntityManager().findById(task.getExecutionId());
    return execution == null ? null : execution.getVariable(variableName);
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
