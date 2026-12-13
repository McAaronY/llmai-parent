package com.yangyun.llmai.erp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.erp.ErpSupplierEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpSupplierMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.erp.context.ErpTenantContext;
import com.yangyun.llmai.erp.dto.ErpSupplierDtos.CreateSupplierRequest;
import com.yangyun.llmai.erp.dto.ErpSupplierDtos.SupplierQuery;
import com.yangyun.llmai.erp.dto.ErpSupplierDtos.SupplierResponse;
import com.yangyun.llmai.erp.dto.ErpSupplierDtos.UpdateSupplierRequest;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ERP 供应商服务。
 *
 * <p>{@link #STATUS_BLOCKED} 是关键状态：拉黑的供应商不能再被采购入库单引用。 这条约束必须在入库时校验，否则拉黑形同虚设。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErpSupplierService {

  /** 合作中。 */
  public static final String STATUS_ACTIVE = "ACTIVE";

  /** 已暂停，可恢复。 */
  public static final String STATUS_INACTIVE = "INACTIVE";

  /** 已拉黑，不能再下单收货。 */
  public static final String STATUS_BLOCKED = "BLOCKED";

  private final ErpSupplierMapper supplierMapper;

  /**
   * 创建供应商。
   *
   * @param req 创建请求
   * @return 新建供应商ID
   */
  @Transactional
  public Long create(CreateSupplierRequest req) {
    requireCodeAvailable(req.getSupplierCode(), null);

    ErpSupplierEntity entity = new ErpSupplierEntity();
    entity.setTenantId(ErpTenantContext.currentTenantId());
    entity.setSupplierCode(req.getSupplierCode());
    entity.setSupplierName(req.getSupplierName());
    entity.setContactPerson(req.getContactPerson());
    entity.setContactPhone(req.getContactPhone());
    entity.setAddress(req.getAddress());
    entity.setTaxNo(req.getTaxNo());
    entity.setStatus(
        req.getStatus() == null || req.getStatus().isBlank() ? STATUS_ACTIVE : req.getStatus());
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    supplierMapper.insert(entity);

    log.info("[ERP 供应商] 创建 id={} code={}", entity.getId(), entity.getSupplierCode());
    return entity.getId();
  }

  /**
   * 更新供应商。
   *
   * <p>编码不允许修改——入库单已引用它，改了会对不上历史单据。
   *
   * @param id 供应商ID
   * @param req 更新请求
   */
  @Transactional
  public void update(Long id, UpdateSupplierRequest req) {
    ErpSupplierEntity entity = requireSupplier(id);
    entity.setSupplierName(req.getSupplierName());
    entity.setContactPerson(req.getContactPerson());
    entity.setContactPhone(req.getContactPhone());
    entity.setAddress(req.getAddress());
    entity.setTaxNo(req.getTaxNo());
    if (req.getStatus() != null && !req.getStatus().isBlank()) {
      entity.setStatus(req.getStatus());
    }
    entity.setRemark(req.getRemark());
    supplierMapper.updateById(entity);

    log.info("[ERP 供应商] 更新 id={}", id);
  }

  /**
   * 删除供应商（逻辑删除）。
   *
   * @param id 供应商ID
   */
  @Transactional
  public void delete(Long id) {
    ErpSupplierEntity entity = requireSupplier(id);
    entity.setIsDeleted(1);
    supplierMapper.updateById(entity);
    log.info("[ERP 供应商] 删除 id={} code={}", id, entity.getSupplierCode());
  }

  /**
   * 分页查询。
   *
   * @param query 查询条件
   * @return 分页结果
   */
  public PageResult<SupplierResponse> page(SupplierQuery query) {
    LambdaQueryWrapper<ErpSupplierEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpSupplierEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpSupplierEntity::getIsDeleted, 0);
    wrapper.eq(
        query.getStatus() != null && !query.getStatus().isBlank(),
        ErpSupplierEntity::getStatus,
        query.getStatus());

    String keyword = query.getKeyword();
    if (keyword != null && !keyword.isBlank()) {
      String trimmed = keyword.trim();
      // 关键字非空才拼 OR，避免生成「WHERE (... AND )」非法 SQL
      wrapper.and(
          kw ->
              kw.like(ErpSupplierEntity::getSupplierCode, trimmed)
                  .or()
                  .like(ErpSupplierEntity::getSupplierName, trimmed));
    }
    wrapper.orderByDesc(ErpSupplierEntity::getId);

    Page<ErpSupplierEntity> result =
        supplierMapper.selectPage(
            new Page<>(
                PageQuery.normalizePage(query.getPage()),
                PageQuery.normalizePageSize(query.getPageSize())),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 查单个供应商。
   *
   * @param id 供应商ID
   * @return 供应商详情
   */
  public SupplierResponse get(Long id) {
    return toResponse(requireSupplier(id));
  }

  /**
   * 查全部可用供应商，供下拉选择。
   *
   * <p>只返回「合作中」的——暂停和拉黑的不该出现在下单选项里。
   *
   * @return 可用供应商列表
   */
  public List<SupplierResponse> listSelectable() {
    LambdaQueryWrapper<ErpSupplierEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpSupplierEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpSupplierEntity::getIsDeleted, 0);
    wrapper.eq(ErpSupplierEntity::getStatus, STATUS_ACTIVE);
    wrapper.orderByAsc(ErpSupplierEntity::getSupplierCode);
    // 直接转换，不逐条回查——那会是 N+1 查询
    return supplierMapper.selectList(wrapper).stream().map(this::toResponse).toList();
  }

  /**
   * 校验供应商可用于收货。
   *
   * <p>采购入库确认前必须调这个方法：拉黑或暂停的供应商不允许继续收货， 否则「拉黑」只是个标记，实际业务照走。
   *
   * @param supplierId 供应商ID
   * @throws BusinessException 供应商不存在、已暂停或已拉黑时抛出
   */
  public void requireReceivable(Long supplierId) {
    ErpSupplierEntity supplier = requireSupplier(supplierId);
    if (STATUS_BLOCKED.equals(supplier.getStatus())) {
      throw BusinessException.badRequest(
          "供应商 %s 已被拉黑，不能继续收货".formatted(supplier.getSupplierName()));
    }
    if (STATUS_INACTIVE.equals(supplier.getStatus())) {
      throw BusinessException.badRequest(
          "供应商 %s 已暂停合作，请先恢复为合作中再收货".formatted(supplier.getSupplierName()));
    }
  }

  /** 编码唯一性校验。 */
  private void requireCodeAvailable(String code, Long excludeId) {
    LambdaQueryWrapper<ErpSupplierEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpSupplierEntity::getTenantId, ErpTenantContext.currentTenantId());
    wrapper.eq(ErpSupplierEntity::getSupplierCode, code);
    wrapper.eq(ErpSupplierEntity::getIsDeleted, 0);
    wrapper.ne(excludeId != null, ErpSupplierEntity::getId, excludeId);
    if (supplierMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("供应商编码 %s 已存在".formatted(code));
    }
  }

  /** 取供应商，不存在或非本租户抛 404。 */
  private ErpSupplierEntity requireSupplier(Long id) {
    ErpSupplierEntity entity = supplierMapper.selectById(id);
    if (entity == null
        || !Objects.equals(entity.getTenantId(), ErpTenantContext.currentTenantId())
        || Objects.equals(entity.getIsDeleted(), 1)) {
      throw BusinessException.notFound("供应商不存在");
    }
    return entity;
  }

  /** 实体转响应。 */
  private SupplierResponse toResponse(ErpSupplierEntity entity) {
    SupplierResponse resp = new SupplierResponse();
    resp.setId(entity.getId());
    resp.setSupplierCode(entity.getSupplierCode());
    resp.setSupplierName(entity.getSupplierName());
    resp.setContactPerson(entity.getContactPerson());
    resp.setContactPhone(entity.getContactPhone());
    resp.setAddress(entity.getAddress());
    resp.setTaxNo(entity.getTaxNo());
    resp.setStatus(entity.getStatus());
    resp.setRemark(entity.getRemark());
    resp.setCreatedAt(entity.getCreatedAt());
    resp.setUpdatedAt(entity.getUpdatedAt());
    resp.setVersionNo(entity.getVersionNo());
    return resp;
  }
}
