package com.yangyun.llmai.flowable.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.listener.ProcessEventListener;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 流程节点配置服务：角色/用户绑定、节点开始/结果事件开关、退回目标节点。
 *
 * <p>节点配置以 (processDefinitionKey, activityId) 唯一定位。配置独立于 BPMN XML 存储， 修改配置不需要重新部署流程；引擎侧的生效由 {@link
 * ProcessEventListener} 在任务创建/节点流转时完成。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NodeConfigService {

  private final FlowableNodeConfigMapper nodeConfigMapper;

  /** 事件监听器的配置缓存（可选：flowable 未启用时为空）。 */
  private final ObjectProvider<ProcessEventListener> eventListenerProvider;

  /** 会签人循环变量默认名。 */
  private static final String DEFAULT_MI_VARIABLE = "assignee";

  /** 保存（upsert）节点配置。 */
  public FlowableDtos.NodeConfigResponse saveConfig(
      String processDefinitionKey, String activityId, FlowableDtos.NodeConfigRequest req) {
    FlowableNodeConfigEntity entity =
        nodeConfigMapper.selectByNodeKey(processDefinitionKey, activityId);
    boolean isNew = entity == null;
    if (isNew) {
      entity = new FlowableNodeConfigEntity();
      entity.setProcessDefinitionKey(processDefinitionKey);
      entity.setActivityId(activityId);
    }
    entity.setRoles(normalizeList(req.getRoles()));
    entity.setUsers(normalizeList(req.getUsers()));
    entity.setEventStart(flag(req.getEventStart()));
    entity.setEventResult(flag(req.getEventResult()));
    entity.setRejectTarget(trimToNull(req.getRejectTarget()));
    entity.setAssigneeVariable(trimToNull(req.getAssigneeVariable()));
    entity.setResultVariable(trimToNull(req.getResultVariable()));
    entity.setApproverVariable(trimToNull(req.getApproverVariable()));
    applyAssigneeRanges(entity, req);
    applyMultiInstance(entity, req);
    if (isNew) {
      nodeConfigMapper.insert(entity);
    } else {
      nodeConfigMapper.updateById(entity);
    }
    evictCache(processDefinitionKey);
    log.info(
        "节点配置已保存: {}:{} roles={} users={} 办理人变量={} 结果变量={} 审批人变量={} 会签={}",
        processDefinitionKey,
        activityId,
        entity.getRoles(),
        entity.getUsers(),
        entity.getAssigneeVariable(),
        entity.getResultVariable(),
        entity.getApproverVariable(),
        entity.getMultiInstanceType());
    return toResponse(entity);
  }

  /**
   * 是否配置了会签人范围。
   *
   * <p>会签人优先取 countersign* 范围；为空时回退到 candidate*（审批人范围）， 因为会签人本质也是流程参与者，配置端通常只配一套名单。
   */
  private boolean hasCountersignRange(FlowableDtos.NodeConfigRequest req) {
    return notBlank(req.getCountersignDepartments())
        || notBlank(req.getCountersignRoles())
        || notBlank(req.getCountersignUsers())
        || notBlank(req.getCandidateDepartments())
        || notBlank(req.getCandidateRoles())
        || notBlank(req.getCandidateUsers());
  }

  /** 非空白判断。 */
  private boolean notBlank(String value) {
    return trimToNull(value) != null;
  }

  /**
   * 办理人范围写入。
   *
   * <p>部门/用户按数字 ID 列表归一，角色按编码列表归一；三类都为空表示该节点不限定范围。
   */
  private void applyAssigneeRanges(
      FlowableNodeConfigEntity entity, FlowableDtos.NodeConfigRequest req) {
    entity.setCandidateDepartments(normalizeIdList(req.getCandidateDepartments()));
    entity.setCandidateRoles(normalizeList(req.getCandidateRoles()));
    entity.setCandidateUsers(normalizeIdList(req.getCandidateUsers()));
    entity.setCountersignDepartments(normalizeIdList(req.getCountersignDepartments()));
    entity.setCountersignRoles(normalizeList(req.getCountersignRoles()));
    entity.setCountersignUsers(normalizeIdList(req.getCountersignUsers()));
  }

  /** 数字 ID 列表归一：去空白、去空项、非数字抛 400。 */
  private String normalizeIdList(String raw) {
    String normalized = normalizeList(raw);
    if (normalized == null) {
      return null;
    }
    for (String part : normalized.split(",")) {
      try {
        Long.parseLong(part);
      } catch (NumberFormatException e) {
        throw new BusinessException(400, "办理人部门/用户ID必须为数字: " + part);
      }
    }
    return normalized;
  }

  /** 清除引擎侧节点配置缓存，使本次修改立即生效（不必等缓存 TTL 过期）。 */
  private void evictCache(String processDefinitionKey) {
    ProcessEventListener listener = eventListenerProvider.getIfAvailable();
    if (listener != null) {
      listener.evictConfigCache(processDefinitionKey);
    }
  }

  /**
   * 会签字段归一与校验。
   *
   * <p>规则：类型未传按 none；非 none 时必须配置会签人（multiInstanceAssignees 或 users 二选一）， completion 未传按
   * all；completion=ratio 时必须传 1~100 的比例。
   */
  private void applyMultiInstance(
      FlowableNodeConfigEntity entity, FlowableDtos.NodeConfigRequest req) {
    String type = trimToNull(req.getMultiInstanceType());
    String normalizedType = type == null ? FlowableDtos.MI_TYPE_NONE : type.toLowerCase();
    if (FlowableDtos.MI_TYPE_NONE.equals(normalizedType)) {
      entity.setMultiInstanceType(FlowableDtos.MI_TYPE_NONE);
      entity.setMultiInstanceAssignees(null);
      entity.setMultiInstanceCompletion(FlowableDtos.COMPLETION_ALL);
      entity.setMultiInstanceRatio(null);
      entity.setMultiInstanceVariable(DEFAULT_MI_VARIABLE);
      return;
    }
    String assignees = normalizeList(req.getMultiInstanceAssignees());
    if (assignees == null && !hasCountersignRange(req)) {
      throw new BusinessException(
          400, "会签节点必须配置会签人（countersign* 范围、candidate* 范围或 multiInstanceAssignees）");
    }
    String completion = trimToNull(req.getMultiInstanceCompletion());
    String normalizedCompletion =
        completion == null ? FlowableDtos.COMPLETION_ALL : completion.toLowerCase();
    if (FlowableDtos.COMPLETION_RATIO.equals(normalizedCompletion)
        && req.getMultiInstanceRatio() == null) {
      throw new BusinessException(400, "按比例会签必须传 multiInstanceRatio（1~100）");
    }
    String variable = trimToNull(req.getMultiInstanceVariable());
    entity.setMultiInstanceType(normalizedType);
    entity.setMultiInstanceAssignees(assignees);
    entity.setMultiInstanceCompletion(normalizedCompletion);
    entity.setMultiInstanceRatio(
        FlowableDtos.COMPLETION_RATIO.equals(normalizedCompletion)
            ? req.getMultiInstanceRatio()
            : null);
    entity.setMultiInstanceVariable(variable == null ? DEFAULT_MI_VARIABLE : variable);
  }

  /** 查节点配置；未配置返回 null（不抛错，前端按"未绑定"展示）。 */
  public FlowableDtos.NodeConfigResponse getConfig(String processDefinitionKey, String activityId) {
    FlowableNodeConfigEntity entity =
        nodeConfigMapper.selectByNodeKey(processDefinitionKey, activityId);
    return entity == null ? null : toResponse(entity);
  }

  /** 查某流程定义下全部节点配置。 */
  public List<FlowableDtos.NodeConfigResponse> listConfigs(String processDefinitionKey) {
    List<FlowableNodeConfigEntity> entities =
        nodeConfigMapper.selectList(
            new LambdaQueryWrapper<FlowableNodeConfigEntity>()
                .eq(FlowableNodeConfigEntity::getProcessDefinitionKey, processDefinitionKey)
                .orderByAsc(FlowableNodeConfigEntity::getId));
    return entities.stream().map(this::toResponse).toList();
  }

  /** 删除节点配置；不存在返回 false（幂等）。 */
  public boolean deleteConfig(String processDefinitionKey, String activityId) {
    FlowableNodeConfigEntity entity =
        nodeConfigMapper.selectByNodeKey(processDefinitionKey, activityId);
    if (entity == null) {
      return false;
    }
    nodeConfigMapper.deleteById(entity.getId());
    evictCache(processDefinitionKey);
    log.info("节点配置已删除: {}:{}", processDefinitionKey, activityId);
    return true;
  }

  /** 校验退回目标节点存在于 BPMN 模型中；不存在抛 400。 */
  public void validateRejectTarget(String bpmnXml, String processKey, String targetActivityId) {
    String target = trimToNull(targetActivityId);
    if (target == null) {
      return;
    }
    String name = BpmnModelReader.findActivityName(bpmnXml, processKey, target);
    if (name == null) {
      throw new BusinessException(400, "退回目标节点不存在: " + target);
    }
  }

  private FlowableDtos.NodeConfigResponse toResponse(FlowableNodeConfigEntity e) {
    FlowableDtos.NodeConfigResponse r = new FlowableDtos.NodeConfigResponse();
    r.setId(e.getId());
    r.setProcessDefinitionKey(e.getProcessDefinitionKey());
    r.setActivityId(e.getActivityId());
    r.setActivityName(e.getActivityName());
    r.setRoles(e.getRoles());
    r.setUsers(e.getUsers());
    r.setEventStart(e.getEventStart());
    r.setEventResult(e.getEventResult());
    r.setRejectTarget(e.getRejectTarget());
    r.setAssigneeVariable(e.getAssigneeVariable());
    r.setResultVariable(e.getResultVariable());
    r.setApproverVariable(e.getApproverVariable());
    r.setCandidateDepartments(e.getCandidateDepartments());
    r.setCandidateRoles(e.getCandidateRoles());
    r.setCandidateUsers(e.getCandidateUsers());
    r.setCountersignDepartments(e.getCountersignDepartments());
    r.setCountersignRoles(e.getCountersignRoles());
    r.setCountersignUsers(e.getCountersignUsers());
    r.setMultiInstanceType(e.getMultiInstanceType());
    r.setMultiInstanceAssignees(e.getMultiInstanceAssignees());
    r.setMultiInstanceCompletion(e.getMultiInstanceCompletion());
    r.setMultiInstanceRatio(e.getMultiInstanceRatio());
    r.setMultiInstanceVariable(e.getMultiInstanceVariable());
    r.setUpdatedAt(e.getUpdatedAt());
    return r;
  }

  /** 事件开关归一：未传按 0（不记录）。 */
  private Integer flag(Integer value) {
    return value != null && value == 1 ? 1 : 0;
  }

  /** 逗号分隔列表归一：去首尾空白、去空项、逗号统一为半角。 */
  private String normalizeList(String raw) {
    String trimmed = trimToNull(raw);
    if (trimmed == null) {
      return null;
    }
    String joined =
        java.util.Arrays.stream(trimmed.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .collect(java.util.stream.Collectors.joining(","));
    return joined.isEmpty() ? null : joined;
  }

  private String trimToNull(String s) {
    if (s == null) {
      return null;
    }
    String trimmed = s.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
