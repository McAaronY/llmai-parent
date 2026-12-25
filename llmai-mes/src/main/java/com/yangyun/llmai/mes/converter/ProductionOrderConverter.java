package com.yangyun.llmai.mes.converter;

import com.yangyun.llmai.common.db.entity.mes.MesOperationPlanEntity;
import com.yangyun.llmai.common.db.entity.mes.MesProductionOrderEntity;
import com.yangyun.llmai.mes.dto.ProductionOrderDtos;
import java.math.BigDecimal;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

/**
 * 生产工单与工序计划 DTO↔Entity 转换器。
 *
 * <p>处理上下文字段（tenantId/factoryId）由 Service 层注入，MapStruct 仅负责字段映射。
 */
@Mapper(
    componentModel = "spring",
    imports = {BigDecimal.class})
public interface ProductionOrderConverter {

  /**
   * 创建请求 → 工单实体。
   *
   * <p>忽略上下文字段（由 Service 层注入）和固定值字段。
   */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "status", constant = "DRAFT")
  @Mapping(target = "isDeleted", constant = "0")
  @Mapping(target = "versionNo", constant = "0")
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  @Mapping(target = "actualStartTime", ignore = true)
  @Mapping(target = "actualEndTime", ignore = true)
  @Mapping(target = "processInstanceId", ignore = true)
  MesProductionOrderEntity toEntity(ProductionOrderDtos.CreateOrderRequest req);

  /**
   * 更新请求 → 工单实体（部分更新）。
   *
   * <p>忽略 null 值字段，保留原值。
   */
  @org.mapstruct.BeanMapping(
      nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "orderNo", ignore = true)
  @Mapping(target = "itemId", ignore = true)
  @Mapping(target = "status", ignore = true)
  @Mapping(target = "isDeleted", ignore = true)
  @Mapping(target = "versionNo", ignore = true)
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  @Mapping(target = "actualStartTime", ignore = true)
  @Mapping(target = "actualEndTime", ignore = true)
  @Mapping(target = "processInstanceId", ignore = true)
  void updateEntity(
      ProductionOrderDtos.UpdateOrderRequest req, @MappingTarget MesProductionOrderEntity entity);

  /**
   * 工序请求 → 工序实体。
   *
   * <p>上下文字段由 Service 层注入，orderId 由 Service 层设置。
   */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "orderId", ignore = true)
  @Mapping(
      target = "execMode",
      expression = "java(req.getExecMode() == null ? \"MANUAL\" : req.getExecMode())")
  @Mapping(target = "qtyOk", expression = "java(BigDecimal.ZERO)")
  @Mapping(target = "qtyNg", expression = "java(BigDecimal.ZERO)")
  @Mapping(target = "qtyRework", expression = "java(BigDecimal.ZERO)")
  @Mapping(target = "status", constant = "PENDING_DISPATCH")
  @Mapping(target = "isDeleted", constant = "0")
  @Mapping(target = "versionNo", constant = "0")
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  MesOperationPlanEntity toOperationEntity(ProductionOrderDtos.OperationRequest req);

  /** 工单实体 → 详情响应（不含工序清单）。 */
  @Mapping(target = "operations", ignore = true)
  ProductionOrderDtos.OrderResponse toOrderResponse(MesProductionOrderEntity entity);

  /** 工单实体 → 列表项响应。 */
  ProductionOrderDtos.OrderListItemResponse toListItemResponse(MesProductionOrderEntity entity);

  /** 工序实体 → 工序响应。 */
  ProductionOrderDtos.OperationResponse toOperationResponse(MesOperationPlanEntity entity);

  /**
   * 派工请求 → 工序实体（部分更新）。
   *
   * <p>仅覆盖非空字段（workCenterId、workGroupId、execMode、remark），保留原值。 状态与更新时间由 Service 层在状态机校验后设置。
   */
  @org.mapstruct.BeanMapping(
      nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "orderId", ignore = true)
  @Mapping(target = "opSeq", ignore = true)
  @Mapping(target = "opName", ignore = true)
  @Mapping(target = "routingOperationId", ignore = true)
  @Mapping(target = "planQty", ignore = true)
  @Mapping(target = "planStartTime", ignore = true)
  @Mapping(target = "planEndTime", ignore = true)
  @Mapping(target = "qtyOk", ignore = true)
  @Mapping(target = "qtyNg", ignore = true)
  @Mapping(target = "qtyRework", ignore = true)
  @Mapping(target = "status", ignore = true)
  @Mapping(target = "isDeleted", ignore = true)
  @Mapping(target = "versionNo", ignore = true)
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  @Mapping(
      target = "execMode",
      expression = "java(req.getExecMode() == null ? \"MANUAL\" : req.getExecMode())")
  void updateDispatch(
      ProductionOrderDtos.DispatchRequest req, @MappingTarget MesOperationPlanEntity plan);

  /**
   * 状态流转请求 → 工单实体（部分更新）。
   *
   * <p>仅覆盖非空字段（remark、robotProgramVersion、processInstanceId），保留原值。 状态与更新时间由 Service
   * 层在状态机校验后设置；versionNo 仅用于乐观并发校验，不回写。
   */
  @org.mapstruct.BeanMapping(
      nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "orderNo", ignore = true)
  @Mapping(target = "itemId", ignore = true)
  @Mapping(target = "status", ignore = true)
  @Mapping(target = "isDeleted", ignore = true)
  @Mapping(target = "versionNo", ignore = true)
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  @Mapping(target = "actualStartTime", ignore = true)
  @Mapping(target = "actualEndTime", ignore = true)
  void updateTransition(
      ProductionOrderDtos.TransitionRequest req, @MappingTarget MesProductionOrderEntity order);
}
