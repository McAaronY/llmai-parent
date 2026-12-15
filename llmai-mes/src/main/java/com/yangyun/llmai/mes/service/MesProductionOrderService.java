package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesOperationPlanEntity;
import com.yangyun.llmai.common.db.entity.mes.MesProductionOrderEntity;
import com.yangyun.llmai.common.db.entity.mes.MesWorkCenterEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesOperationPlanMapper;
import com.yangyun.llmai.common.db.mapper.mes.MesProductionOrderMapper;
import com.yangyun.llmai.common.db.mapper.mes.MesWorkCenterMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.ProductionOrderDtos;
import com.yangyun.llmai.mes.port.ItemQueryPort;
import com.yangyun.llmai.mes.statemachine.MesStateMachines;
import com.yangyun.llmai.mes.statemachine.OperationPlanStatus;
import com.yangyun.llmai.mes.statemachine.ProductionOrderStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 生产工单服务：工单创建、下达、状态流转与工序计划维护。
 *
 * <p>依据设计文档原则 1「BOM/工艺版本化」与原则 2「状态机」，本服务承担两件事：
 *
 * <ol>
 *   <li>下达时锁定物料/BOM/工艺/机器人程序四个版本快照，之后不得再变更；
 *   <li>所有状态迁移过 {@link MesStateMachines#PRODUCTION_ORDER}，非法迁移直接 400，并落审计日志。
 * </ol>
 *
 * <p><b>不在本服务判断的事</b>：变更数量或工艺、特采让步、报废审批等涉及人决策的迁移走 BPMN， 本服务只接收审批结果（{@code processInstanceId} +
 * 目标状态）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesProductionOrderService {

  /** 审计日志业务类型。 */
  private static final String BIZ_TYPE = "PRODUCTION_ORDER";

  /** 允许修改的工单状态：只有草稿可改。 */
  private static final Set<ProductionOrderStatus> EDITABLE_STATUS =
      Set.of(ProductionOrderStatus.DRAFT);

  /** 允许派工的工单状态：已下达与生产中都可能新增或调整工序。 */
  private static final Set<ProductionOrderStatus> DISPATCHABLE_ORDER_STATUS =
      Set.of(
          ProductionOrderStatus.RELEASED,
          ProductionOrderStatus.IN_PROGRESS,
          ProductionOrderStatus.PAUSED);

  private final MesProductionOrderMapper orderMapper;
  private final MesOperationPlanMapper operationPlanMapper;
  private final MesWorkCenterMapper workCenterMapper;
  private final ItemQueryPort itemQueryPort;
  private final MesAuditLogService auditLogService;

  /**
   * 校验工作中心存在且启用。
   *
   * <p>派工必须指定真实存在的工位：曾出现派工指向不存在的工作中心（如 id=50）， 导致匠间看板与产能统计查无此处。仅校验存在不够，停用工位同样不能派工。
   *
   * @param workCenterId 工作中心 ID
   * @throws com.yangyun.llmai.common.web.BusinessException 不存在或已停用
   */
  private void requireActiveWorkCenter(Long workCenterId) {
    MesWorkCenterEntity workCenter = workCenterMapper.selectById(workCenterId);
    if (workCenter == null) {
      throw BusinessException.badRequest("工作中心 %s 不存在".formatted(workCenterId));
    }
    if (!"active".equalsIgnoreCase(workCenter.getStatus())) {
      throw BusinessException.badRequest(
          "工作中心 %s 已停用（状态 %s），不允许派工".formatted(workCenter.getCenterCode(), workCenter.getStatus()));
    }
  }

  /**
   * 创建工单（草稿态）并同时落工序计划。
   *
   * <p>工序与工单必须同事务写入：工序是派工与报工的挂载点，允许后补会出现「已下达但无工序」的空单。
   *
   * @param req 创建请求
   * @return 新建工单ID
   */
  @Transactional
  public Long create(ProductionOrderDtos.CreateOrderRequest req) {
    itemQueryPort.requireActiveItem(req.getItemId());
    requireOrderNoAvailable(req.getOrderNo());
    requireContiguousOpSeq(req.getOperations());

    MesProductionOrderEntity order = new MesProductionOrderEntity();
    order.setTenantId(MesFactoryContext.currentTenantId());
    order.setFactoryId(MesFactoryContext.currentFactoryId());
    order.setOrderNo(req.getOrderNo());
    order.setSourceType(req.getSourceType());
    order.setSourceNo(req.getSourceNo());
    order.setItemId(req.getItemId());
    order.setPlanQty(req.getPlanQty());
    order.setItemVersion(req.getItemVersion());
    order.setBomVersion(req.getBomVersion());
    order.setRoutingVersion(req.getRoutingVersion());
    order.setRobotProgramVersion(req.getRobotProgramVersion());
    order.setPlanStartTime(req.getPlanStartTime());
    order.setPlanEndTime(req.getPlanEndTime());
    order.setPriority(req.getPriority() == null ? 0 : req.getPriority());
    order.setStatus(ProductionOrderStatus.DRAFT.name());
    order.setRemark(req.getRemark());
    order.setIsDeleted(0);
    order.setVersionNo(0);
    orderMapper.insert(order);

    for (ProductionOrderDtos.OperationRequest opReq : req.getOperations()) {
      operationPlanMapper.insert(toOperationEntity(order.getId(), opReq));
    }
    auditLogService.record(
        BIZ_TYPE, order.getId(), "CREATE", "创建工单，工序数=" + req.getOperations().size());
    log.info(
        "[MES 工单] 创建工单 id={} orderNo={} 工序数={}",
        order.getId(),
        order.getOrderNo(),
        req.getOperations().size());
    return order.getId();
  }

  /**
   * 更新工单，仅草稿态可改。
   *
   * <p>已下达工单改数量或工艺属于「变更单」，需走 BPMN 审批，本方法直接拒绝。
   *
   * @param id 工单ID
   * @param req 更新请求
   */
  @Transactional
  public void update(Long id, ProductionOrderDtos.UpdateOrderRequest req) {
    MesProductionOrderEntity order = requireOrder(id);
    requireEditable(order);

    if (req.getSourceType() != null) {
      order.setSourceType(req.getSourceType());
    }
    if (req.getSourceNo() != null) {
      order.setSourceNo(req.getSourceNo());
    }
    if (req.getPlanQty() != null) {
      order.setPlanQty(req.getPlanQty());
    }
    // 版本快照必须能在草稿态补填：下达会校验它们齐全，否则工单永远卡在 DRAFT
    if (req.getItemVersion() != null) {
      order.setItemVersion(req.getItemVersion());
    }
    if (req.getBomVersion() != null) {
      order.setBomVersion(req.getBomVersion());
    }
    if (req.getRoutingVersion() != null) {
      order.setRoutingVersion(req.getRoutingVersion());
    }
    if (req.getRobotProgramVersion() != null) {
      order.setRobotProgramVersion(req.getRobotProgramVersion());
    }
    if (req.getPlanStartTime() != null) {
      order.setPlanStartTime(req.getPlanStartTime());
    }
    if (req.getPlanEndTime() != null) {
      order.setPlanEndTime(req.getPlanEndTime());
    }
    if (req.getPriority() != null) {
      order.setPriority(req.getPriority());
    }
    if (req.getRemark() != null) {
      order.setRemark(req.getRemark());
    }
    requireValidPlanWindow(order);
    order.setUpdatedAt(new Date());
    orderMapper.updateById(order);
    auditLogService.record(BIZ_TYPE, id, "UPDATE", "修改草稿工单");
    log.info("[MES 工单] 更新工单 id={}", id);
  }

  /**
   * 下达工单：草稿 → 已下达，锁定四个版本快照。
   *
   * <p>下达前校验：工序清单非空、四个版本快照齐全、计划时间窗口合法。 版本快照是追溯的基线，缺一个就意味着日后无法回答「这批料用的是哪版工艺」。
   *
   * @param id 工单ID
   * @param req 流转请求，可带备注与流程实例ID
   */
  @Transactional
  public void release(Long id, ProductionOrderDtos.TransitionRequest req) {
    MesProductionOrderEntity order = requireOrder(id);
    ProductionOrderStatus from = ProductionOrderStatus.of(order.getStatus());
    ProductionOrderStatus to =
        MesStateMachines.PRODUCTION_ORDER.requireTransition(from, ProductionOrderStatus.RELEASED);

    requireVersionSnapshotComplete(order);
    requireOperationsExist(id);
    requireValidPlanWindow(order);

    applyTransition(order, from, to, req);
    auditLogService.recordTransition(
        BIZ_TYPE, id, "RELEASE", from.name(), to.name(), req.getRemark());
    log.info("[MES 工单] 下达工单 id={} orderNo={}", id, order.getOrderNo());
  }

  /**
   * 暂停工单：已下达或生产中 → 暂停。
   *
   * @param id 工单ID
   * @param req 流转请求
   */
  @Transactional
  public void pause(Long id, ProductionOrderDtos.TransitionRequest req) {
    transition(id, ProductionOrderStatus.PAUSED, "PAUSE", req);
  }

  /**
   * 恢复工单：暂停 → 生产中。
   *
   * @param id 工单ID
   * @param req 流转请求
   */
  @Transactional
  public void resume(Long id, ProductionOrderDtos.TransitionRequest req) {
    transition(id, ProductionOrderStatus.IN_PROGRESS, "RESUME", req);
  }

  /**
   * 进入生产中：已下达 → 生产中，由首道工序报工触发。
   *
   * @param id 工单ID
   * @param req 流转请求
   */
  @Transactional
  public void start(Long id, ProductionOrderDtos.TransitionRequest req) {
    transition(id, ProductionOrderStatus.IN_PROGRESS, "START", req);
  }

  /**
   * 完工工单：生产中 → 完工。
   *
   * @param id 工单ID
   * @param req 流转请求
   */
  @Transactional
  public void complete(Long id, ProductionOrderDtos.TransitionRequest req) {
    transition(id, ProductionOrderStatus.COMPLETED, "COMPLETE", req);
  }

  /**
   * 关闭工单：暂停或完工 → 关闭。
   *
   * @param id 工单ID
   * @param req 流转请求
   */
  @Transactional
  public void close(Long id, ProductionOrderDtos.TransitionRequest req) {
    transition(id, ProductionOrderStatus.CLOSED, "CLOSE", req);
  }

  /**
   * 取消工单：草稿或已下达 → 取消。
   *
   * @param id 工单ID
   * @param req 流转请求
   */
  @Transactional
  public void cancel(Long id, ProductionOrderDtos.TransitionRequest req) {
    transition(id, ProductionOrderStatus.CANCELLED, "CANCEL", req);
  }

  /**
   * 派工：把指定工序指派给工作中心与班组，待派工 → 已派工。
   *
   * @param operationPlanId 工序计划ID
   * @param req 派工请求
   */
  @Transactional
  public void dispatch(Long operationPlanId, ProductionOrderDtos.DispatchRequest req) {
    MesOperationPlanEntity plan = requireOperation(operationPlanId);
    MesProductionOrderEntity order = requireOrder(plan.getOrderId());
    if (!DISPATCHABLE_ORDER_STATUS.contains(ProductionOrderStatus.of(order.getStatus()))) {
      throw BusinessException.badRequest("工单当前状态 %s 不允许派工".formatted(order.getStatus()));
    }
    OperationPlanStatus from = OperationPlanStatus.of(plan.getStatus());
    OperationPlanStatus to =
        MesStateMachines.OPERATION_PLAN.requireTransition(from, OperationPlanStatus.DISPATCHED);
    requireActiveWorkCenter(req.getWorkCenterId());

    plan.setWorkCenterId(req.getWorkCenterId());
    plan.setWorkGroupId(req.getWorkGroupId());
    plan.setExecMode(req.getExecMode() == null ? "MANUAL" : req.getExecMode());
    if (req.getRemark() != null) {
      plan.setRemark(req.getRemark());
    }
    plan.setStatus(to.name());
    plan.setUpdatedAt(new Date());
    operationPlanMapper.updateById(plan);
    auditLogService.recordTransition(
        "OPERATION_PLAN",
        operationPlanId,
        "DISPATCH",
        from.name(),
        to.name(),
        "工作中心=" + req.getWorkCenterId());
    log.info("[MES 工单] 派工 工序={} 工作中心={}", operationPlanId, req.getWorkCenterId());
  }

  /**
   * 查询工单详情，含工序清单。
   *
   * @param id 工单ID
   * @return 工单响应
   */
  public ProductionOrderDtos.OrderResponse getDetail(Long id) {
    MesProductionOrderEntity order = requireOrder(id);
    ProductionOrderDtos.OrderResponse resp = toOrderResponse(order);
    resp.setOperations(listOperations(id).stream().map(this::toOperationResponse).toList());
    return resp;
  }

  /**
   * 允许排序的字段白名单：前端传什么字段名 → 实体 getter。
   *
   * <p>必须白名单：直接拼接前端传来的字段名会有 SQL 注入风险。
   */
  private static final Map<String, SFunction<MesProductionOrderEntity, ?>> SORTABLE_FIELDS =
      Map.of(
          "createdAt", MesProductionOrderEntity::getCreatedAt,
          "priority", MesProductionOrderEntity::getPriority,
          "planQty", MesProductionOrderEntity::getPlanQty,
          "orderNo", MesProductionOrderEntity::getOrderNo);

  /** 默认主排序字段：优先级高的在前（急单置顶） */
  private static final String DEFAULT_SORT_FIELD = "priority";

  /**
   * 分页查询工单。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param status 状态过滤，可为空
   * @param itemId 物料过滤，可为空
   * @param keyword 工单号模糊搜索，可为空
   * @param sortBy 排序字段（白名单内），为空按 priority
   * @param sortOrder 排序方向 asc/desc，为空按 desc
   * @return 分页结果
   */
  public PageResult<ProductionOrderDtos.OrderListItemResponse> list(
      int page,
      int pageSize,
      String status,
      Long itemId,
      String keyword,
      String sortBy,
      String sortOrder) {
    LambdaQueryWrapper<MesProductionOrderEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesProductionOrderEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(status != null && !status.isBlank(), MesProductionOrderEntity::getStatus, status);
    wrapper.eq(itemId != null, MesProductionOrderEntity::getItemId, itemId);
    wrapper.like(
        keyword != null && !keyword.isBlank(), MesProductionOrderEntity::getOrderNo, keyword);
    applySorting(wrapper, sortBy, sortOrder);
    Page<MesProductionOrderEntity> result =
        orderMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toOrderListItem);
  }

  /**
   * 应用排序：白名单校验字段名 + id 兼作次级排序保证分页稳定。
   *
   * <p>次级排序必须用唯一列：仅按 createdAt 排序时，同秒创建的多条记录在分页 跳页时顺序不保证，会出现重复或遗漏。
   *
   * @param wrapper 查询条件
   * @param sortBy 排序字段，不在白名单内时静回退默认值
   * @param sortOrder 排序方向，仅 asc 以外的值一律当 desc
   */
  private void applySorting(
      LambdaQueryWrapper<MesProductionOrderEntity> wrapper, String sortBy, String sortOrder) {
    String field = SORTABLE_FIELDS.containsKey(sortBy) ? sortBy : DEFAULT_SORT_FIELD;
    boolean ascending = "asc".equalsIgnoreCase(sortOrder);
    wrapper.orderBy(true, ascending, SORTABLE_FIELDS.get(field));
    // 同值时按 id 倒序（新建的在前），保证分页顺序稳定
    wrapper.orderByDesc(MesProductionOrderEntity::getId);
  }

  /**
   * 按状态查当前工厂下的工单，供领料齐套等跨服务调用。
   *
   * @param status 目标状态
   * @return 工单列表
   */
  public List<MesProductionOrderEntity> listByStatus(ProductionOrderStatus status) {
    LambdaQueryWrapper<MesProductionOrderEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesProductionOrderEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesProductionOrderEntity::getStatus, status.name());
    return orderMapper.selectList(wrapper);
  }

  /**
   * 取工单，不存在或跨工厂抛 404。
   *
   * @param id 工单ID
   * @return 工单实体
   */
  public MesProductionOrderEntity requireOrder(Long id) {
    MesProductionOrderEntity order = orderMapper.selectById(id);
    if (order == null
        || !Objects.equals(order.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("工单不存在");
    }
    return order;
  }

  /**
   * 回写实际开工时间，首次报工时由报工服务调用。
   *
   * @param orderId 工单ID
   * @param startTime 开工时间
   */
  @Transactional
  public void markActualStartIfNeeded(Long orderId, Date startTime) {
    MesProductionOrderEntity order = requireOrder(orderId);
    if (order.getActualStartTime() != null) {
      return;
    }
    order.setActualStartTime(startTime);
    order.setUpdatedAt(new Date());
    orderMapper.updateById(order);
  }

  /**
   * 回写实际完工时间，末道工序完成时由报工服务调用。
   *
   * @param orderId 工单ID
   * @param endTime 完工时间
   */
  @Transactional
  public void markActualEnd(Long orderId, Date endTime) {
    MesProductionOrderEntity order = requireOrder(orderId);
    order.setActualEndTime(endTime);
    order.setUpdatedAt(new Date());
    orderMapper.updateById(order);
  }

  /**
   * 按ID批量查工序计划，避免报工时循环单条查询。
   *
   * @param ids 工序计划ID集合
   * @return 工序计划列表
   */
  public List<MesOperationPlanEntity> listOperationsByIds(List<Long> ids) {
    if (ids == null || ids.isEmpty()) {
      return List.of();
    }
    return operationPlanMapper.selectBatchIds(ids);
  }

  /**
   * 查工单下的全部工序计划，按序号升序。
   *
   * @param orderId 工单ID
   * @return 工序计划列表
   */
  public List<MesOperationPlanEntity> listOperations(Long orderId) {
    LambdaQueryWrapper<MesOperationPlanEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesOperationPlanEntity::getOrderId, orderId);
    wrapper.orderByAsc(MesOperationPlanEntity::getOpSeq);
    return operationPlanMapper.selectList(wrapper);
  }

  /** 通用状态迁移：校验、落库、写审计。 */
  private void transition(
      Long id,
      ProductionOrderStatus target,
      String action,
      ProductionOrderDtos.TransitionRequest req) {
    MesProductionOrderEntity order = requireOrder(id);
    ProductionOrderStatus from = ProductionOrderStatus.of(order.getStatus());
    ProductionOrderStatus to = MesStateMachines.PRODUCTION_ORDER.requireTransition(from, target);
    applyTransition(order, from, to, req);
    auditLogService.recordTransition(BIZ_TYPE, id, action, from.name(), to.name(), req.getRemark());
    log.info("[MES 工单] {} 工单 id={} {} → {}", action, id, from.name(), to.name());
  }

  /** 校验乐观锁版本、写入目标状态与流程实例并落库。 */
  private void applyTransition(
      MesProductionOrderEntity order,
      ProductionOrderStatus from,
      ProductionOrderStatus to,
      ProductionOrderDtos.TransitionRequest req) {
    if (req.getVersionNo() != null && !Objects.equals(req.getVersionNo(), order.getVersionNo())) {
      throw BusinessException.badRequest("工单已被他人修改，请刷新后重试");
    }
    order.setStatus(to.name());
    if (req.getRemark() != null) {
      order.setRemark(req.getRemark());
    }
    if (req.getRobotProgramVersion() != null) {
      order.setRobotProgramVersion(req.getRobotProgramVersion());
    }
    if (req.getProcessInstanceId() != null) {
      order.setProcessInstanceId(req.getProcessInstanceId());
    }
    order.setUpdatedAt(new Date());
    orderMapper.updateById(order);
  }

  /** 校验工单可编辑：仅草稿态。 */
  private void requireEditable(MesProductionOrderEntity order) {
    ProductionOrderStatus status = ProductionOrderStatus.of(order.getStatus());
    if (!EDITABLE_STATUS.contains(status)) {
      throw BusinessException.badRequest("工单状态 %s 不允许修改，如需变更数量或工艺请走变更审批".formatted(status.name()));
    }
  }

  /** 校验下达所需的版本快照齐全。 */
  private void requireVersionSnapshotComplete(MesProductionOrderEntity order) {
    requireNotBlank(order.getItemVersion(), "物料版本");
    requireNotBlank(order.getBomVersion(), "BOM版本");
    requireNotBlank(order.getRoutingVersion(), "工艺版本");
  }

  /** 单个版本快照非空校验。 */
  private void requireNotBlank(String value, String fieldName) {
    if (value == null || value.isBlank()) {
      throw BusinessException.badRequest("下达前必须锁定%s，否则追溯无法定位工艺基线".formatted(fieldName));
    }
  }

  /** 校验工单已有工序计划。 */
  private void requireOperationsExist(Long orderId) {
    if (listOperations(orderId).isEmpty()) {
      throw BusinessException.badRequest("工单没有任何工序，不能下达");
    }
  }

  /** 校验计划时间窗口：开始不晚于结束。 */
  private void requireValidPlanWindow(MesProductionOrderEntity order) {
    Date start = order.getPlanStartTime();
    Date end = order.getPlanEndTime();
    if (start != null && end != null && start.after(end)) {
      throw BusinessException.badRequest("计划开工时间不能晚于计划完工时间");
    }
  }

  /** 校验工单号在本工厂内唯一。 */
  private void requireOrderNoAvailable(String orderNo) {
    LambdaQueryWrapper<MesProductionOrderEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesProductionOrderEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesProductionOrderEntity::getOrderNo, orderNo);
    if (orderMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("工单号 %s 已存在".formatted(orderNo));
    }
  }

  /** 校验工序序号从 1 开始且连续、不重复。 */
  private void requireContiguousOpSeq(List<ProductionOrderDtos.OperationRequest> operations) {
    Set<Integer> seen = new HashSet<>();
    for (ProductionOrderDtos.OperationRequest op : operations) {
      if (!seen.add(op.getOpSeq())) {
        throw BusinessException.badRequest("工序序号 %s 重复".formatted(op.getOpSeq()));
      }
    }
    for (int seq = 1; seq <= operations.size(); seq++) {
      if (!seen.contains(seq)) {
        throw BusinessException.badRequest("工序序号必须从 1 开始连续，缺少序号 %s".formatted(seq));
      }
    }
  }

  /** 取工序计划，不存在或跨工厂抛 404。 */
  private MesOperationPlanEntity requireOperation(Long operationPlanId) {
    MesOperationPlanEntity plan = operationPlanMapper.selectById(operationPlanId);
    if (plan == null
        || !Objects.equals(plan.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("工序计划不存在");
    }
    return plan;
  }

  /** 请求工序转实体。 */
  private MesOperationPlanEntity toOperationEntity(
      Long orderId, ProductionOrderDtos.OperationRequest req) {
    MesOperationPlanEntity entity = new MesOperationPlanEntity();
    entity.setTenantId(MesFactoryContext.currentTenantId());
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setOrderId(orderId);
    entity.setOpSeq(req.getOpSeq());
    entity.setOpName(req.getOpName());
    entity.setRoutingOperationId(req.getRoutingOperationId());
    entity.setWorkCenterId(req.getWorkCenterId());
    entity.setWorkGroupId(req.getWorkGroupId());
    entity.setExecMode(req.getExecMode() == null ? "MANUAL" : req.getExecMode());
    entity.setPlanQty(req.getPlanQty());
    entity.setPlanStartTime(req.getPlanStartTime());
    entity.setPlanEndTime(req.getPlanEndTime());
    entity.setQtyOk(BigDecimal.ZERO);
    entity.setQtyNg(BigDecimal.ZERO);
    entity.setQtyRework(BigDecimal.ZERO);
    entity.setStatus(OperationPlanStatus.PENDING_DISPATCH.name());
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    return entity;
  }

  /** 工单实体转详情响应。 */
  private ProductionOrderDtos.OrderResponse toOrderResponse(MesProductionOrderEntity e) {
    ProductionOrderDtos.OrderResponse resp = new ProductionOrderDtos.OrderResponse();
    resp.setId(e.getId());
    resp.setOrderNo(e.getOrderNo());
    resp.setSourceType(e.getSourceType());
    resp.setSourceNo(e.getSourceNo());
    resp.setItemId(e.getItemId());
    resp.setPlanQty(e.getPlanQty());
    resp.setItemVersion(e.getItemVersion());
    resp.setBomVersion(e.getBomVersion());
    resp.setRoutingVersion(e.getRoutingVersion());
    resp.setRobotProgramVersion(e.getRobotProgramVersion());
    resp.setPlanStartTime(e.getPlanStartTime());
    resp.setPlanEndTime(e.getPlanEndTime());
    resp.setActualStartTime(e.getActualStartTime());
    resp.setActualEndTime(e.getActualEndTime());
    resp.setPriority(e.getPriority());
    resp.setStatus(e.getStatus());
    resp.setProcessInstanceId(e.getProcessInstanceId());
    resp.setRemark(e.getRemark());
    resp.setCreatedAt(e.getCreatedAt());
    resp.setUpdatedAt(e.getUpdatedAt());
    resp.setOperations(new ArrayList<>());
    return resp;
  }

  /** 工单实体转列表项响应。 */
  private ProductionOrderDtos.OrderListItemResponse toOrderListItem(MesProductionOrderEntity e) {
    ProductionOrderDtos.OrderListItemResponse resp =
        new ProductionOrderDtos.OrderListItemResponse();
    resp.setId(e.getId());
    resp.setOrderNo(e.getOrderNo());
    resp.setSourceType(e.getSourceType());
    resp.setSourceNo(e.getSourceNo());
    resp.setItemId(e.getItemId());
    resp.setPlanQty(e.getPlanQty());
    resp.setPlanStartTime(e.getPlanStartTime());
    resp.setPlanEndTime(e.getPlanEndTime());
    resp.setPriority(e.getPriority());
    resp.setStatus(e.getStatus());
    resp.setRemark(e.getRemark());
    resp.setCreatedAt(e.getCreatedAt());
    resp.setUpdatedAt(e.getUpdatedAt());
    return resp;
  }

  /** 工序实体转响应。 */
  private ProductionOrderDtos.OperationResponse toOperationResponse(MesOperationPlanEntity e) {
    ProductionOrderDtos.OperationResponse resp = new ProductionOrderDtos.OperationResponse();
    resp.setId(e.getId());
    resp.setOrderId(e.getOrderId());
    resp.setOpSeq(e.getOpSeq());
    resp.setOpName(e.getOpName());
    resp.setRoutingOperationId(e.getRoutingOperationId());
    resp.setWorkCenterId(e.getWorkCenterId());
    resp.setWorkGroupId(e.getWorkGroupId());
    resp.setExecMode(e.getExecMode());
    resp.setPlanQty(e.getPlanQty());
    resp.setPlanStartTime(e.getPlanStartTime());
    resp.setPlanEndTime(e.getPlanEndTime());
    resp.setQtyOk(e.getQtyOk());
    resp.setQtyNg(e.getQtyNg());
    resp.setQtyRework(e.getQtyRework());
    resp.setStatus(e.getStatus());
    resp.setRemark(e.getRemark());
    return resp;
  }
}
