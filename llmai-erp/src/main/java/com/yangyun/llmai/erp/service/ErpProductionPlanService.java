package com.yangyun.llmai.erp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpProductionPlanEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpProductionPlanMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.erp.context.ErpTenantContext;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.CreatePlanRequest;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.DispatchOperation;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.DispatchRequest;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.PlanQuery;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.PlanResponse;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.UpdatePlanRequest;
import com.yangyun.llmai.erp.port.WorkOrderDispatchPort;
import com.yangyun.llmai.erp.port.WorkOrderDispatchPort.DispatchCommand;
import com.yangyun.llmai.erp.port.WorkOrderDispatchPort.Operation;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ERP 生产计划服务。
 *
 * <p>补的是「要生产什么、生产多少、什么时候生产」这一环：生产计划 → 下发 → MES 工单。
 *
 * <h3>状态流转</h3>
 *
 * <pre>
 * DRAFT（草稿，可改可删） → DISPATCHED（已下发，工单已生成）
 *                         → CANCELLED（作废，仅草稿可作废）
 * </pre>
 *
 * <h3>为什么下发要单独一步</h3>
 *
 * <p>创建只是登记计划，下发才生成工单。中间留出复核环节： 计划录错了可以先改，一旦下发工单就进 MES 排产，回退要撤工单，成本高。
 *
 * <h3>为什么来源类型用 MASTER_PLAN</h3>
 *
 * <p>MES 工单的 source_type 取值域里 MASTER_PLAN(主计划) 本来就是为「由计划驱动的生产」设计的， 语义完全吻合，不必新增 ERP_PLAN 造成重复枚举。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErpProductionPlanService {

  /** 草稿。 */
  public static final String STATUS_DRAFT = "DRAFT";

  /** 已下发。 */
  public static final String STATUS_DISPATCHED = "DISPATCHED";

  /** 已作废。 */
  public static final String STATUS_CANCELLED = "CANCELLED";

  /** 单号时间部分格式。 */
  private static final DateTimeFormatter NO_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

  /** 单号随机部分上界，降低并发碰撞概率。 */
  private static final int NO_RANDOM_BOUND = 1000;

  /** 单号前缀。 */
  private static final String NO_PREFIX = "PP";

  /** 未下发。 */
  private static final int DISPATCH_NOT_DONE = 0;

  /** 已下发。 */
  private static final int DISPATCH_DONE = 1;

  /** 默认优先级。 */
  private static final int DEFAULT_PRIORITY = 0;

  /** MES 工单来源类型：主计划。 */
  private static final String SOURCE_TYPE_MASTER_PLAN = "MASTER_PLAN";

  private final ErpProductionPlanMapper planMapper;
  private final ErpItemMapper itemMapper;
  private final WorkOrderDispatchPort dispatchPort;

  /**
   * 创建生产计划（草稿）。
   *
   * @param req 创建请求
   * @return 新建计划ID
   */
  @Transactional
  public Long create(CreatePlanRequest req) {
    validateDateRange(req.getPlanStartDate(), req.getPlanEndDate());
    requireItemExists(req.getItemId());

    ErpProductionPlanEntity entity = new ErpProductionPlanEntity();
    entity.setTenantId(ErpTenantContext.currentTenantId());
    entity.setPlanNo(generatePlanNo());
    entity.setItemId(req.getItemId());
    entity.setPlanQty(req.getPlanQty());
    entity.setPlanStartDate(req.getPlanStartDate());
    entity.setPlanEndDate(req.getPlanEndDate());
    entity.setPriority(req.getPriority() == null ? DEFAULT_PRIORITY : req.getPriority());
    entity.setStatus(STATUS_DRAFT);
    entity.setDispatched(DISPATCH_NOT_DONE);
    entity.setRemark(req.getRemark());
    planMapper.insert(entity);

    log.info(
        "生产计划已创建，planNo={}，itemId={}，planQty={}",
        entity.getPlanNo(),
        req.getItemId(),
        req.getPlanQty());
    return entity.getId();
  }

  /**
   * 更新生产计划（仅草稿可改）。
   *
   * @param id 计划ID
   * @param req 更新请求
   */
  @Transactional
  public void update(Long id, UpdatePlanRequest req) {
    ErpProductionPlanEntity entity = requireDraft(id);
    validateDateRange(req.getPlanStartDate(), req.getPlanEndDate());
    requireItemExists(req.getItemId());

    entity.setItemId(req.getItemId());
    entity.setPlanQty(req.getPlanQty());
    entity.setPlanStartDate(req.getPlanStartDate());
    entity.setPlanEndDate(req.getPlanEndDate());
    entity.setPriority(req.getPriority() == null ? DEFAULT_PRIORITY : req.getPriority());
    entity.setRemark(req.getRemark());
    planMapper.updateById(entity);

    log.info("生产计划已更新，planNo={}", entity.getPlanNo());
  }

  /**
   * 下发生产计划，生成 MES 工单。
   *
   * <p>下发与写工单在同一事务：工单建不出来，计划不能变成已下发。
   *
   * @param id 计划ID
   * @param req 下发请求（含工序清单）
   * @return 生成的 MES 工单ID
   */
  @Transactional
  public Long dispatch(Long id, DispatchRequest req) {
    ErpProductionPlanEntity entity = requireDraft(id);
    if (DISPATCH_DONE == entity.getDispatched()) {
      throw BusinessException.badRequest("该计划已下发，不能重复下发");
    }
    requireOperationsContinuous(req.getOperations());

    String orderNo =
        req.getOrderNo() == null || req.getOrderNo().isBlank()
            ? generateOrderNo(entity.getPlanNo())
            : req.getOrderNo();

    DispatchCommand command =
        new DispatchCommand(
            orderNo,
            entity.getItemId(),
            entity.getPlanQty(),
            req.getItemVersion(),
            req.getBomVersion(),
            req.getRoutingVersion(),
            entity.getPlanStartDate(),
            entity.getPlanEndDate(),
            entity.getPriority(),
            entity.getRemark(),
            req.getOperations().stream()
                .map(
                    op ->
                        new Operation(
                            op.getOpSeq(),
                            op.getOpName(),
                            op.getWorkCenterId(),
                            op.getWorkGroupId(),
                            op.getExecMode()))
                .toList());

    Long mesOrderId = dispatchPort.dispatch(command);

    entity.setStatus(STATUS_DISPATCHED);
    entity.setDispatched(DISPATCH_DONE);
    entity.setMesOrderId(mesOrderId);
    planMapper.updateById(entity);

    log.info(
        "生产计划已下发，planNo={}，生成工单 orderNo={}，mesOrderId={}", entity.getPlanNo(), orderNo, mesOrderId);
    return mesOrderId;
  }

  /**
   * 作废生产计划（仅草稿可作废）。
   *
   * @param id 计划ID
   */
  @Transactional
  public void cancel(Long id) {
    ErpProductionPlanEntity entity = requireDraft(id);
    entity.setStatus(STATUS_CANCELLED);
    planMapper.updateById(entity);
    log.info("生产计划已作废，planNo={}", entity.getPlanNo());
  }

  /**
   * 逻辑删除生产计划（仅草稿可删）。
   *
   * @param id 计划ID
   */
  @Transactional
  public void delete(Long id) {
    ErpProductionPlanEntity entity = requireDraft(id);
    planMapper.deleteById(entity.getId());
    log.info("生产计划已删除，planNo={}", entity.getPlanNo());
  }

  /**
   * 分页查询生产计划。
   *
   * @param query 查询条件
   * @return 分页结果
   */
  public PageResult<PlanResponse> page(PlanQuery query) {
    LambdaQueryWrapper<ErpProductionPlanEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(ErpProductionPlanEntity::getTenantId, ErpTenantContext.currentTenantId());
    if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
      String kw = query.getKeyword().trim();
      wrapper.and(
          k ->
              k.like(ErpProductionPlanEntity::getPlanNo, kw)
                  .or()
                  .like(ErpProductionPlanEntity::getRemark, kw));
    }
    if (query.getStatus() != null && !query.getStatus().isBlank()) {
      wrapper.eq(ErpProductionPlanEntity::getStatus, query.getStatus());
    }
    if (query.getItemId() != null) {
      wrapper.eq(ErpProductionPlanEntity::getItemId, query.getItemId());
    }
    wrapper.orderByDesc(ErpProductionPlanEntity::getId);

    Page<ErpProductionPlanEntity> page =
        planMapper.selectPage(Page.of(query.getPageNum(), query.getPageSize()), wrapper);

    // 分页结果批量装配物料信息，避免逐条查询造成 N+1
    List<PlanResponse> records = toResponseList(page.getRecords());
    PageResult<PlanResponse> result = new PageResult<>();
    result.setRecords(records);
    result.setTotal(page.getTotal());
    result.setCurrent(page.getCurrent());
    result.setSize(page.getSize());
    result.setPages(page.getPages());
    return result;
  }

  /**
   * 查询单个生产计划。
   *
   * @param id 计划ID
   * @return 计划详情
   */
  public PlanResponse get(Long id) {
    ErpProductionPlanEntity entity = planMapper.selectById(id);
    if (entity == null || entity.getTenantId() != ErpTenantContext.currentTenantId()) {
      throw BusinessException.notFound("生产计划不存在");
    }
    return toResponseList(List.of(entity)).get(0);
  }

  /** 校验日期区间：结束不得早于开始。 */
  private void validateDateRange(java.util.Date start, java.util.Date end) {
    if (start != null && end != null && end.before(start)) {
      throw BusinessException.badRequest("计划结束时间不能早于开始时间");
    }
  }

  /** 校验物料存在且未删除。 */
  private void requireItemExists(Long itemId) {
    ErpItemEntity item = itemMapper.selectById(itemId);
    if (item == null || item.getTenantId() != ErpTenantContext.currentTenantId()) {
      throw BusinessException.badRequest("产出物料不存在：" + itemId);
    }
  }

  /** 取草稿态计划，非草稿直接拒绝。 */
  private ErpProductionPlanEntity requireDraft(Long id) {
    ErpProductionPlanEntity entity = planMapper.selectById(id);
    if (entity == null || entity.getTenantId() != ErpTenantContext.currentTenantId()) {
      throw BusinessException.notFound("生产计划不存在");
    }
    if (!STATUS_DRAFT.equals(entity.getStatus())) {
      throw BusinessException.badRequest("只有草稿状态的计划才能执行此操作，当前状态：" + entity.getStatus());
    }
    return entity;
  }

  /** 校验工序序号从 1 开始连续。 */
  private void requireOperationsContinuous(List<DispatchOperation> operations) {
    List<Integer> seqs = operations.stream().map(DispatchOperation::getOpSeq).sorted().toList();
    for (int i = 0; i < seqs.size(); i++) {
      if (seqs.get(i) != i + 1) {
        throw BusinessException.badRequest("工序序号必须从 1 开始连续，当前第 " + (i + 1) + " 位是 " + seqs.get(i));
      }
    }
  }

  /** 生成计划单号。 */
  private String generatePlanNo() {
    return NO_PREFIX
        + java.time.LocalDateTime.now().format(NO_TIME)
        + ThreadLocalRandom.current().nextInt(NO_RANDOM_BOUND);
  }

  /** 基于计划单号生成工单号，保证可追溯。 */
  private String generateOrderNo(String planNo) {
    return "WO-" + planNo;
  }

  /** 实体转响应（不装配物料信息，物料信息由 toResponseList 批量装配）。 */
  private PlanResponse toResponse(ErpProductionPlanEntity entity) {
    PlanResponse resp = new PlanResponse();
    resp.setId(entity.getId());
    resp.setPlanNo(entity.getPlanNo());
    resp.setItemId(entity.getItemId());
    resp.setPlanQty(entity.getPlanQty());
    resp.setPlanStartDate(entity.getPlanStartDate());
    resp.setPlanEndDate(entity.getPlanEndDate());
    resp.setPriority(entity.getPriority());
    resp.setStatus(entity.getStatus());
    resp.setDispatched(entity.getDispatched());
    resp.setMesOrderId(entity.getMesOrderId());
    resp.setRemark(entity.getRemark());
    resp.setCreatedAt(entity.getCreatedAt());
    return resp;
  }

  /** 批量转响应并装配物料编码/名称。 */
  private List<PlanResponse> toResponseList(List<ErpProductionPlanEntity> entities) {
    if (entities.isEmpty()) {
      return List.of();
    }
    List<Long> itemIds =
        entities.stream().map(ErpProductionPlanEntity::getItemId).distinct().toList();
    Map<Long, ErpItemEntity> itemMap = new HashMap<>();
    for (ErpItemEntity item : itemMapper.selectBatchIds(itemIds)) {
      itemMap.put(item.getId(), item);
    }
    return entities.stream()
        .map(
            e -> {
              PlanResponse resp = toResponse(e);
              ErpItemEntity item = itemMap.get(e.getItemId());
              if (item != null) {
                resp.setItemCode(item.getItemCode());
                resp.setItemName(item.getItemName());
              }
              return resp;
            })
        .collect(Collectors.toList());
  }
}
