package com.yangyun.llmai.erp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.erp.context.ErpTenantContext;
import com.yangyun.llmai.erp.dto.ErpItemDtos;
import com.yangyun.llmai.erp.port.ItemSyncPort;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ERP 物料主数据服务。
 *
 * <p>物料是采购、生产、库存、成本共用的集团级主数据，本服务只维护主数据本身， 不做库存与成本核算。
 *
 * <h3>关键业务规则</h3>
 *
 * <ul>
 *   <li>物料编码在租户内唯一，数据库有唯一索引兜底，代码查重只是提前给出友好提示；
 *   <li>{@code isPurchased} 决定物料走采购还是走 BOM 自产，填错会导致领料链路断掉；
 *   <li>停用（INACTIVE）与淘汰（OBSOLETE）的区别：前者可恢复，后者不可再被新单据引用。
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErpItemService {

  /** 启用状态。 */
  static final String STATUS_ACTIVE = "ACTIVE";

  /** 停用状态，可恢复。 */
  static final String STATUS_INACTIVE = "INACTIVE";

  /** 淘汰状态，不可再被新单据引用。 */
  static final String STATUS_OBSOLETE = "OBSOLETE";

  /** 外购。 */
  private static final int PURCHASED_YES = 1;

  private final ErpItemMapper itemMapper;
  private final ItemSyncPort itemSyncPort;

  /**
   * 创建物料。
   *
   * @param req 创建请求
   * @return 新建物料ID
   */
  @Transactional
  public Long create(ErpItemDtos.CreateItemRequest req) {
    requireItemCodeAvailable(req.getItemCode(), null);

    ErpItemEntity entity = new ErpItemEntity();
    entity.setTenantId(ErpTenantContext.currentTenantId());
    entity.setItemCode(req.getItemCode());
    entity.setItemName(req.getItemName());
    entity.setItemType(req.getItemType());
    entity.setSpec(req.getSpec());
    entity.setUnit(req.getUnit());
    entity.setTraceType(req.getTraceType());
    entity.setShelfLifeDays(req.getShelfLifeDays());
    entity.setDefaultVersion(resolveDefaultVersion(req.getDefaultVersion()));
    entity.setPurchaseUnit(req.getPurchaseUnit());
    entity.setConvertRatio(req.getConvertRatio());
    entity.setIsPurchased(req.getIsPurchased());
    entity.setDefaultSupplierId(req.getDefaultSupplierId());
    entity.setStandardCost(req.getStandardCost());
    entity.setStatus(
        req.getStatus() == null || req.getStatus().isBlank() ? STATUS_ACTIVE : req.getStatus());
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);

    validatePurchaseFields(entity);
    itemMapper.insert(entity);

    log.info(
        "[ERP 物料] 创建物料 id={} code={} type={} purchased={}",
        entity.getId(),
        entity.getItemCode(),
        entity.getItemType(),
        entity.getIsPurchased());

    // 同步到 MES 物料缓存（upsert 语义）
    syncToItem(entity);

    return entity.getId();
  }

  /**
   * 更新物料。
   *
   * <p>物料编码不允许修改——它已被采购单、BOM、库存流水引用，改了会导致历史单据对不上物料。
   *
   * @param id 物料ID
   * @param req 更新请求
   */
  @Transactional
  public void update(Long id, ErpItemDtos.UpdateItemRequest req) {
    ErpItemEntity entity = requireItem(id);
    requireVersionMatch(entity, req.getVersionNo());

    entity.setItemName(req.getItemName());
    entity.setItemType(req.getItemType());
    entity.setSpec(req.getSpec());
    entity.setUnit(req.getUnit());
    entity.setTraceType(req.getTraceType());
    entity.setShelfLifeDays(req.getShelfLifeDays());
    entity.setDefaultVersion(req.getDefaultVersion());
    entity.setPurchaseUnit(req.getPurchaseUnit());
    entity.setConvertRatio(req.getConvertRatio());
    entity.setIsPurchased(req.getIsPurchased());
    entity.setDefaultSupplierId(req.getDefaultSupplierId());
    entity.setStandardCost(req.getStandardCost());
    if (req.getStatus() != null && !req.getStatus().isBlank()) {
      entity.setStatus(req.getStatus());
    }
    entity.setRemark(req.getRemark());

    validatePurchaseFields(entity);
    itemMapper.updateById(entity);

    log.info("[ERP 物料] 更新物料 id={} code={}", id, entity.getItemCode());

    // 同步到 MES 物料缓存（upsert 语义）
    syncToItem(entity);
  }

  /**
   * 删除物料（逻辑删除）。
   *
   * <p>已被引用的物料不允许删除，否则历史单据会指向不存在的物料。
   *
   * @param id 物料ID
   */
  @Transactional
  public void delete(Long id) {
    ErpItemEntity entity = requireItem(id);
    // BOM 引用检查在 BOM 表建立后补上；当前仅拦截淘汰状态物料被误删
    if (STATUS_OBSOLETE.equals(entity.getStatus())) {
      entity.setIsDeleted(1);
      itemMapper.updateById(entity);
      log.info("[ERP 物料] 删除已淘废物料 id={} code={}", id, entity.getItemCode());
      return;
    }
    throw BusinessException.badRequest(
        "物料 %s 状态为 %s，只有已淘汰的物料才能删除；如需停用请改为 INACTIVE"
            .formatted(entity.getItemCode(), entity.getStatus()));
  }

  /**
   * 分页查询物料。
   *
   * @param query 查询条件
   * @return 分页结果
   */
  public PageResult<ErpItemDtos.ItemResponse> page(ErpItemDtos.ItemQuery query) {
    LambdaQueryWrapper<ErpItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpItemEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpItemEntity::getIsDeleted, 0);
    wrapper.eq(
        query.getItemType() != null && !query.getItemType().isBlank(),
        ErpItemEntity::getItemType,
        query.getItemType());
    wrapper.eq(
        query.getStatus() != null && !query.getStatus().isBlank(),
        ErpItemEntity::getStatus,
        query.getStatus());

    String keyword = query.getKeyword();
    if (keyword != null && !keyword.isBlank()) {
      String trimmed = keyword.trim();
      // 关键字非空才拼 OR 条件，避免生成「WHERE (... AND )」这种非法 SQL
      wrapper.and(
          kw ->
              kw.like(ErpItemEntity::getItemCode, trimmed)
                  .or()
                  .like(ErpItemEntity::getItemName, trimmed));
    }
    wrapper.orderByDesc(ErpItemEntity::getId);

    Page<ErpItemEntity> result =
        itemMapper.selectPage(
            new Page<>(
                PageQuery.normalizePage(query.getPage()),
                PageQuery.normalizePageSize(query.getPageSize())),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 查单个物料。
   *
   * @param id 物料ID
   * @return 物料详情
   */
  public ErpItemDtos.ItemResponse get(Long id) {
    return toResponse(requireItem(id));
  }

  /**
   * 按编码批量查物料，供 BOM 维护与采购单据使用。
   *
   * @param itemCodes 物料编码集合
   * @return 物料列表，编码不存在的不出现在结果中
   */
  public List<ErpItemEntity> listByCodes(List<String> itemCodes) {
    if (itemCodes == null || itemCodes.isEmpty()) {
      return List.of();
    }
    LambdaQueryWrapper<ErpItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpItemEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpItemEntity::getIsDeleted, 0);
    wrapper.in(ErpItemEntity::getItemCode, itemCodes);
    return itemMapper.selectList(wrapper);
  }

  /** 编码唯一性校验。 */
  private void requireItemCodeAvailable(String itemCode, Long excludeId) {
    LambdaQueryWrapper<ErpItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpItemEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpItemEntity::getItemCode, itemCode);
    wrapper.eq(ErpItemEntity::getIsDeleted, 0);
    wrapper.ne(excludeId != null, ErpItemEntity::getId, excludeId);
    if (itemMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("物料编码 %s 已存在".formatted(itemCode));
    }
  }

  /** 取物料，不存在或非本租户抛 404。 */
  private ErpItemEntity requireItem(Long id) {
    ErpItemEntity entity = itemMapper.selectById(id);
    if (entity == null
        || !Objects.equals(entity.getTenantId(), ErpTenantContext.currentTenantId())
        || Objects.equals(entity.getIsDeleted(), 1)) {
      throw BusinessException.notFound("物料不存在");
    }
    return entity;
  }

  /**
   * 校验采购相关字段的搭配。
   *
   * <p>填了采购单位就必须给换算率，否则采购数量无法折算成领用数量， 会出现「采购 10 箱、领料按 10 个扣」这种账实不符。
   */
  /** 同步物料到 MES 缓存（容错：同步失败不影响 ERP 主流程，只记日志）。 */
  private void syncToItem(ErpItemEntity entity) {
    try {
      itemSyncPort.syncItem(
          entity.getItemCode(),
          entity.getItemName(),
          entity.getItemType(),
          entity.getSpec(),
          entity.getUnit(),
          entity.getTraceType(),
          entity.getShelfLifeDays(),
          entity.getDefaultVersion(),
          entity.getStandardCost(),
          entity.getStatus(),
          entity.getRemark());
    } catch (Exception e) {
      log.warn("[ERP 物料] 同步 MES 物料缓存失败 code={} err={}", entity.getItemCode(), e.getMessage());
    }
  }

  private void validatePurchaseFields(ErpItemEntity entity) {
    boolean hasPurchaseUnit =
        entity.getPurchaseUnit() != null && !entity.getPurchaseUnit().isBlank();
    if (hasPurchaseUnit && entity.getConvertRatio() == null) {
      throw BusinessException.badRequest(
          "填写采购单位 %s 时必须同时填写换算率，否则采购数量无法折算为领用数量".formatted(entity.getPurchaseUnit()));
    }
    if (!hasPurchaseUnit && entity.getConvertRatio() != null) {
      throw BusinessException.badRequest("未填采购单位时不应填写换算率");
    }
    if (Objects.equals(entity.getIsPurchased(), PURCHASED_YES)
        && (entity.getDefaultSupplierId() == null)) {
      log.debug("[ERP 物料] 外购物料 {} 未指定默认供应商，采购时需手工选择", entity.getItemCode());
    }
  }

  /** 默认版本号，未填时给 V1。 */
  private String resolveDefaultVersion(String defaultVersion) {
    return defaultVersion == null || defaultVersion.isBlank() ? "V1" : defaultVersion;
  }

  /** 乐观锁校验，防止并发覆盖。 */
  private void requireVersionMatch(ErpItemEntity entity, Integer requestVersion) {
    if (!Objects.equals(entity.getVersionNo(), requestVersion)) {
      throw BusinessException.badRequest("物料已被其他人修改，请刷新后重试");
    }
  }

  /** 实体转响应。 */
  private ErpItemDtos.ItemResponse toResponse(ErpItemEntity entity) {
    ErpItemDtos.ItemResponse resp = new ErpItemDtos.ItemResponse();
    resp.setId(entity.getId());
    resp.setTenantId(entity.getTenantId());
    resp.setItemCode(entity.getItemCode());
    resp.setItemName(entity.getItemName());
    resp.setItemType(entity.getItemType());
    resp.setSpec(entity.getSpec());
    resp.setUnit(entity.getUnit());
    resp.setTraceType(entity.getTraceType());
    resp.setShelfLifeDays(entity.getShelfLifeDays());
    resp.setDefaultVersion(entity.getDefaultVersion());
    resp.setPurchaseUnit(entity.getPurchaseUnit());
    resp.setConvertRatio(entity.getConvertRatio());
    resp.setIsPurchased(entity.getIsPurchased());
    resp.setDefaultSupplierId(entity.getDefaultSupplierId());
    resp.setStandardCost(entity.getStandardCost());
    resp.setStatus(entity.getStatus());
    resp.setRemark(entity.getRemark());
    resp.setCreatedBy(entity.getCreatedBy());
    resp.setCreatedAt(entity.getCreatedAt());
    resp.setUpdatedBy(entity.getUpdatedBy());
    resp.setUpdatedAt(entity.getUpdatedAt());
    resp.setVersionNo(entity.getVersionNo());
    return resp;
  }
}
