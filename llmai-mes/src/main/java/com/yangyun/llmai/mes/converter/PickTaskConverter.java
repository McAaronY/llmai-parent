package com.yangyun.llmai.mes.converter;

import com.yangyun.llmai.common.db.entity.mes.MesPickTaskEntity;
import com.yangyun.llmai.mes.dto.PickTaskDtos;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * 领料任务 DTO↔Entity 转换器。
 *
 * <p>处理上下文字段（tenantId/factoryId）由 Service 层注入，MapStruct 仅负责字段映射。
 */
@Mapper(componentModel = "spring")
public interface PickTaskConverter {

  /** 创建请求 → 实体。 */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "status", constant = "PENDING")
  @Mapping(target = "pickedQty", constant = "0")
  @Mapping(target = "isDeleted", constant = "0")
  @Mapping(target = "versionNo", constant = "0")
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  @Mapping(target = "checkedAt", ignore = true)
  MesPickTaskEntity toEntity(PickTaskDtos.CreatePickTaskRequest req);

  /** 实体 → 响应对象。 */
  PickTaskDtos.PickTaskResponse toResponse(MesPickTaskEntity entity);
}
