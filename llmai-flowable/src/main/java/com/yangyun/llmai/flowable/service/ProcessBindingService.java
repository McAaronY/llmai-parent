package com.yangyun.llmai.flowable.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableProcessBindingEntity;
import com.yangyun.llmai.flowable.mapper.FlowableProcessBindingMapper;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 流程业务绑定服务：维护「流程定义 key → 业务类型 → 单据定位方式」的映射。
 *
 * <p>用途：流程结束时由平台按 `processDefinitionKey` 查到业务类型，再分发到对应业务处理器回写单据。 没有绑定记录的流程视为「通用流程」，结束时不触发业务回写。
 *
 * <p>绑定到流程 **key** 而不是流程定义 ID：同 key 会因重新部署产生 v1/v2…，绑 ID 会导致每次重部署都要重绑。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProcessBindingService {

  private static final int STATUS_ENABLED = 1;
  private static final int STATUS_DISABLED = 0;

  private final FlowableProcessBindingMapper bindingMapper;

  /** 保存（upsert）流程绑定；同一流程 key 只允许一条。 */
  public FlowableDtos.ProcessBindingResponse save(
      String processDefinitionKey, FlowableDtos.ProcessBindingRequest req) {
    String key = trimToNull(processDefinitionKey);
    if (key == null) {
      throw new BusinessException(400, "流程定义Key不能为空");
    }
    FlowableProcessBindingEntity entity = selectByKey(key);
    boolean isNew = entity == null;
    if (isNew) {
      entity = new FlowableProcessBindingEntity();
      entity.setProcessDefinitionKey(key);
    }
    entity.setBusinessType(req.getBusinessType().trim());
    entity.setBusinessIdVariable(trimToNull(req.getBusinessIdVariable()));
    entity.setStatus(req.getStatus() == null ? STATUS_ENABLED : normalizeStatus(req.getStatus()));
    entity.setRemark(trimToNull(req.getRemark()));
    if (isNew) {
      bindingMapper.insert(entity);
    } else {
      bindingMapper.updateById(entity);
    }
    log.info(
        "流程绑定已保存: key={} businessType={} businessIdVariable={} status={}",
        key,
        entity.getBusinessType(),
        entity.getBusinessIdVariable(),
        entity.getStatus());
    return toResponse(entity);
  }

  /** 查某流程的业务绑定；未绑定返回 null。 */
  public FlowableDtos.ProcessBindingResponse get(String processDefinitionKey) {
    FlowableProcessBindingEntity entity = selectByKey(trimToNull(processDefinitionKey));
    return entity == null ? null : toResponse(entity);
  }

  /** 查启用中的绑定；供运行时事件分发使用，未绑定或已停用返回 null。 */
  public FlowableProcessBindingEntity findEnabled(String processDefinitionKey) {
    String key = trimToNull(processDefinitionKey);
    if (key == null) {
      return null;
    }
    return bindingMapper.selectEnabledByKey(key);
  }

  /** 全部绑定列表。 */
  public List<FlowableDtos.ProcessBindingResponse> list() {
    return bindingMapper
        .selectList(
            new LambdaQueryWrapper<FlowableProcessBindingEntity>()
                .orderByAsc(FlowableProcessBindingEntity::getId))
        .stream()
        .map(this::toResponse)
        .toList();
  }

  /** 删除绑定；不存在返回 false（幂等）。 */
  public boolean delete(String processDefinitionKey) {
    FlowableProcessBindingEntity entity = selectByKey(trimToNull(processDefinitionKey));
    if (entity == null) {
      return false;
    }
    bindingMapper.deleteById(entity.getId());
    log.info("流程绑定已删除: key={}", processDefinitionKey);
    return true;
  }

  /** 启用 / 停用绑定。 */
  public FlowableDtos.ProcessBindingResponse updateStatus(String processDefinitionKey, int status) {
    FlowableProcessBindingEntity entity = selectByKey(trimToNull(processDefinitionKey));
    if (entity == null) {
      throw new BusinessException(404, "流程绑定不存在: " + processDefinitionKey);
    }
    entity.setStatus(normalizeStatus(status));
    bindingMapper.updateById(entity);
    log.info("流程绑定状态已更新: key={} status={}", processDefinitionKey, entity.getStatus());
    return toResponse(entity);
  }

  private FlowableProcessBindingEntity selectByKey(String key) {
    if (key == null) {
      return null;
    }
    return bindingMapper.selectOne(
        new LambdaQueryWrapper<FlowableProcessBindingEntity>()
            .eq(FlowableProcessBindingEntity::getProcessDefinitionKey, key));
  }

  private int normalizeStatus(int status) {
    return status == STATUS_ENABLED ? STATUS_ENABLED : STATUS_DISABLED;
  }

  private FlowableDtos.ProcessBindingResponse toResponse(FlowableProcessBindingEntity entity) {
    FlowableDtos.ProcessBindingResponse r = new FlowableDtos.ProcessBindingResponse();
    r.setId(entity.getId());
    r.setProcessDefinitionKey(entity.getProcessDefinitionKey());
    r.setBusinessType(entity.getBusinessType());
    r.setBusinessIdVariable(entity.getBusinessIdVariable());
    r.setStatus(entity.getStatus());
    r.setRemark(entity.getRemark());
    r.setCreatedAt(entity.getCreatedAt());
    r.setUpdatedAt(entity.getUpdatedAt());
    return r;
  }

  private String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
