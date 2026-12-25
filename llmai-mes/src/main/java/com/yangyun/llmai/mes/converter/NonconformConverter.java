package com.yangyun.llmai.mes.converter;

import com.yangyun.llmai.common.db.entity.mes.MesNonconformEntity;
import com.yangyun.llmai.mes.dto.NonconformDtos;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * 不良记录 DTO↔Entity 转换器。
 *
 * <p>处理上下文字段（tenantId/factoryId）由 Service 层注入，MapStruct 仅负责字段映射。
 */
@Mapper(componentModel = "spring")
public interface NonconformConverter {

  /** 创建请求 → 实体。 */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "status", constant = "OPEN")
  @Mapping(target = "disposition", ignore = true)
  @Mapping(target = "isDeleted", constant = "0")
  @Mapping(target = "versionNo", constant = "0")
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  MesNonconformEntity toEntity(NonconformDtos.CreateNonconformRequest req);

  /** 实体 → 响应对象。 */
  NonconformDtos.NonconformResponse toResponse(MesNonconformEntity entity);

  /**
   * 处置请求 → 实体（部分更新）。
   *
   * <p>覆盖 disposition 与 processInstanceId（处置时必填），remark 仅当非空时覆盖。 状态与更新时间由 Service 层在校验后设置。
   */
  @org.mapstruct.BeanMapping(
      nullValuePropertyMappingStrategy = org.mapstruct.NullValuePropertyMappingStrategy.IGNORE)
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "reportId", ignore = true)
  @Mapping(target = "orderId", ignore = true)
  @Mapping(target = "workCardId", ignore = true)
  @Mapping(target = "itemId", ignore = true)
  @Mapping(target = "batchNo", ignore = true)
  @Mapping(target = "sn", ignore = true)
  @Mapping(target = "defectCode", ignore = true)
  @Mapping(target = "defectDesc", ignore = true)
  @Mapping(target = "qty", ignore = true)
  @Mapping(target = "status", ignore = true)
  @Mapping(target = "isDeleted", ignore = true)
  @Mapping(target = "versionNo", ignore = true)
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  void updateDisposition(
      NonconformDtos.DispositionRequest req,
      @org.mapstruct.MappingTarget MesNonconformEntity entity);
}
