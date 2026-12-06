package com.yangyun.llmai.flowable.service;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.HistoryService;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.engine.history.HistoricActivityInstance;
import org.flowable.engine.history.HistoricProcessInstance;
import org.flowable.engine.runtime.ActivityInstance;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.engine.task.Comment;
import org.flowable.task.api.Task;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 流程进度查询：把「此刻在哪」「谁该办」「走过哪些节点」整合为一个接口返回。
 *
 * <p>为什么要整合：前端画审批进度条原来要拼三四个接口（实例详情、任务列表、节点事件）， 每次都自己关联；整合后一次拿全，且运行中与已结束的实例用同一套结构。
 *
 * <p>数据源全部是引擎自带表，不新增业务表：
 *
 * <ul>
 *   <li>运行中节点 / 待办任务：{@code ACT_RU_ACTINST} / {@code ACT_RU_TASK}（流程结束后会清空）；
 *   <li>轨迹：{@code ACT_HI_ACTINST}（永久保留）；
 *   <li>审批意见：{@code ACT_HI_COMMENT}。
 * </ul>
 *
 * <p>办理人姓名：由 {@link ProcessUserNameResolver} 解析，未提供实现时只返回用户 ID。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProcessProgressService {

  private static final String STATE_COMPLETED = "completed";
  private static final String STATE_ACTIVE = "active";
  private static final String STATE_CANCELLED = "cancelled";

  private final ProcessEngine processEngine;

  /** 姓名解析器（可选，app 层提供实现）。 */
  private final ObjectProvider<ProcessUserNameResolver> userNameResolverProvider;

  /**
   * 查流程进度。
   *
   * @param instanceId 流程实例 ID
   */
  public FlowableDtos.ProcessProgressResponse progress(String instanceId) {
    HistoryService historyService = processEngine.getHistoryService();
    HistoricProcessInstance historic =
        historyService
            .createHistoricProcessInstanceQuery()
            .processInstanceId(instanceId)
            .singleResult();
    if (historic == null) {
      throw new BusinessException(404, "流程实例不存在: " + instanceId);
    }
    RuntimeService runtimeService = processEngine.getRuntimeService();
    ProcessInstance running =
        runtimeService.createProcessInstanceQuery().processInstanceId(instanceId).singleResult();
    boolean finished = running == null;

    FlowableDtos.ProcessProgressResponse resp = new FlowableDtos.ProcessProgressResponse();
    resp.setProcessInstanceId(instanceId);
    resp.setProcessDefinitionKey(historic.getProcessDefinitionKey());
    resp.setBusinessKey(historic.getBusinessKey());
    resp.setFinished(finished);
    resp.setCancelled(historic.getDeleteReason() != null);
    resp.setStartTime(historic.getStartTime());
    resp.setEndTime(historic.getEndTime());
    resp.setCurrentNodes(finished ? List.of() : currentNodes(instanceId));
    resp.setCurrentTasks(finished ? List.of() : currentTasks(instanceId));
    resp.setTrace(trace(instanceId, historyService));
    return resp;
  }

  /** 当前停留的节点。 */
  private List<FlowableDtos.ProgressNode> currentNodes(String instanceId) {
    List<ActivityInstance> activities =
        processEngine
            .getRuntimeService()
            .createActivityInstanceQuery()
            .processInstanceId(instanceId)
            .unfinished()
            .list();
    List<FlowableDtos.ProgressNode> nodes = new ArrayList<>();
    for (ActivityInstance activity : activities) {
      FlowableDtos.ProgressNode node = new FlowableDtos.ProgressNode();
      node.setActivityId(activity.getActivityId());
      node.setActivityName(activity.getActivityName());
      node.setActivityType(activity.getActivityType());
      nodes.add(node);
    }
    return nodes;
  }

  /** 当前待办任务。 */
  private List<FlowableDtos.ProgressTask> currentTasks(String instanceId) {
    List<Task> tasks =
        processEngine
            .getTaskService()
            .createTaskQuery()
            .processInstanceId(instanceId)
            .orderByTaskCreateTime()
            .asc()
            .list();
    List<FlowableDtos.ProgressTask> result = new ArrayList<>();
    for (Task task : tasks) {
      FlowableDtos.ProgressTask item = new FlowableDtos.ProgressTask();
      item.setTaskId(task.getId());
      item.setName(task.getName());
      item.setAssignee(task.getAssignee());
      item.setAssigneeName(resolveName(task.getAssignee()));
      item.setCreateTime(task.getCreateTime());
      result.add(item);
    }
    return result;
  }

  /** 节点轨迹：历史活动实例 + 该实例的审批意见，按开始时间升序。 */
  private List<FlowableDtos.ProgressTraceItem> trace(
      String instanceId, HistoryService historyService) {
    List<HistoricActivityInstance> activities =
        historyService
            .createHistoricActivityInstanceQuery()
            .processInstanceId(instanceId)
            .orderByHistoricActivityInstanceStartTime()
            .asc()
            .list();
    Map<String, String> commentsByTaskId = commentsByTaskId(instanceId);
    List<FlowableDtos.ProgressTraceItem> items = new ArrayList<>();
    for (HistoricActivityInstance activity : activities) {
      FlowableDtos.ProgressTraceItem item = new FlowableDtos.ProgressTraceItem();
      item.setActivityId(activity.getActivityId());
      item.setActivityName(activity.getActivityName());
      item.setActivityType(activity.getActivityType());
      item.setAssignee(activity.getAssignee());
      item.setAssigneeName(resolveName(activity.getAssignee()));
      item.setState(stateOf(activity));
      item.setStartTime(activity.getStartTime());
      item.setEndTime(activity.getEndTime());
      item.setDurationInMillis(activity.getDurationInMillis());
      // 网关、开始/结束事件没有 taskId（为 null），不能直接当 Map 键查
      String taskId = activity.getTaskId();
      item.setComment(taskId == null ? null : commentsByTaskId.get(taskId));
      items.add(item);
    }
    items.sort(
        Comparator.comparing(
            FlowableDtos.ProgressTraceItem::getStartTime, Comparator.nullsLast(Date::compareTo)));
    return items;
  }

  /** 审批意见：taskId -> 意见文本（多条以换行拼接）。 */
  private Map<String, String> commentsByTaskId(String instanceId) {
    TaskService taskService = processEngine.getTaskService();
    List<Comment> comments = taskService.getProcessInstanceComments(instanceId);
    if (comments == null || comments.isEmpty()) {
      return Map.of();
    }
    Map<String, List<String>> grouped = new HashMap<>();
    for (Comment comment : comments) {
      if (comment.getTaskId() == null || comment.getFullMessage() == null) {
        continue;
      }
      grouped
          .computeIfAbsent(comment.getTaskId(), key -> new ArrayList<>())
          .add(comment.getFullMessage());
    }
    return grouped.entrySet().stream()
        .collect(Collectors.toMap(Map.Entry::getKey, e -> String.join("\n", e.getValue())));
  }

  /** 轨迹状态：有删除原因=已取消；有结束时间=已完成；否则进行中。 */
  private String stateOf(HistoricActivityInstance activity) {
    if (activity.getDeleteReason() != null) {
      return STATE_CANCELLED;
    }
    return activity.getEndTime() == null ? STATE_ACTIVE : STATE_COMPLETED;
  }

  /** 解析办理人姓名；未提供解析器或查不到时返回 null。 */
  private String resolveName(String userId) {
    if (userId == null || userId.isBlank()) {
      return null;
    }
    ProcessUserNameResolver resolver = userNameResolverProvider.getIfAvailable();
    return resolver == null ? null : resolver.resolveName(userId);
  }
}
