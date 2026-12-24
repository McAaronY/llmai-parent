package com.yangyun.llmai.mes.converter;

import com.yangyun.llmai.common.db.entity.mes.MesOperationReportEntity;
import com.yangyun.llmai.mes.dto.OperationReportDtos;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * 报工记录 DTO↔Entity 转换器。
 *
 * <p>处理上下文字段（tenantId/factoryId）由 Service 层注入，MapStruct 仅负责字段映射。
 */
@Mapper(componentModel = "spring")
public interface OperationReportConverter {

  /** 创建请求 → 实体。 */
  @Mapping(target = "id", ignore = true)
  @Mapping(target = "tenantId", ignore = true)
  @Mapping(target = "factoryId", ignore = true)
  @Mapping(target = "reportNo", ignore = true) // 由 Service 层生成
  @Mapping(target = "status", constant = "REPORTED")
  @Mapping(target = "isDeleted", constant = "0")
  @Mapping(target = "versionNo", constant = "0")
  @Mapping(target = "createdAt", ignore = true)
  @Mapping(target = "updatedAt", ignore = true)
  MesOperationReportEntity toEntity(OperationReportDtos.CreateReportRequest req);

  /** 实体 → 响应对象。 */
  OperationReportDtos.ReportResponse toResponse(MesOperationReportEntity entity);
}
