package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesItemEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesItemMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.ItemDtos;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 物料主数据服务。
 *
 * <p>{@code traceType} 是整个追溯体系的总开关，一旦工单下达锁定版本后不得随意改；本服务只做主数据维护， 追溯快照由工单侧持有。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesItemService {

  /** 启用状态。 */
  private static final String STATUS_ACTIVE = "active";

  /** 停用状态。 */
  private static final String STATUS_DISABLED = "disabled";

  private final MesItemMapper itemMapper;

  /**
   * 创建物料。
   *
   * @param req 创建请求
   * @return 新建物料ID
   */
  @Transactional
  public Long create(ItemDtos.CreateItemRequest req) {
    requireItemCodeAvailable(req.getItemCode(), null);
    MesItemEntity entity = new MesItemEntity();
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setTenantId(MesFactoryContext.currentTenantId());
    entity.setItemCode(req.getItemCode());
    entity.setItemName(req.getItemName());
    entity.setItemType(req.getItemType());
    entity.setSpec(req.getSpec());
    entity.setUnit(req.getUnit());
    entity.setTraceType(req.getTraceType());
    entity.setShelfLifeDays(req.getShelfLifeDays());
    entity.setDefaultVersion(req.getDefaultVersion());
    entity.setStandardCost(req.getStandardCost());
    entity.setStatus(STATUS_ACTIVE);
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    itemMapper.insert(entity);
    log.info("[MES 物料] 创建物料 id={} code={}", entity.getId(), entity.getItemCode());
    return entity.getId();
  }

  /**
   * 更新物料。
   *
   * @param id 物料ID
   * @param req 更新请求
   */
  @Transactional
  public void update(Long id, ItemDtos.UpdateItemRequest req) {
    MesItemEntity entity = requireItem(id);
    if (req.getItemName() != null) {
      entity.setItemName(req.getItemName());
    }
    if (req.getItemType() != null) {
      entity.setItemType(req.getItemType());
    }
    if (req.getSpec() != null) {
      entity.setSpec(req.getSpec());
    }
    if (req.getUnit() != null) {
      entity.setUnit(req.getUnit());
    }
    if (req.getTraceType() != null && !Objects.equals(req.getTraceType(), entity.getTraceType())) {
      // 追溯粒度决定所有表的字段用法，改粒度会让历史数据失去追溯依据，直接拒绝
      throw BusinessException.badRequest("追溯粒度不允许修改，历史批次或序列号将无法继续追溯");
    }
    if (req.getShelfLifeDays() != null) {
      entity.setShelfLifeDays(req.getShelfLifeDays());
    }
    if (req.getDefaultVersion() != null) {
      entity.setDefaultVersion(req.getDefaultVersion());
    }
    if (req.getStandardCost() != null) {
      entity.setStandardCost(req.getStandardCost());
    }
    if (req.getStatus() != null) {
      requireStatusTransition(req.getStatus());
      entity.setStatus(req.getStatus());
    }
    if (req.getRemark() != null) {
      entity.setRemark(req.getRemark());
    }
    entity.setUpdatedAt(new Date());
    itemMapper.updateById(entity);
    log.info("[MES 物料] 更新物料 id={}", id);
  }

  /**
   * 查询物料详情。
   *
   * @param id 物料ID
   * @return 物料响应
   */
  public ItemDtos.ItemResponse getById(Long id) {
    return toResponse(requireItem(id));
  }

  /**
   * 分页查询物料。
   *
   * @param page 页码，从 1 开始
   * @param pageSize 每页条数，上限 100
   * @param itemType 物料类型过滤，可为空
   * @param traceType 追溯粒度过滤，可为空
   * @param keyword 编码或名称模糊搜索，可为空
   * @return 分页结果
   */
  public PageResult<ItemDtos.ItemResponse> list(
      int page, int pageSize, String itemType, String traceType, String keyword) {
    LambdaQueryWrapper<MesItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesItemEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(itemType != null && !itemType.isBlank(), MesItemEntity::getItemType, itemType);
    wrapper.eq(traceType != null && !traceType.isBlank(), MesItemEntity::getTraceType, traceType);
    // 用带 condition 的 and 重载：keyword 为空时整段括号都不拼，
    // 否则会生成 `AND ()` 让 MySQL 报语法错误（列表接口不带关键词搜索时必现）。
    wrapper.and(
        keyword != null && !keyword.isBlank(),
        kw ->
            kw.like(MesItemEntity::getItemCode, keyword)
                .or()
                .like(MesItemEntity::getItemName, keyword));
    wrapper.orderByDesc(MesItemEntity::getId);
    Page<MesItemEntity> result =
        itemMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 按ID批量查物料，供报工等环节一次性取数，避免循环单条查询（N+1）。
   *
   * @param ids 物料ID集合
   * @return 物料列表，入参为空时返回空列表
   */
  public List<MesItemEntity> listByIds(List<Long> ids) {
    if (ids == null || ids.isEmpty()) {
      return List.of();
    }
    return itemMapper.selectBatchIds(ids);
  }

  /**
   * 查启用中的物料，不存在或已停用都抛 400。
   *
   * @param id 物料ID
   * @return 物料实体
   */
  public MesItemEntity requireActiveItem(Long id) {
    MesItemEntity entity = requireItem(id);
    if (!STATUS_ACTIVE.equals(entity.getStatus())) {
      throw BusinessException.badRequest("物料 %s 已停用，不能参与生产".formatted(entity.getItemCode()));
    }
    return entity;
  }

  /** 校验物料编码在本工厂内唯一（数据库唯一索引兜底，此处先给出可读提示）。 */
  private void requireItemCodeAvailable(String itemCode, Long excludeId) {
    LambdaQueryWrapper<MesItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesItemEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesItemEntity::getItemCode, itemCode);
    wrapper.ne(excludeId != null, MesItemEntity::getId, excludeId);
    if (itemMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("物料编码 %s 已存在".formatted(itemCode));
    }
  }

  /** 取物料，不存在抛 404。 */
  private MesItemEntity requireItem(Long id) {
    MesItemEntity entity = itemMapper.selectById(id);
    if (entity == null
        || !Objects.equals(entity.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("物料不存在");
    }
    return entity;
  }

  /** 状态取值校验，拦截非法枚举值落库。 */
  private void requireStatusTransition(String status) {
    if (!STATUS_ACTIVE.equals(status) && !STATUS_DISABLED.equals(status)) {
      throw BusinessException.badRequest("状态不合法，仅支持 active/disabled");
    }
  }

  /** 实体转响应。 */
  private ItemDtos.ItemResponse toResponse(MesItemEntity entity) {
    ItemDtos.ItemResponse resp = new ItemDtos.ItemResponse();
    resp.setId(entity.getId());
    resp.setItemCode(entity.getItemCode());
    resp.setItemName(entity.getItemName());
    resp.setItemType(entity.getItemType());
    resp.setSpec(entity.getSpec());
    resp.setUnit(entity.getUnit());
    resp.setTraceType(entity.getTraceType());
    resp.setShelfLifeDays(entity.getShelfLifeDays());
    resp.setDefaultVersion(entity.getDefaultVersion());
    resp.setStandardCost(entity.getStandardCost());
    resp.setStatus(entity.getStatus());
    resp.setRemark(entity.getRemark());
    resp.setCreatedAt(entity.getCreatedAt());
    resp.setUpdatedAt(entity.getUpdatedAt());
    return resp;
  }
}
