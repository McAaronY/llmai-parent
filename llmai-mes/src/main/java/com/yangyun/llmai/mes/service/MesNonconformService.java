package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesNonconformEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesNonconformMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.NonconformDtos;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 不良明细服务：登记不良、处置流转、按不良代码统计。
 *
 * <p>依据设计文档 §3.5「质量 QMS」：不良明细承载隔离、评审、处置（返工/让步接收/报废/退料）， 处置结论走 BPMN 审批，MES 只存 {@code
 * processInstanceId} 与结论。
 *
 * <p><b>状态机</b>（{@code mes_nonconform.status}）：{@code OPEN → DISPOSING → CLOSED}。 登记即 {@code
 * OPEN}；提交处置进 {@code DISPOSING}；审批完成回写处置方式后置 {@code CLOSED}。
 *
 * <p>不良记录禁止物理删除（文档 §4.4），只能靠状态置为 {@code CLOSED} 收口。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesNonconformService {

  /** 审计日志业务类型。 */
  private static final String BIZ_TYPE = "NONCONFORM";

  /** 状态：待处理。 */
  private static final String STATUS_OPEN = "OPEN";

  /** 状态：处置中。 */
  private static final String STATUS_DISPOSING = "DISPOSING";

  /** 状态：已关闭。 */
  private static final String STATUS_CLOSED = "CLOSED";

  /** 处置方式：让步接收。 */
  private static final String DISPOSITION_CONCESSION = "CONCESSION";

  /** 处置方式：报废。 */
  private static final String DISPOSITION_SCRAP = "SCRAP";

  private final MesNonconformMapper nonconformMapper;
  private final MesAuditLogService auditLogService;

  /**
   * 登记不良明细。
   *
   * <p>报工服务已自动写的不良不走这里；本方法用于质量员事后补录。
   *
   * @param req 创建请求
   * @return 新建不良记录ID
   */
  @Transactional
  public Long create(NonconformDtos.CreateNonconformRequest req) {
    MesNonconformEntity entity = new MesNonconformEntity();
    entity.setTenantId(MesFactoryContext.currentTenantId());
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setReportId(req.getReportId());
    entity.setOrderId(req.getOrderId());
    entity.setWorkCardId(req.getWorkCardId());
    entity.setItemId(req.getItemId());
    entity.setBatchNo(req.getBatchNo());
    entity.setSn(req.getSn());
    entity.setDefectCode(req.getDefectCode());
    entity.setDefectDesc(req.getDefectDesc());
    entity.setQty(req.getQty());
    entity.setStatus(STATUS_OPEN);
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    nonconformMapper.insert(entity);
    auditLogService.record(
        BIZ_TYPE, entity.getId(), "CREATE", "不良代码=" + req.getDefectCode() + " 数量=" + req.getQty());
    log.info(
        "[MES 不良] 登记不良 id={} 不良代码={} 数量={}", entity.getId(), req.getDefectCode(), req.getQty());
    return entity.getId();
  }

  /**
   * 提交处置：把不良推进到「处置中」，等 BPMN 审批。
   *
   * @param id 不良记录ID
   */
  @Transactional
  public void submitDisposition(Long id) {
    MesNonconformEntity entity = requireNonconform(id);
    if (!STATUS_OPEN.equals(entity.getStatus())) {
      throw BusinessException.badRequest("当前状态 %s 不允许提交处置".formatted(entity.getStatus()));
    }
    String from = entity.getStatus();
    entity.setStatus(STATUS_DISPOSING);
    entity.setUpdatedAt(new Date());
    nonconformMapper.updateById(entity);
    auditLogService.recordTransition(
        BIZ_TYPE, id, "SUBMIT_DISPOSITION", from, STATUS_DISPOSING, null);
    log.info("[MES 不良] 提交处置 id={}", id);
  }

  /**
   * 回写处置结论并关闭：审批通过后由 BPMN 回调或质量员确认。
   *
   * @param id 不良记录ID
   * @param req 处置请求，必须带流程实例ID
   */
  @Transactional
  public void applyDisposition(Long id, NonconformDtos.DispositionRequest req) {
    MesNonconformEntity entity = requireNonconform(id);
    if (STATUS_CLOSED.equals(entity.getStatus())) {
      throw BusinessException.badRequest("该不良记录已处置完成，不能重复回写");
    }
    if (!Objects.equals(entity.getProcessInstanceId(), req.getProcessInstanceId())
        && entity.getProcessInstanceId() != null) {
      throw BusinessException.badRequest("流程实例ID与不良记录上登记的不一致");
    }

    String from = entity.getStatus();
    entity.setDisposition(req.getDisposition());
    entity.setProcessInstanceId(req.getProcessInstanceId());
    entity.setStatus(STATUS_CLOSED);
    if (req.getRemark() != null) {
      entity.setRemark(req.getRemark());
    }
    entity.setUpdatedAt(new Date());
    nonconformMapper.updateById(entity);
    auditLogService.recordTransition(
        BIZ_TYPE, id, "APPLY_DISPOSITION", from, STATUS_CLOSED, "处置方式=" + req.getDisposition());
    log.info("[MES 不良] 回写处置结论 id={} 处置={}", id, req.getDisposition());
  }

  /**
   * 查不良详情。
   *
   * @param id 不良记录ID
   * @return 不良响应
   */
  public NonconformDtos.NonconformResponse getDetail(Long id) {
    return toResponse(requireNonconform(id));
  }

  /**
   * 分页查询不良明细。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param orderId 工单过滤，可为空
   * @param defectCode 不良代码过滤，可为空
   * @param status 状态过滤，可为空
   * @return 分页结果
   */
  public PageResult<NonconformDtos.NonconformResponse> list(
      int page, int pageSize, Long orderId, String defectCode, String status) {
    LambdaQueryWrapper<MesNonconformEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesNonconformEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(orderId != null, MesNonconformEntity::getOrderId, orderId);
    wrapper.eq(
        defectCode != null && !defectCode.isBlank(),
        MesNonconformEntity::getDefectCode,
        defectCode);
    wrapper.eq(status != null && !status.isBlank(), MesNonconformEntity::getStatus, status);
    wrapper.orderByDesc(MesNonconformEntity::getId);
    Page<MesNonconformEntity> result =
        nonconformMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 按不良代码汇总数量，供 Pareto 分析。
   *
   * @param orderId 工单ID，为空表示全厂
   * @return 不良代码到合计数量的映射
   */
  public Map<String, BigDecimal> summarizeByDefectCode(Long orderId) {
    LambdaQueryWrapper<MesNonconformEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesNonconformEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(orderId != null, MesNonconformEntity::getOrderId, orderId);
    List<MesNonconformEntity> records = nonconformMapper.selectList(wrapper);

    Map<String, BigDecimal> result = new java.util.LinkedHashMap<>();
    for (MesNonconformEntity record : records) {
      result.merge(
          record.getDefectCode(),
          record.getQty() == null ? BigDecimal.ZERO : record.getQty(),
          BigDecimal::add);
    }
    return result;
  }

  /**
   * 查某工单下尚未处置完成的不良，供投产前拦截。
   *
   * @param orderId 工单ID
   * @return 未关闭的不良记录数
   */
  public long countOpenByOrder(Long orderId) {
    LambdaQueryWrapper<MesNonconformEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesNonconformEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesNonconformEntity::getOrderId, orderId);
    wrapper.ne(MesNonconformEntity::getStatus, STATUS_CLOSED);
    return nonconformMapper.selectCount(wrapper);
  }

  /** 取不良记录，不存在或跨工厂抛 404。 */
  private MesNonconformEntity requireNonconform(Long id) {
    MesNonconformEntity entity = nonconformMapper.selectById(id);
    if (entity == null
        || !Objects.equals(entity.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("不良记录不存在");
    }
    return entity;
  }

  /** 实体转响应。 */
  private NonconformDtos.NonconformResponse toResponse(MesNonconformEntity e) {
    NonconformDtos.NonconformResponse resp = new NonconformDtos.NonconformResponse();
    resp.setId(e.getId());
    resp.setReportId(e.getReportId());
    resp.setOrderId(e.getOrderId());
    resp.setWorkCardId(e.getWorkCardId());
    resp.setItemId(e.getItemId());
    resp.setBatchNo(e.getBatchNo());
    resp.setSn(e.getSn());
    resp.setDefectCode(e.getDefectCode());
    resp.setDefectDesc(e.getDefectDesc());
    resp.setQty(e.getQty());
    resp.setDisposition(e.getDisposition());
    resp.setProcessInstanceId(e.getProcessInstanceId());
    resp.setStatus(e.getStatus());
    resp.setRemark(e.getRemark());
    resp.setCreatedAt(e.getCreatedAt());
    return resp;
  }
}
