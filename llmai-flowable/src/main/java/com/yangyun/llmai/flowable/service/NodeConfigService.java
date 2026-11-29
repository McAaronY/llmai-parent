package com.yangyun.llmai.flowable.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableNodeConfigEntity;
import com.yangyun.llmai.flowable.mapper.FlowableNodeConfigMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
    if (isNew) {
      nodeConfigMapper.insert(entity);
    } else {
      nodeConfigMapper.updateById(entity);
    }
    log.info(
        "节点配置已保存: {}:{} roles={} users={} eventStart={} eventResult={}",
        processDefinitionKey,
        activityId,
        entity.getRoles(),
        entity.getUsers(),
        entity.getEventStart(),
        entity.getEventResult());
    return toResponse(entity);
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
