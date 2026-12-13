package com.yangyun.llmai.erp.service;

import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.erp.dto.MaterialRequirementDtos.Requirement;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * BOM 展开的纯计算部分。
 *
 * <p>从 {@link ErpBomExplosionService} 中拆出来的原因： 递归展开里有三处必须防住的缺陷（循环引用、层级过深、同料累加）， 这些缺陷是纯逻辑问题，用 Map
 * 喂数据就能测； 若和数据库查询混在一起，测试只能靠 mock 查询， 而 mock 查询本身极易出错且测不到真实逻辑。
 *
 * <p>本类不碰数据库、不抛业务异常（除了配置错误），只做算术。
 */
final class BomTreeExpander {

  /** 最大展开层级，超过说明 BOM 配置有问题。 */
  static final int MAX_LEVEL = 10;

  private BomTreeExpander() {}

  /**
   * 一层组件：明细行 + 组件物料信息 + 它下面的子组件。
   *
   * <p>子组件直接内嵌在树里，递归时不需要再回调查询—— 调用方（ErpBomExplosionService）负责一次性把树组装好。
   * 这样拆是因为「查库」与「算数」分离后，本类可以脱离数据库测试。
   */
  record Node(
      long bomItemId,
      Long componentItemId,
      BigDecimal qtyPer,
      BigDecimal lossRate,
      boolean semiFinished,
      List<Node> children) {}

  /**
   * 展开用料。
   *
   * @param roots 产品 BOM 的顶层组件（子组件已内嵌）
   * @param quantity 生产数量
   * @param itemLoader 按物料ID取物料
   * @return 需求清单（同料已累加）
   * @throws IllegalArgumentException 循环引用或层级过深
   */
  static Map<Long, Requirement> expand(
      List<Node> roots, BigDecimal quantity, Function<Long, ErpItemEntity> itemLoader) {

    // LinkedHashMap 保留 BOM 中的顺序，让需求清单与产品结构一致
    Map<Long, Requirement> accumulated = new LinkedHashMap<>();
    // 正在展开的产品路径，用于环检测
    List<Long> expanding = new ArrayList<>();
    expanding.add(-1L);

    for (Node root : roots) {
      walk(root, quantity, 1, itemLoader, expanding, accumulated);
    }
    return accumulated;
  }

  /** 递归下钻一行。 */
  private static void walk(
      Node node,
      BigDecimal parentQty,
      int level,
      Function<Long, ErpItemEntity> itemLoader,
      List<Long> expanding,
      Map<Long, Requirement> accumulated) {

    if (level > MAX_LEVEL) {
      throw new IllegalArgumentException("BOM 层级超过 " + MAX_LEVEL + " 层，请检查是否存在自引用或过深嵌套");
    }

    /*
      环检测必须在每个节点都做，不能只在「继续展开半成品」时做。

      原因：环的典型形态是「半成品的下层又引用了上层产品」。
      若只在展开半成品前检测，那个引用行本身是外购件时会直接 return，
      绕过检测——于是 A→B→A 这样的环漏过去，
      真实后果是把上层产品的用量当成底层原料的需求，算出完全错误的用料。
    */
    if (expanding.contains(node.componentItemId())) {
      ErpItemEntity referenced = itemLoader.apply(node.componentItemId());
      throw new IllegalArgumentException("BOM 存在循环引用：" + referenced.getItemCode() + " 直接或间接用到了自己");
    }

    ErpItemEntity component = itemLoader.apply(node.componentItemId());
    BigDecimal effectiveQty = withLoss(node.qtyPer(), node.lossRate());
    BigDecimal totalQty = effectiveQty.multiply(parentQty);

    accumulate(accumulated, component, node, totalQty, level);

    if (!node.semiFinished()) {
      return;
    }
    expanding.add(node.componentItemId());
    try {
      for (Node child : node.children()) {
        walk(child, totalQty, level + 1, itemLoader, expanding, accumulated);
      }
    } finally {
      // 兄弟节点各自独立，离开本分支必须移出路径，否则会被误判为环
      expanding.remove(expanding.size() - 1);
    }
  }

  /** 累加同料需求。 */
  private static void accumulate(
      Map<Long, Requirement> accumulated,
      ErpItemEntity component,
      Node node,
      BigDecimal totalQty,
      int level) {

    Requirement existing = accumulated.get(node.componentItemId());
    if (existing != null) {
      existing.setAccumulatedQty(existing.getAccumulatedQty().add(totalQty));
      return;
    }
    Requirement requirement = new Requirement();
    requirement.setItemId(node.componentItemId());
    requirement.setItemCode(component.getItemCode());
    requirement.setItemName(component.getItemName());
    requirement.setUnit(component.getUnit());
    requirement.setRequirementType(
        node.semiFinished()
            ? com.yangyun.llmai.erp.dto.MaterialRequirementDtos.TYPE_SEMI_FINISHED
            : com.yangyun.llmai.erp.dto.MaterialRequirementDtos.TYPE_PURCHASED);
    requirement.setQtyPer(node.qtyPer());
    requirement.setQtyPerWithLoss(withLoss(node.qtyPer(), node.lossRate()));
    requirement.setTotalQty(totalQty);
    requirement.setAccumulatedQty(totalQty);
    requirement.setLineLevel(level);
    requirement.setBomItemId(node.bomItemId());
    accumulated.put(node.componentItemId(), requirement);
  }

  /** 含损耗的单件用量，损耗率异常时按 0 处理。 */
  private static BigDecimal withLoss(BigDecimal qtyPer, BigDecimal lossRate) {
    if (qtyPer == null) {
      throw new IllegalArgumentException("BOM 明细缺少单件用量");
    }
    if (lossRate == null || lossRate.signum() <= 0 || lossRate.compareTo(BigDecimal.ONE) > 0) {
      return qtyPer;
    }
    return qtyPer.multiply(BigDecimal.ONE.add(lossRate));
  }
}
