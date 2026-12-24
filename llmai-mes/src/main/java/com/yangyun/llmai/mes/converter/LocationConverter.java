package com.yangyun.llmai.mes.converter;

import com.yangyun.llmai.common.db.entity.mes.MesLocationEntity;
import com.yangyun.llmai.mes.dto.MasterDataDtos;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.NullValuePropertyMappingStrategy;

/**
 * 库位 DTO↔Entity 转换器。
 *
 * <p>处理上下文字段（tenantId/factoryId）由 Service 层注入，MapStruct 仅负责字段映射。
 */
@Mapper(componentModel = "spring")
public interface LocationConverter {

  /** 创建请求 → 实体。 */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "status", constant = "active")
  @Mapping(target = "isDeleted", constant = "0")
  @Mapping(target = "versionNo", constant = "0")
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  MesLocationEntity toEntity(MasterDataDtos.CreateLocationRequest req);

  /** 更新请求 → 实体（部分更新）。 */
  @org.mapstruct.BeanMapping(
      nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "locationCode", ignore = true)
  @Mapping(target = "status", ignore = true)
  @Mapping(target = "isDeleted", ignore = true)
  @Mapping(target = "versionNo", ignore = true)
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  void updateEntity(
      MasterDataDtos.UpdateLocationRequest req, @MappingTarget MesLocationEntity entity);

  /** 实体 → 响应对象。 */
  MasterDataDtos.LocationResponse toResponse(MesLocationEntity entity);
}
