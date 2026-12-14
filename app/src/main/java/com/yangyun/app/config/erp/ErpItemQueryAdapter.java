package com.yangyun.app.config.erp;

import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.port.ItemQueryPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 物料查询适配器：MES 通过此适配器查 ERP 物料表（数据源头在 ERP）。
 *
 * <p>状态映射：ERP ACTIVE → 生效；INACTIVE/OBSOLETE → 不生效。
 */
@Component
@RequiredArgsConstructor
public class ErpItemQueryAdapter implements ItemQueryPort {

  private final ErpItemMapper erpItemMapper;

  @Override
  public void requireActiveItem(Long itemId) {
    ErpItemEntity item = erpItemMapper.selectById(itemId);
    if (item == null || item.getIsDeleted() != null && item.getIsDeleted() == 1) {
      throw BusinessException.notFound("物料不存在");
    }
    if (!"ACTIVE".equals(item.getStatus())) {
      throw BusinessException.badRequest(
          "物料 %s 已停用（状态 %s），不允许引用".formatted(item.getItemCode(), item.getStatus()));
    }
  }

  @Override
  public String getTraceType(Long itemId) {
    ErpItemEntity item = erpItemMapper.selectById(itemId);
    if (item == null || item.getIsDeleted() != null && item.getIsDeleted() == 1) {
      throw BusinessException.notFound("物料不存在");
    }
    return item.getTraceType();
  }
}
