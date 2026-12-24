package com.yangyun.llmai.mes.converter;

import com.yangyun.llmai.common.db.entity.mes.MesWorkCardEntity;
import com.yangyun.llmai.mes.dto.WorkCardDtos;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * 流转卡 DTO↔Entity 转换器。
 *
 * <p>处理上下文字段（tenantId/factoryId）由 Service 层注入，MapStruct 仅负责字段映射。
 */
@Mapper(componentModel = "spring")
public interface WorkCardConverter {

  /**
   * 创建请求 → 实体。
   *
   * <p>忽略上下文字段（由 Service 层注入）和固定值字段。
   */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "cardNo", ignore = true) // 由 Service 层生成或验证
  @Mapping(target = "status", constant = "PENDING")
  @Mapping(target = "currentOpSeq", ignore = true)
  @Mapping(target = "workCenterId", ignore = true)
  @Mapping(target = "lastScanAt", ignore = true)
  @Mapping(target = "isDeleted", constant = "0")
  @Mapping(target = "versionNo", constant = "0")
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  MesWorkCardEntity toEntity(WorkCardDtos.CreateCardRequest req);

  /** 实体 → 响应对象。 */
  WorkCardDtos.WorkCardResponse toResponse(MesWorkCardEntity entity);
}
