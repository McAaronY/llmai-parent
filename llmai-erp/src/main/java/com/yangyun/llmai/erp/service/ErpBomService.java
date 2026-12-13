package com.yangyun.llmai.erp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.erp.ErpBomEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpBomItemEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpBomItemMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpBomMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.erp.context.ErpTenantContext;
import com.yangyun.llmai.erp.dto.ErpBomDtos.BomItemNode;
import com.yangyun.llmai.erp.dto.ErpBomDtos.BomItemResponse;
import com.yangyun.llmai.erp.dto.ErpBomDtos.BomQuery;
import com.yangyun.llmai.erp.dto.ErpBomDtos.BomResponse;
import com.yangyun.llmai.erp.dto.ErpBomDtos.CreateBomRequest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ERP BOM 维护服务。
 *
 * <p>只负责 BOM 本身的增删改查与树形组装；用料计算在 {@link ErpBomExplosionService}。
 *
 * <h3>状态流转</h3>
 *
 * <pre>
 * DRAFT（草稿，可随意改） → ACTIVE（生效，参与用料计算） → OBSOLETE（作废）
 * </pre>
 *
 * <p>同一产品的同一版本只能有一个 ACTIVE，否则算用料时不知道用哪份。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErpBomService {

  /** 草稿。 */
  public static final String STATUS_DRAFT = "DRAFT";

  /** 生效。 */
  public static final String STATUS_ACTIVE = "ACTIVE";

  /** 作废。 */
  public static final String STATUS_OBSOLETE = "OBSOLETE";

  /** 半成品类型。 */
  private static final String ITEM_TYPE_SEMI = "SEMI";

  /** 默认基准产量。 */
  private static final BigDecimal DEFAULT_BASE_QTY = BigDecimal.ONE;

  /** 默认损耗率。 */
  private static final BigDecimal DEFAULT_LOSS_RATE = BigDecimal.ZERO;

  /** 单层最大深度，防止恶意深嵌套把请求打爆。 */
  private static final int MAX_TREE_DEPTH = 10;

  private final ErpBomMapper bomMapper;
  private final ErpBomItemMapper bomItemMapper;
  private final ErpItemMapper itemMapper;

  /**
   * 创建 BOM（含明细树）。
   *
   * @param req 创建请求
   * @return 新建 BOM ID
   */
  @Transactional
  public Long create(CreateBomRequest req) {
    requireItemExists(req.getItemId());
    requireVersionNotDuplicated(req.getItemId(), req.getBomVersion(), null);

    ErpBomEntity bom = new ErpBomEntity();
    bom.setTenantId(ErpTenantContext.currentTenantId());
    bom.setItemId(req.getItemId());
    bom.setBomVersion(req.getBomVersion());
    bom.setBaseQty(req.getBaseQty() == null ? DEFAULT_BASE_QTY : req.getBaseQty());
    bom.setStatus(
        req.getStatus() == null || req.getStatus().isBlank() ? STATUS_DRAFT : req.getStatus());
    bom.setEffectiveDate(req.getEffectiveDate());
    bom.setExpireDate(req.getExpireDate());
    bom.setRemark(req.getRemark());
    bom.setIsDeleted(0);
    bom.setVersionNo(0);

    if (STATUS_ACTIVE.equals(bom.getStatus())) {
      requireNoOtherActiveBom(req.getItemId());
    }
    bomMapper.insert(bom);

    saveItems(bom.getId(), req.getItems(), null, 1);
    log.info(
        "[ERP BOM] 创建 BOM id={} 产品={} 版本={} 状态={} 明细={}行",
        bom.getId(),
        req.getItemId(),
        bom.getBomVersion(),
        bom.getStatus(),
        req.getItems().size());
    return bom.getId();
  }

  /**
   * 变更 BOM 状态。
   *
   * @param id BOM ID
   * @param targetStatus 目标状态
   */
  @Transactional
  public void changeStatus(Long id, String targetStatus) {
    ErpBomEntity bom = requireBom(id);
    if (targetStatus == null || targetStatus.isBlank()) {
      throw BusinessException.badRequest("目标状态不能为空");
    }
    if (!List.of(STATUS_DRAFT, STATUS_ACTIVE, STATUS_OBSOLETE).contains(targetStatus)) {
      throw BusinessException.badRequest("状态不合法，仅支持 DRAFT/ACTIVE/OBSOLETE");
    }
    if (STATUS_ACTIVE.equals(targetStatus)) {
      requireBomHasItems(id);
      requireNoOtherActiveBom(bom.getItemId());
    }

    bom.setStatus(targetStatus);
    bomMapper.updateById(bom);
    log.info("[ERP BOM] 状态变更 id={} → {}", id, targetStatus);
  }

  /**
   * 删除 BOM（逻辑删除，连带明细）。
   *
   * @param id BOM ID
   */
  @Transactional
  public void delete(Long id) {
    ErpBomEntity bom = requireBom(id);
    if (STATUS_ACTIVE.equals(bom.getStatus())) {
      throw BusinessException.badRequest("生效中的 BOM 不能删除，请先作废");
    }
    bom.setIsDeleted(1);
    bomMapper.updateById(bom);

    LambdaQueryWrapper<ErpBomItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomItemEntity::getBomId, id);
    ErpBomItemEntity patch = new ErpBomItemEntity();
    patch.setIsDeleted(1);
    bomItemMapper.update(patch, wrapper);
    log.info("[ERP BOM] 删除 BOM id={}", id);
  }

  /**
   * 分页查询 BOM。
   *
   * @param query 查询条件
   * @return 分页结果
   */
  public PageResult<BomResponse> page(BomQuery query) {
    LambdaQueryWrapper<ErpBomEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpBomEntity::getIsDeleted, 0);
    wrapper.eq(query.getItemId() != null, ErpBomEntity::getItemId, query.getItemId());
    wrapper.eq(
        query.getStatus() != null && !query.getStatus().isBlank(),
        ErpBomEntity::getStatus,
        query.getStatus());
    wrapper.orderByDesc(ErpBomEntity::getId);

    Page<ErpBomEntity> result =
        bomMapper.selectPage(
            new Page<>(
                PageQuery.normalizePage(query.getPage()),
                PageQuery.normalizePageSize(query.getPageSize())),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponseWithItems);
  }

  /**
   * 查 BOM 详情（含明细树）。
   *
   * @param id BOM ID
   * @return BOM 详情
   */
  public BomResponse get(Long id) {
    return toResponseWithItems(requireBom(id));
  }

  /**
   * 查某产品当前生效的 BOM。
   *
   * @param itemId 产品ID
   * @return BOM 详情；没有生效 BOM 时抛业务异常
   */
  public BomResponse getActiveByItem(Long itemId) {
    LambdaQueryWrapper<ErpBomEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpBomEntity::getItemId, itemId);
    wrapper.eq(ErpBomEntity::getIsDeleted, 0);
    wrapper.eq(ErpBomEntity::getStatus, STATUS_ACTIVE);
    wrapper.orderByDesc(ErpBomEntity::getId);
    List<ErpBomEntity> list = bomMapper.selectList(wrapper);
    if (list.isEmpty()) {
      throw BusinessException.notFound("该产品没有生效的 BOM");
    }
    return toResponseWithItems(list.get(0));
  }

  /** 校验产品存在。 */
  private void requireItemExists(Long itemId) {
    ErpItemEntity item = itemMapper.selectById(itemId);
    if (item == null || Objects.equals(item.getIsDeleted(), 1)) {
      throw BusinessException.badRequest("产品不存在：" + itemId);
    }
  }

  /** 同产品同版本不可重复。 */
  private void requireVersionNotDuplicated(Long itemId, String version, Long excludeId) {
    LambdaQueryWrapper<ErpBomEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpBomEntity::getItemId, itemId);
    wrapper.eq(ErpBomEntity::getBomVersion, version);
    wrapper.eq(ErpBomEntity::getIsDeleted, 0);
    wrapper.ne(excludeId != null, ErpBomEntity::getId, excludeId);
    if (bomMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("该产品已存在版本 %s 的 BOM".formatted(version));
    }
  }

  /** 同产品只允许一份生效 BOM。 */
  private void requireNoOtherActiveBom(Long itemId) {
    LambdaQueryWrapper<ErpBomEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpBomEntity::getItemId, itemId);
    wrapper.eq(ErpBomEntity::getIsDeleted, 0);
    wrapper.eq(ErpBomEntity::getStatus, STATUS_ACTIVE);
    if (bomMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("该产品已有生效中的 BOM，请先将原 BOM 作废后再启用新的");
    }
  }

  /** BOM 必须有明细才允许生效——空 BOM 算出来是「不需要任何料」，会误导齐套判断。 */
  private void requireBomHasItems(Long bomId) {
    LambdaQueryWrapper<ErpBomItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomItemEntity::getBomId, bomId);
    wrapper.eq(ErpBomItemEntity::getIsDeleted, 0);
    if (bomItemMapper.selectCount(wrapper) == 0) {
      throw BusinessException.badRequest("BOM 没有任何明细，不能置为生效");
    }
  }

  /**
   * 递归保存明细树，同时写入 lineLevel 与 parentBomItemId。
   *
   * @param bomId 所属 BOM
   * @param nodes 前端提交的树
   * @param parentId 父行ID，顶层为 null
   * @param level 当前层级
   */
  private void saveItems(Long bomId, List<BomItemNode> nodes, Long parentId, int level) {
    if (level > MAX_TREE_DEPTH) {
      throw BusinessException.badRequest("BOM 层级超过 %d 层".formatted(MAX_TREE_DEPTH));
    }
    if (nodes == null || nodes.isEmpty()) {
      return;
    }
    for (BomItemNode node : nodes) {
      requireItemExists(node.getComponentItemId());
      ErpItemEntity component = itemMapper.selectById(node.getComponentItemId());

      ErpBomItemEntity entity = new ErpBomItemEntity();
      entity.setTenantId(ErpTenantContext.currentTenantId());
      entity.setBomId(bomId);
      entity.setParentBomItemId(parentId);
      entity.setLineLevel(level);
      entity.setComponentItemId(node.getComponentItemId());
      entity.setQtyPer(node.getQtyPer());
      // 单位冗余自物料主数据，避免单据显示时逐行回查
      entity.setUnit(component.getUnit());
      entity.setLossRate(node.getLossRate() == null ? DEFAULT_LOSS_RATE : node.getLossRate());
      // 未显式指定半成品标记时，按物料类型自动判定
      entity.setSemiFinished(
          node.getSemiFinished() == null
              ? (ITEM_TYPE_SEMI.equals(component.getItemType()) ? 1 : 0)
              : node.getSemiFinished());
      entity.setPositionNo(node.getPositionNo());
      entity.setSortOrder(node.getSortOrder() == null ? 0 : node.getSortOrder());
      entity.setRemark(node.getRemark());
      entity.setIsDeleted(0);
      entity.setVersionNo(0);
      bomItemMapper.insert(entity);

      saveItems(bomId, node.getChildren(), entity.getId(), level + 1);
    }
  }

  /** 取 BOM，不存在或非本租户抛 404。 */
  private ErpBomEntity requireBom(Long id) {
    ErpBomEntity entity = bomMapper.selectById(id);
    if (entity == null
        || !Objects.equals(entity.getTenantId(), ErpTenantContext.currentTenantId())
        || Objects.equals(entity.getIsDeleted(), 1)) {
      throw BusinessException.notFound("BOM 不存在");
    }
    return entity;
  }

  /** 组装带明细树的响应。 */
  private BomResponse toResponseWithItems(ErpBomEntity bom) {
    BomResponse resp = new BomResponse();
    resp.setId(bom.getId());
    resp.setTenantId(bom.getTenantId());
    resp.setItemId(bom.getItemId());
    resp.setBomVersion(bom.getBomVersion());
    resp.setBaseQty(bom.getBaseQty());
    resp.setStatus(bom.getStatus());
    resp.setEffectiveDate(bom.getEffectiveDate());
    resp.setExpireDate(bom.getExpireDate());
    resp.setRemark(bom.getRemark());
    resp.setCreatedAt(bom.getCreatedAt());
    resp.setUpdatedAt(bom.getUpdatedAt());
    resp.setVersionNo(bom.getVersionNo());

    ErpItemEntity product = itemMapper.selectById(bom.getItemId());
    if (product != null) {
      resp.setItemCode(product.getItemCode());
      resp.setItemName(product.getItemName());
    }
    resp.setItems(buildTree(bom.getId()));
    return resp;
  }

  /**
   * 把扁平明细组装成树。
   *
   * <p>一次查出全部明细再在内存建树，避免逐层回表（N+1 问题）。
   */
  private List<BomItemResponse> buildTree(Long bomId) {
    LambdaQueryWrapper<ErpBomItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomItemEntity::getBomId, bomId);
    wrapper.eq(ErpBomItemEntity::getIsDeleted, 0);
    wrapper.orderByAsc(ErpBomItemEntity::getLineLevel);
    wrapper.orderByAsc(ErpBomItemEntity::getSortOrder);
    List<ErpBomItemEntity> flat = bomItemMapper.selectList(wrapper);
    if (flat.isEmpty()) {
      return List.of();
    }

    Map<Long, List<ErpBomItemEntity>> childrenByParent = new HashMap<>();
    Set<Long> itemIds = new HashSet<>();
    for (ErpBomItemEntity item : flat) {
      childrenByParent.computeIfAbsent(item.getParentBomItemId(), k -> new ArrayList<>()).add(item);
      itemIds.add(item.getComponentItemId());
    }
    Map<Long, ErpItemEntity> itemMap = loadItems(itemIds);

    return assemble(childrenByParent.getOrDefault(null, List.of()), childrenByParent, itemMap);
  }

  /** 递归组装响应树。 */
  private List<BomItemResponse> assemble(
      List<ErpBomItemEntity> nodes,
      Map<Long, List<ErpBomItemEntity>> childrenByParent,
      Map<Long, ErpItemEntity> itemMap) {
    List<BomItemResponse> result = new ArrayList<>(nodes.size());
    for (ErpBomItemEntity node : nodes) {
      result.add(toItemResponse(node, childrenByParent, itemMap));
    }
    return result;
  }

  /** 单行转响应，并挂上子节点。 */
  private BomItemResponse toItemResponse(
      ErpBomItemEntity node,
      Map<Long, List<ErpBomItemEntity>> childrenByParent,
      Map<Long, ErpItemEntity> itemMap) {
    BomItemResponse resp = new BomItemResponse();
    resp.setId(node.getId());
    resp.setBomId(node.getBomId());
    resp.setParentBomItemId(node.getParentBomItemId());
    resp.setLineLevel(node.getLineLevel());
    resp.setComponentItemId(node.getComponentItemId());
    resp.setQtyPer(node.getQtyPer());
    resp.setUnit(node.getUnit());
    resp.setLossRate(node.getLossRate());
    resp.setSemiFinished(node.getSemiFinished());
    resp.setPositionNo(node.getPositionNo());
    resp.setSortOrder(node.getSortOrder());
    resp.setRemark(node.getRemark());

    ErpItemEntity component = itemMap.get(node.getComponentItemId());
    if (component != null) {
      resp.setComponentCode(component.getItemCode());
      resp.setComponentName(component.getItemName());
      resp.setComponentType(component.getItemType());
    }
    resp.setChildren(
        assemble(
            childrenByParent.getOrDefault(node.getId(), List.of()), childrenByParent, itemMap));
    return resp;
  }

  /** 批量取物料，避免逐行查询。 */
  private Map<Long, ErpItemEntity> loadItems(Set<Long> itemIds) {
    if (itemIds.isEmpty()) {
      return Map.of();
    }
    LambdaQueryWrapper<ErpItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.in(ErpItemEntity::getId, itemIds);
    Map<Long, ErpItemEntity> map = new HashMap<>();
    for (ErpItemEntity item : itemMapper.selectList(wrapper)) {
      map.put(item.getId(), item);
    }
    return map;
  }
}
