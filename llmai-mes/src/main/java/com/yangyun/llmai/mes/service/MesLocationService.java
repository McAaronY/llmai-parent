package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesLocationEntity;
import com.yangyun.llmai.common.db.entity.mes.MesStockEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesLocationMapper;
import com.yangyun.llmai.common.db.mapper.mes.MesStockMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.MasterDataDtos;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 线边库位服务。
 *
 * <p>依据设计文档 §4.2，MES 只关心「工位旁边有什么」，不做成品仓与财务库存。 库位停用前必须确认上面没有剩余库存，否则会出现「账上有料但取不到」的黑洞。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesLocationService {

  /** 启用状态。 */
  private static final String STATUS_ACTIVE = "active";

  /** 停用状态。 */
  private static final String STATUS_DISABLED = "disabled";

  /** 库位类型：线边库。 */
  private static final String TYPE_LINE_SIDE = "LINE_SIDE";

  private final MesLocationMapper locationMapper;
  private final MesStockMapper stockMapper;

  /**
   * 创建库位。
   *
   * @param req 创建请求
   * @return 新建库位ID
   */
  @Transactional
  public Long create(MasterDataDtos.CreateLocationRequest req) {
    requireCodeAvailable(req.getLocationCode(), null);
    if (TYPE_LINE_SIDE.equals(req.getLocationType()) && req.getWorkCenterId() == null) {
      throw BusinessException.badRequest("线边库位必须绑定工作中心");
    }
    MesLocationEntity entity = new MesLocationEntity();
    entity.setTenantId(MesFactoryContext.currentTenantId());
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setLocationCode(req.getLocationCode());
    entity.setLocationName(req.getLocationName());
    entity.setWorkCenterId(req.getWorkCenterId());
    entity.setLocationType(req.getLocationType());
    entity.setMaxCapacity(req.getMaxCapacity());
    entity.setStatus(STATUS_ACTIVE);
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    locationMapper.insert(entity);
    log.info("[MES 库位] 创建库位 id={} code={}", entity.getId(), entity.getLocationCode());
    return entity.getId();
  }

  /**
   * 更新库位。
   *
   * @param id 库位ID
   * @param req 更新请求
   */
  @Transactional
  public void update(Long id, MasterDataDtos.UpdateLocationRequest req) {
    MesLocationEntity entity = requireLocation(id);
    if (req.getLocationName() != null) {
      entity.setLocationName(req.getLocationName());
    }
    if (req.getWorkCenterId() != null) {
      entity.setWorkCenterId(req.getWorkCenterId());
    }
    if (req.getLocationType() != null) {
      entity.setLocationType(req.getLocationType());
    }
    if (req.getMaxCapacity() != null) {
      entity.setMaxCapacity(req.getMaxCapacity());
    }
    if (req.getStatus() != null && !req.getStatus().equals(entity.getStatus())) {
      if (STATUS_DISABLED.equals(req.getStatus())) {
        requireStockEmpty(id, entity.getLocationCode());
      }
      entity.setStatus(req.getStatus());
    }
    if (req.getRemark() != null) {
      entity.setRemark(req.getRemark());
    }
    entity.setUpdatedAt(new Date());
    locationMapper.updateById(entity);
    log.info("[MES 库位] 更新库位 id={}", id);
  }

  /**
   * 查库位详情。
   *
   * @param id 库位ID
   * @return 库位响应
   */
  public MasterDataDtos.LocationResponse getDetail(Long id) {
    return toResponse(requireLocation(id));
  }

  /**
   * 分页查询库位。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param locationType 类型过滤，可为空
   * @param workCenterId 工作中心过滤，可为空
   * @param keyword 编码或名称模糊搜索，可为空
   * @return 分页结果
   */
  public PageResult<MasterDataDtos.LocationResponse> list(
      int page, int pageSize, String locationType, Long workCenterId, String keyword) {
    LambdaQueryWrapper<MesLocationEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesLocationEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(
        locationType != null && !locationType.isBlank(),
        MesLocationEntity::getLocationType,
        locationType);
    wrapper.eq(workCenterId != null, MesLocationEntity::getWorkCenterId, workCenterId);
    // 用带 condition 的 and 重载：keyword 为空时整段括号都不拼，
    // 否则会生成 `AND ()` 让 MySQL 报语法错误（列表接口不带关键词搜索时必现）。
    wrapper.and(
        keyword != null && !keyword.isBlank(),
        kw ->
            kw.like(MesLocationEntity::getLocationCode, keyword)
                .or()
                .like(MesLocationEntity::getLocationName, keyword));
    wrapper.orderByDesc(MesLocationEntity::getId);
    Page<MesLocationEntity> result =
        locationMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 查全部启用库位，供下拉选择。
   *
   * @return 库位列表
   */
  public List<MesLocationEntity> listActive() {
    LambdaQueryWrapper<MesLocationEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesLocationEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesLocationEntity::getStatus, STATUS_ACTIVE);
    wrapper.orderByAsc(MesLocationEntity::getLocationCode);
    return locationMapper.selectList(wrapper);
  }

  /**
   * 校验库位存在且启用。
   *
   * @param id 库位ID
   * @return 库位实体
   */
  public MesLocationEntity requireActiveLocation(Long id) {
    MesLocationEntity entity = requireLocation(id);
    if (!STATUS_ACTIVE.equals(entity.getStatus())) {
      throw BusinessException.badRequest("库位 %s 已停用，不能存放物料".formatted(entity.getLocationCode()));
    }
    return entity;
  }

  /** 停用库位前校验其上无剩余库存。 */
  private void requireStockEmpty(Long locationId, String locationCode) {
    LambdaQueryWrapper<MesStockEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesStockEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesStockEntity::getLocationId, locationId);
    long count = stockMapper.selectCount(wrapper);
    if (count > 0) {
      throw BusinessException.badRequest(
          "库位 %s 上仍有 %s 条库存记录，需先清空再停用".formatted(locationCode, count));
    }
  }

  /** 校验库位编码在本工厂内唯一。 */
  private void requireCodeAvailable(String locationCode, Long excludeId) {
    LambdaQueryWrapper<MesLocationEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesLocationEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesLocationEntity::getLocationCode, locationCode);
    wrapper.ne(excludeId != null, MesLocationEntity::getId, excludeId);
    if (locationMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("库位编码 %s 已存在".formatted(locationCode));
    }
  }

  /** 取库位，不存在或跨工厂抛 404。 */
  private MesLocationEntity requireLocation(Long id) {
    MesLocationEntity entity = locationMapper.selectById(id);
    if (entity == null
        || !Objects.equals(entity.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("库位不存在");
    }
    return entity;
  }

  /** 实体转响应。 */
  private MasterDataDtos.LocationResponse toResponse(MesLocationEntity e) {
    MasterDataDtos.LocationResponse resp = new MasterDataDtos.LocationResponse();
    resp.setId(e.getId());
    resp.setLocationCode(e.getLocationCode());
    resp.setLocationName(e.getLocationName());
    resp.setWorkCenterId(e.getWorkCenterId());
    resp.setLocationType(e.getLocationType());
    resp.setMaxCapacity(e.getMaxCapacity());
    resp.setStatus(e.getStatus());
    resp.setRemark(e.getRemark());
    resp.setCreatedAt(e.getCreatedAt());
    resp.setUpdatedAt(e.getUpdatedAt());
    return resp;
  }
}
