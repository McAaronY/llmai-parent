package com.yangyun.llmai.mes.converter;

import com.yangyun.llmai.common.db.entity.mes.MesStockEntity;
import com.yangyun.llmai.common.db.entity.mes.MesStockTransactionEntity;
import com.yangyun.llmai.mes.dto.StockDtos;
import java.math.BigDecimal;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * 库存 DTO↔Entity 转换器。
 *
 * <p>处理上下文字段（tenantId/factoryId）由 Service 层注入，MapStruct 仅负责字段映射。
 */
@Mapper(componentModel = "spring")
public interface StockConverter {

  /** 入库请求 → 实体。 */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "stockStatus", constant = "NORMAL")
  @Mapping(target = "qtyOnHand", source = "qty")
  @Mapping(target = "qtyAllocated", constant = "0")
  @Mapping(target = "isDeleted", constant = "0")
  @Mapping(target = "versionNo", constant = "0")
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  MesStockEntity toEntity(StockDtos.InboundRequest req);

  /** 实体 → 响应对象（含可用量计算）。 */
  @Mapping(
      target = "qtyAvailable",
      expression = "java(entity.getQtyOnHand().subtract(nvl(entity.getQtyAllocated())))")
  StockDtos.StockResponse toResponse(MesStockEntity entity);

  /** 流水实体 → 响应对象。 */
  StockDtos.StockTransactionResponse toTransResponse(MesStockTransactionEntity entity);

  /** 空值安全的 BigDecimal 处理。 */
  default BigDecimal nvl(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }
}
