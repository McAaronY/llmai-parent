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

  /** 会签人伪造 ID 列表长度上限（字符数），防止恶意长串。 */
  private static final int ASSIGNEES_MAX_LENGTH = 2000;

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
    applyMultiInstanceAssignees(entity, req);
    if (isNew) {
      nodeConfigMapper.insert(entity);
    } else {
      nodeConfigMapper.updateById(entity);
    }
    evictCache(processDefinitionKey);
    log.info(
        "节点配置已保存: {}:{} roles={} users={} 办理人变量={} 结果变量={} 审批人变量={} 会签人列表={}",
        processDefinitionKey,
        activityId,
        entity.getRoles(),
        entity.getUsers(),
        entity.getAssigneeVariable(),
        entity.getResultVariable(),
        entity.getApproverVariable(),
        entity.getMultiInstanceAssignees());
    return toResponse(entity);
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
   * 会签人列表字段归一。
   *
   * <p>会签的<b>结构</b>（并行/串行、完成条件、通过比例、循环变量名、集合变量）全部由流程图 BPMN 的 {@code
   * multiInstanceLoopCharacteristics} 定义，节点配置不再读写这些字段； 这里只处理历史遗留的会签人手填 ID 列表（优先级最低，仅与会签范围同时存在时作兼容）。
   */
  private void applyMultiInstanceAssignees(
      FlowableNodeConfigEntity entity, FlowableDtos.NodeConfigRequest req) {
    String assignees = normalizeIdList(req.getMultiInstanceAssignees());
    if (assignees != null && assignees.length() > ASSIGNEES_MAX_LENGTH) {
      throw new BusinessException(400, "会签人列表过长（上限 " + ASSIGNEES_MAX_LENGTH + " 字符）");
    }
    entity.setMultiInstanceAssignees(assignees);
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
    // 会签结构字段（类型/完成条件/比例/循环变量名）归 BPMN 定义，节点配置不再回显
    r.setMultiInstanceAssignees(e.getMultiInstanceAssignees());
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
