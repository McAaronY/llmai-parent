package com.yangyun.app.config.erp;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.db.entity.mes.MesItemEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesItemMapper;
import com.yangyun.llmai.erp.port.ItemSyncPort;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 物料同步适配器：把 ERP 物料变更同步到 MES 物料缓存表。
 *
 * <p>upsert 语义：按 item_code 查找，存在则更新，不存在则创建。 状态映射：ERP ACTIVE → MES active，其他 → disabled。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MesItemSyncAdapter implements ItemSyncPort {

  private final MesItemMapper mesItemMapper;

  @Override
  public void syncItem(
      String itemCode,
      String itemName,
      String itemType,
      String spec,
      String unit,
      String traceType,
      Integer shelfLifeDays,
      String defaultVersion,
      BigDecimal standardCost,
      String status,
      String remark) {

    // 状态映射：ERP ACTIVE → MES active，其他 → disabled
    String mesStatus = "ACTIVE".equals(status) ? "active" : "disabled";

    // 按 item_code 查找
    LambdaQueryWrapper<MesItemEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesItemEntity::getItemCode, itemCode);
    MesItemEntity existing = mesItemMapper.selectOne(wrapper);

    if (existing != null) {
      // 更新
      existing.setItemName(itemName);
      existing.setItemType(itemType);
      existing.setSpec(spec);
      existing.setUnit(unit);
      existing.setTraceType(traceType);
      existing.setShelfLifeDays(shelfLifeDays != null ? shelfLifeDays : 0);
      existing.setDefaultVersion(defaultVersion);
      existing.setStandardCost(standardCost != null ? standardCost : BigDecimal.ZERO);
      existing.setStatus(mesStatus);
      existing.setRemark(remark);
      mesItemMapper.updateById(existing);
      log.info("[物料同步] 更新 MES 物料 id={} code={}", existing.getId(), itemCode);
    } else {
      // 创建
      MesItemEntity entity = new MesItemEntity();
      entity.setFactoryId(1L); // 单工厂上下文，固定 1
      entity.setTenantId(1L);
      entity.setItemCode(itemCode);
      entity.setItemName(itemName);
      entity.setItemType(itemType);
      entity.setSpec(spec);
      entity.setUnit(unit);
      entity.setTraceType(traceType);
      entity.setShelfLifeDays(shelfLifeDays != null ? shelfLifeDays : 0);
      entity.setDefaultVersion(defaultVersion);
      entity.setStandardCost(standardCost != null ? standardCost : BigDecimal.ZERO);
      entity.setStatus(mesStatus);
      entity.setRemark(remark);
      entity.setIsDeleted(0);
      entity.setVersionNo(0);
      mesItemMapper.insert(entity);
      log.info("[物料同步] 创建 MES 物料 id={} code={}", entity.getId(), itemCode);
    }
  }
}
