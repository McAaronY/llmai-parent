package com.yangyun.llmai.erp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.db.entity.erp.ErpBomEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpBomItemEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpBomItemMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpBomMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.erp.context.ErpTenantContext;
import com.yangyun.llmai.erp.dto.MaterialRequirementDtos.ExplosionResult;
import com.yangyun.llmai.erp.dto.MaterialRequirementDtos.Requirement;
import com.yangyun.llmai.erp.service.BomTreeExpander.Node;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * BOM 用料展开：把「生产某产品 N 个」算成「需要哪些料、各多少」。
 *
 * <p>这不是业务流程，是工单算用料时的<b>被动查询</b>——没人要生产，这段逻辑不会跑。
 *
 * <p>职责划分：本类只负责「查库 + 组装成树」， 递归计算的算术部分在 {@link BomTreeExpander}（纯函数，可脱离数据库测试）。
 * 这样拆是为了让「循环引用、层级过深、同料累加」这三个易错点能被真正测到。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErpBomExplosionService {

  /** 半成品类型。 */
  private static final String ITEM_TYPE_SEMI = "SEMI";

  /** 生效状态，与 erp_bom.status 取值一致。 */
  static final String STATUS_ACTIVE = "ACTIVE";

  private final ErpBomMapper bomMapper;
  private final ErpBomItemMapper bomItemMapper;
  private final ErpItemMapper itemMapper;

  /**
   * 展开用料。
   *
   * @param productId 产品ID
   * @param quantity 生产数量
   * @return 展开结果
   */
  public ExplosionResult explode(Long productId, BigDecimal quantity) {
    if (productId == null) {
      throw BusinessException.badRequest("产品不能为空");
    }
    if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
      throw BusinessException.badRequest("生产数量必须大于 0");
    }

    ErpBomEntity bom = requireActiveBom(productId);
    List<Node> roots = buildRoots(bom.getId());

    Map<Long, Requirement> accumulated;
    try {
      accumulated = BomTreeExpander.expand(roots, quantity, this::loadItem);
    } catch (IllegalArgumentException e) {
      // 配置类错误转成可读的业务提示，前端直接展示
      throw BusinessException.badRequest(e.getMessage());
    }

    ExplosionResult result = new ExplosionResult();
    result.setProductId(productId);
    result.setQuantity(quantity);
    result.setBomVersion(bom.getBomVersion());
    result.setRequirements(new ArrayList<>(accumulated.values()));
    log.info(
        "[ERP BOM] 用料展开 产品={} 数量={} BOM版本={} 需求项={}",
        productId,
        quantity,
        bom.getBomVersion(),
        result.getRequirements().size());
    return result;
  }

  /**
   * 取产品 BOM 的顶层组件。
   *
   * @param bomId BOM ID
   * @return 顶层组件节点
   */
  private List<Node> buildRoots(Long bomId) {
    List<ErpBomItemEntity> rows = listTopLevelItems(bomId);
    List<Node> roots = new ArrayList<>(rows.size());
    for (ErpBomItemEntity row : rows) {
      roots.add(toNode(row));
    }
    return roots;
  }

  /** 把一行明细转成算法节点，递归带上子节点。 */
  private Node toNode(ErpBomItemEntity row) {
    ErpItemEntity component = loadItem(row.getComponentItemId());
    boolean semi = isSemiFinished(row, component);
    List<Node> children = new ArrayList<>();
    if (semi) {
      // 半成品先查它自己的 BOM 再递归；没有生效 BOM 则按叶子处理
      ErpBomEntity childBom = findActiveBom(row.getComponentItemId());
      if (childBom == null) {
        log.debug("[ERP BOM] 半成品 {} 没有生效 BOM，按叶子处理", row.getComponentItemId());
      } else {
        children.addAll(buildRoots(childBom.getId()));
      }
    }
    return new Node(
        row.getId(), row.getComponentItemId(), row.getQtyPer(), row.getLossRate(), semi, children);
  }

  /** 按物料ID取物料。 */
  private ErpItemEntity loadItem(Long itemId) {
    ErpItemEntity item = itemMapper.selectById(itemId);
    if (item == null
        || !Objects.equals(item.getTenantId(), ErpTenantContext.currentTenantId())
        || Objects.equals(item.getIsDeleted(), 1)) {
      throw BusinessException.notFound("物料不存在：" + itemId);
    }
    return item;
  }

  /** 是否半成品：明细标记优先，未标记时按物料类型判定。 */
  private boolean isSemiFinished(ErpBomItemEntity row, ErpItemEntity component) {
    if (row.getSemiFinished() != null) {
      return Objects.equals(row.getSemiFinished(), 1);
    }
    return ITEM_TYPE_SEMI.equals(component.getItemType());
  }

  /** 取当前租户下该产品的生效 BOM，没有则报错。 */
  private ErpBomEntity requireActiveBom(Long productId) {
    ErpBomEntity bom = findActiveBom(productId);
    if (bom == null) {
      throw BusinessException.badRequest("产品尚未配置生效的 BOM，无法计算用料；请先在 ERP 中维护 BOM 并置为生效");
    }
    return bom;
  }

  /** 查生效 BOM，没有返回 null。 */
  private ErpBomEntity findActiveBom(Long itemId) {
    LambdaQueryWrapper<ErpBomEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpBomEntity::getItemId, itemId);
    wrapper.eq(ErpBomEntity::getIsDeleted, 0);
    wrapper.eq(ErpBomEntity::getStatus, STATUS_ACTIVE);
    wrapper.orderByDesc(ErpBomEntity::getId);
    List<ErpBomEntity> list = bomMapper.selectList(wrapper);
    return list.isEmpty() ? null : list.get(0);
  }

  /**
   * 取某个 BOM 的全部未删除明细。
   *
   * <p>查询条件已带 bomId，返回后再过滤一次是防御： 一旦误传或缓存串了数据，宁可少算也不能把别的 BOM 的明细混进来—— 混进来的后果是算出别人的用量，属于会流到车间的错误。
   */
  private List<ErpBomItemEntity> listBomItems(Long bomId) {
    LambdaQueryWrapper<ErpBomItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpBomItemEntity::getBomId, bomId);
    wrapper.eq(ErpBomItemEntity::getIsDeleted, 0);
    wrapper.orderByAsc(ErpBomItemEntity::getLineLevel);
    wrapper.orderByAsc(ErpBomItemEntity::getSortOrder);
    return bomItemMapper.selectList(wrapper).stream()
        .filter(item -> Objects.equals(item.getBomId(), bomId))
        .toList();
  }

  /** 取某个 BOM 的顶层组件明细（parentBomItemId 为空的那些）。 */
  private List<ErpBomItemEntity> listTopLevelItems(Long bomId) {
    return listBomItems(bomId).stream().filter(item -> item.getParentBomItemId() == null).toList();
  }

  /** 预取某 BOM 涉及的全部物料，减少递归中的重复查询。 */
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

  /** 按父行ID分组，父行为空的归到 null 键。 */
  private Map<Long, List<ErpBomItemEntity>> groupByParent(List<ErpBomItemEntity> items) {
    Map<Long, List<ErpBomItemEntity>> grouped = new HashMap<>();
    for (ErpBomItemEntity item : items) {
      grouped.computeIfAbsent(item.getParentBomItemId(), k -> new ArrayList<>()).add(item);
    }
    return grouped;
  }
}
