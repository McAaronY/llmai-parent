package com.yangyun.llmai.mes.service;

import com.yangyun.llmai.common.db.entity.mes.MesProductionOrderEntity;
import com.yangyun.llmai.mes.dto.ShortageDtos;
import com.yangyun.llmai.mes.port.MaterialRequirementPort;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 缺料看板服务：按 BOM 展开用料需求，对比库存算出缺口。
 *
 * <p><b>为什么不叫「齐套校验」</b>：齐套意味着「不齐不许投产」，而现实车间是缺什么补什么， 料不全也常先干能干的活。本服务只回答「缺什么、缺多少」，不参与任何投产放行判定。
 *
 * <p><b>需求量从哪来</b>：BOM 本身就知道一个产品要什么料、各多少，所以需求量必须由 {@link MaterialRequirementPort}
 * 展开得到，不再由人手工填写。手填需求量的旧做法会让缺料判断失真（没登记需求就判定为齐套）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesShortageService {

  private final MesProductionOrderService orderService;
  private final MesStockService stockService;
  private final MaterialRequirementPort materialRequirementPort;

  /**
   * 计算某工单的缺料情况。
   *
   * @param orderId 工单ID
   * @return 逐项供需对比；产品未配 BOM 时返回空列表并附说明
   */
  public ShortageDtos.ShortageResponse calculate(Long orderId) {
    MesProductionOrderEntity order = orderService.requireOrder(orderId);

    ShortageDtos.ShortageResponse resp = new ShortageDtos.ShortageResponse();
    resp.setOrderId(order.getId());
    resp.setOrderNo(order.getOrderNo());
    resp.setProductId(order.getItemId());
    resp.setPlanQty(order.getPlanQty());
    resp.setBomVersion(order.getBomVersion());
    resp.setCalculatedAt(new Date());

    if (!materialRequirementPort.hasActiveBom(order.getItemId())) {
      // 没 BOM 是业务空态：不能报错，否则用户每看一个未配 BOM 的工单就被弹错
      resp.setEmptyReason("该产品尚未在 ERP 配置生效的 BOM，无法按 BOM 计算用料");
      log.info("[MES 缺料] 工单={} 产品={} 无生效 BOM，跳过计算", orderId, order.getItemId());
      return resp;
    }

    List<MaterialRequirementPort.Requirement> requirements =
        materialRequirementPort.explode(order.getItemId(), order.getPlanQty());

    List<ShortageDtos.ShortageItem> items = new ArrayList<>();
    for (MaterialRequirementPort.Requirement req : requirements) {
      // 半成品由子工单生产，不是领料对象，但仍列出来让人知道这层缺不缺
      ShortageDtos.ShortageItem item = toShortageItem(req);
      items.add(item);
    }

    // 缺料排在前面：车间最关心的是「哪些不够」
    items.sort(
        Comparator.comparing(ShortageDtos.ShortageItem::isSufficient)
            .thenComparing(
                ShortageDtos.ShortageItem::getItemCode,
                Comparator.nullsLast(Comparator.naturalOrder())));

    long shortageCount = items.stream().filter(i -> !i.isSufficient()).count();
    resp.setItems(items);
    resp.setShortageCount((int) shortageCount);
    resp.setHasShortage(shortageCount > 0);
    if (items.isEmpty()) {
      resp.setEmptyReason("BOM 展开后没有任何用料需求，请检查 ERP 中该产品的 BOM 明细是否为空");
    }

    log.info(
        "[MES 缺料] 工单={} 产品={} 需求项={} 缺料项={}",
        orderId,
        order.getItemId(),
        items.size(),
        shortageCount);
    return resp;
  }

  /**
   * 组装单条供需对比。
   *
   * @param req BOM 展开出的需求
   * @return 带库存与缺口的结果
   */
  private ShortageDtos.ShortageItem toShortageItem(MaterialRequirementPort.Requirement req) {
    BigDecimal required = nvl(req.totalQty());
    BigDecimal stock = nvl(stockService.sumAvailableByItem(req.itemId()));
    BigDecimal gap = required.subtract(stock);
    // 库存充足时缺口归零，不显示负数，避免读成「多出来的料」
    boolean sufficient = gap.compareTo(BigDecimal.ZERO) <= 0;

    ShortageDtos.ShortageItem item = new ShortageDtos.ShortageItem();
    item.setItemId(req.itemId());
    item.setItemCode(req.itemCode());
    item.setItemName(req.itemName());
    item.setUnit(req.unit());
    item.setRequirementType(req.requirementType());
    item.setRequiredQty(required);
    item.setStockQty(stock);
    item.setGapQty(sufficient ? BigDecimal.ZERO : gap);
    item.setSufficient(sufficient);
    return item;
  }

  private static BigDecimal nvl(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }
}
