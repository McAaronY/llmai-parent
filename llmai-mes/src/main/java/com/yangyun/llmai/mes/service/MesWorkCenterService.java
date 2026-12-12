package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesWorkCenterEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesWorkCenterMapper;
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
 * 工作中心（工位）服务。
 *
 * <p>依据设计文档 §5.1，机器人不进「人员」表，而是工作中心上的一种执行资源； 工作中心是派工、OEE 与产能归集的共同口径。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesWorkCenterService {

  /** 启用状态。 */
  private static final String STATUS_ACTIVE = "active";

  /** 停用状态。 */
  private static final String STATUS_DISABLED = "disabled";

  private final MesWorkCenterMapper workCenterMapper;

  /**
   * 创建工作中心。
   *
   * @param req 创建请求
   * @return 新建工作中心ID
   */
  @Transactional
  public Long create(MasterDataDtos.CreateWorkCenterRequest req) {
    requireCodeAvailable(req.getCenterCode(), null);
    MesWorkCenterEntity entity = new MesWorkCenterEntity();
    entity.setTenantId(MesFactoryContext.currentTenantId());
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setWorkshopId(req.getWorkshopId());
    entity.setCenterCode(req.getCenterCode());
    entity.setCenterName(req.getCenterName());
    entity.setCenterType(req.getCenterType());
    entity.setCapacityPerHour(req.getCapacityPerHour());
    entity.setStatus(STATUS_ACTIVE);
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    workCenterMapper.insert(entity);
    log.info("[MES 工作中心] 创建 id={} code={}", entity.getId(), entity.getCenterCode());
    return entity.getId();
  }

  /**
   * 更新工作中心。
   *
   * @param id 工作中心ID
   * @param req 更新请求
   */
  @Transactional
  public void update(Long id, MasterDataDtos.UpdateWorkCenterRequest req) {
    MesWorkCenterEntity entity = requireWorkCenter(id);
    if (req.getWorkshopId() != null) {
      entity.setWorkshopId(req.getWorkshopId());
    }
    if (req.getCenterName() != null) {
      entity.setCenterName(req.getCenterName());
    }
    if (req.getCenterType() != null) {
      entity.setCenterType(req.getCenterType());
    }
    if (req.getCapacityPerHour() != null) {
      entity.setCapacityPerHour(req.getCapacityPerHour());
    }
    if (req.getStatus() != null) {
      requireStatus(req.getStatus());
      entity.setStatus(req.getStatus());
    }
    if (req.getRemark() != null) {
      entity.setRemark(req.getRemark());
    }
    entity.setUpdatedAt(new Date());
    workCenterMapper.updateById(entity);
    log.info("[MES 工作中心] 更新 id={}", id);
  }

  /**
   * 查详情。
   *
   * @param id 工作中心ID
   * @return 响应
   */
  public MasterDataDtos.WorkCenterResponse getDetail(Long id) {
    return toResponse(requireWorkCenter(id));
  }

  /**
   * 分页查询。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param centerType 类型过滤，可为空
   * @param keyword 编码或名称模糊搜索，可为空
   * @return 分页结果
   */
  public PageResult<MasterDataDtos.WorkCenterResponse> list(
      int page, int pageSize, String centerType, String keyword) {
    LambdaQueryWrapper<MesWorkCenterEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesWorkCenterEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(
        centerType != null && !centerType.isBlank(),
        MesWorkCenterEntity::getCenterType,
        centerType);
    // 用带 condition 的 and 重载：keyword 为空时整段括号都不拼，
    // 否则会生成 `AND ()` 让 MySQL 报语法错误（列表接口不带关键词搜索时必现）。
    wrapper.and(
        keyword != null && !keyword.isBlank(),
        kw ->
            kw.like(MesWorkCenterEntity::getCenterCode, keyword)
                .or()
                .like(MesWorkCenterEntity::getCenterName, keyword));
    wrapper.orderByDesc(MesWorkCenterEntity::getId);
    Page<MesWorkCenterEntity> result =
        workCenterMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 查全部启用工作中心，供派工下拉选择。
   *
   * @return 工作中心列表
   */
  public List<MesWorkCenterEntity> listActive() {
    LambdaQueryWrapper<MesWorkCenterEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesWorkCenterEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesWorkCenterEntity::getStatus, STATUS_ACTIVE);
    wrapper.orderByAsc(MesWorkCenterEntity::getCenterCode);
    return workCenterMapper.selectList(wrapper);
  }

  /**
   * 校验工作中心存在且启用。
   *
   * @param id 工作中心ID
   * @return 工作中心实体
   */
  public MesWorkCenterEntity requireActiveWorkCenter(Long id) {
    MesWorkCenterEntity entity = requireWorkCenter(id);
    if (!STATUS_ACTIVE.equals(entity.getStatus())) {
      throw BusinessException.badRequest("工作中心 %s 已停用，不能派工".formatted(entity.getCenterCode()));
    }
    return entity;
  }

  /** 状态取值校验。 */
  private void requireStatus(String status) {
    if (!STATUS_ACTIVE.equals(status) && !STATUS_DISABLED.equals(status)) {
      throw BusinessException.badRequest("状态不合法，仅支持 active/disabled");
    }
  }

  /** 校验编码在本工厂内唯一。 */
  private void requireCodeAvailable(String centerCode, Long excludeId) {
    LambdaQueryWrapper<MesWorkCenterEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesWorkCenterEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesWorkCenterEntity::getCenterCode, centerCode);
    wrapper.ne(excludeId != null, MesWorkCenterEntity::getId, excludeId);
    if (workCenterMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("工作中心编码 %s 已存在".formatted(centerCode));
    }
  }

  /** 取工作中心，不存在或跨工厂抛 404。 */
  private MesWorkCenterEntity requireWorkCenter(Long id) {
    MesWorkCenterEntity entity = workCenterMapper.selectById(id);
    if (entity == null
        || !Objects.equals(entity.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("工作中心不存在");
    }
    return entity;
  }

  /** 实体转响应。 */
  private MasterDataDtos.WorkCenterResponse toResponse(MesWorkCenterEntity e) {
    MasterDataDtos.WorkCenterResponse resp = new MasterDataDtos.WorkCenterResponse();
    resp.setId(e.getId());
    resp.setWorkshopId(e.getWorkshopId());
    resp.setCenterCode(e.getCenterCode());
    resp.setCenterName(e.getCenterName());
    resp.setCenterType(e.getCenterType());
    resp.setCapacityPerHour(e.getCapacityPerHour());
    resp.setStatus(e.getStatus());
    resp.setRemark(e.getRemark());
    resp.setCreatedAt(e.getCreatedAt());
    resp.setUpdatedAt(e.getUpdatedAt());
    return resp;
  }
}
