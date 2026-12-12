package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yangyun.llmai.common.db.entity.mes.MesPickTaskEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesPickTaskMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.PickTaskDtos;
import com.yangyun.llmai.mes.dto.StockDtos;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 领料任务与齐套校验服务。
 *
 * <p>依据设计文档 §3.2「齐套校验」：工单下达后按 BOM 用量展开领料需求，实际领料时逐条登记， 齐套通过才允许投产。库存增减由 {@link MesStockService}
 * 完成，本服务只管「需求量 vs 已领量」的差额与状态。
 *
 * <p>领料状态机（{@code mes_pick_task.status}）：{@code PENDING → PARTIAL → COMPLETED}， 可 {@code
 * CANCELLED}；领料量不得超过需求量，超出说明发料多给了，需先改需求量。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesPickTaskService {

  /** 审计日志业务类型。 */
  private static final String BIZ_TYPE = "PICK_TASK";

  /** 状态：待领料。 */
  private static final String STATUS_PENDING = "PENDING";

  /** 状态：部分领料。 */
  private static final String STATUS_PARTIAL = "PARTIAL";

  /** 状态：已齐套。 */
  private static final String STATUS_COMPLETED = "COMPLETED";

  /** 状态：取消。 */
  private static final String STATUS_CANCELLED = "CANCELLED";

  private final MesPickTaskMapper pickTaskMapper;
  private final MesStockService stockService;
  private final MesProductionOrderService orderService;
  private final MesAuditLogService auditLogService;

  /**
   * 创建单条领料任务。
   *
   * @param req 创建请求
   * @return 新建领料任务ID
   */
  @Transactional
  public Long create(PickTaskDtos.CreatePickTaskRequest req) {
    orderService.requireOrder(req.getOrderId());
    MesPickTaskEntity entity = new MesPickTaskEntity();
    entity.setTenantId(MesFactoryContext.currentTenantId());
    entity.setFactoryId(MesFactoryContext.currentFactoryId());
    entity.setOrderId(req.getOrderId());
    entity.setOperationPlanId(req.getOperationPlanId());
    entity.setItemId(req.getItemId());
    entity.setRequiredQty(req.getRequiredQty());
    entity.setPickedQty(BigDecimal.ZERO);
    entity.setLocationId(req.getLocationId());
    entity.setStatus(STATUS_PENDING);
    entity.setRemark(req.getRemark());
    entity.setIsDeleted(0);
    entity.setVersionNo(0);
    pickTaskMapper.insert(entity);
    auditLogService.record(BIZ_TYPE, entity.getId(), "CREATE", "需求量=" + req.getRequiredQty());
    log.info(
        "[MES 领料] 创建领料任务 id={} 工单={} 物料={}", entity.getId(), req.getOrderId(), req.getItemId());
    return entity.getId();
  }

  /**
   * 批量创建领料任务。
   *
   * @param req 批量创建请求
   * @return 新建领料任务ID列表，顺序与入参一致
   */
  @Transactional
  public List<Long> batchCreate(PickTaskDtos.BatchCreateRequest req) {
    List<Long> ids = new ArrayList<>(req.getItems().size());
    for (PickTaskDtos.CreatePickTaskRequest item : req.getItems()) {
      ids.add(create(item));
    }
    log.info("[MES 领料] 批量创建领料任务 数量={}", ids.size());
    return ids;
  }

  /**
   * 登记实际领料：走库存出库流水，并推进领料任务状态。
   *
   * @param pickTaskId 领料任务ID
   * @param req 领料请求
   */
  @Transactional
  public void pick(Long pickTaskId, PickTaskDtos.PickRequest req) {
    MesPickTaskEntity task = requireTask(pickTaskId);
    if (STATUS_CANCELLED.equals(task.getStatus())) {
      throw BusinessException.badRequest("领料任务已取消，不能继续领料");
    }
    if (STATUS_COMPLETED.equals(task.getStatus())) {
      throw BusinessException.badRequest("领料任务已齐套，无需重复领料");
    }

    BigDecimal picked = nvl(task.getPickedQty());
    String fromStatus = task.getStatus();
    BigDecimal remaining = task.getRequiredQty().subtract(picked);
    if (req.getPickedQty().compareTo(remaining) > 0) {
      throw BusinessException.badRequest(
          "本次领料量 %s 超过剩余需求量 %s".formatted(req.getPickedQty(), remaining));
    }

    StockDtos.OutboundRequest outbound = new StockDtos.OutboundRequest();
    outbound.setItemId(task.getItemId());
    outbound.setBatchNo(req.getBatchNo());
    outbound.setSn(req.getSn());
    outbound.setLocationId(task.getLocationId());
    outbound.setQty(req.getPickedQty());
    outbound.setRefOrderId(task.getOrderId());
    outbound.setRefOperationPlanId(task.getOperationPlanId());
    outbound.setRemark(req.getRemark());
    stockService.outbound(outbound);

    BigDecimal newPicked = picked.add(req.getPickedQty());
    task.setPickedQty(newPicked);
    boolean allPicked = newPicked.compareTo(task.getRequiredQty()) >= 0;
    String toStatus = allPicked ? STATUS_COMPLETED : STATUS_PARTIAL;
    task.setStatus(toStatus);
    task.setCheckedAt(new Date());
    task.setUpdatedAt(new Date());
    pickTaskMapper.updateById(task);
    auditLogService.recordTransition(
        BIZ_TYPE, pickTaskId, "PICK", fromStatus, toStatus, "本次领料=" + req.getPickedQty());
    log.info(
        "[MES 领料] 登记领料 id={} 本次={} 累计={}/{} 状态={}",
        pickTaskId,
        req.getPickedQty(),
        newPicked,
        task.getRequiredQty(),
        toStatus);
  }

  /**
   * 齐套校验：检查工单下所有领料任务是否都已领足。
   *
   * <p>校验时把每条任务的缺口写回 {@code checked_at}，便于车间看板显示「上次校验时间」。
   *
   * @param orderId 工单ID
   * @return 齐套校验结果
   */
  public PickTaskDtos.KittingCheckResponse checkKitting(Long orderId) {
    orderService.requireOrder(orderId);
    List<MesPickTaskEntity> tasks = listByOrder(orderId);

    List<PickTaskDtos.ShortageItem> shortages = new ArrayList<>();
    for (MesPickTaskEntity task : tasks) {
      if (STATUS_CANCELLED.equals(task.getStatus())) {
        continue;
      }
      BigDecimal gap = task.getRequiredQty().subtract(nvl(task.getPickedQty()));
      if (gap.compareTo(BigDecimal.ZERO) > 0) {
        PickTaskDtos.ShortageItem shortage = new PickTaskDtos.ShortageItem();
        shortage.setPickTaskId(task.getId());
        shortage.setItemId(task.getItemId());
        shortage.setRequiredQty(task.getRequiredQty());
        shortage.setPickedQty(nvl(task.getPickedQty()));
        shortage.setGapQty(gap);
        shortages.add(shortage);
      }
    }

    if (!shortages.isEmpty()) {
      Date checkedAt = new Date();
      for (MesPickTaskEntity task : tasks) {
        task.setCheckedAt(checkedAt);
        pickTaskMapper.updateById(task);
      }
    }

    PickTaskDtos.KittingCheckResponse resp = new PickTaskDtos.KittingCheckResponse();
    resp.setOrderId(orderId);
    resp.setPassed(shortages.isEmpty());
    resp.setShortageCount(shortages.size());
    resp.setShortages(shortages);
    resp.setCheckedAt(new Date());
    log.info("[MES 领料] 齐套校验 工单={} 通过={} 缺料项={}", orderId, shortages.isEmpty(), shortages.size());
    return resp;
  }

  /**
   * 取消领料任务。
   *
   * @param pickTaskId 领料任务ID
   */
  @Transactional
  public void cancel(Long pickTaskId) {
    MesPickTaskEntity task = requireTask(pickTaskId);
    if (STATUS_COMPLETED.equals(task.getStatus())) {
      throw BusinessException.badRequest("已齐套的领料任务不能取消");
    }
    if (STATUS_CANCELLED.equals(task.getStatus())) {
      throw BusinessException.badRequest("领料任务已取消");
    }
    String from = task.getStatus();
    task.setStatus(STATUS_CANCELLED);
    task.setUpdatedAt(new Date());
    pickTaskMapper.updateById(task);
    auditLogService.recordTransition(BIZ_TYPE, pickTaskId, "CANCEL", from, STATUS_CANCELLED, null);
    log.info("[MES 领料] 取消领料任务 id={}", pickTaskId);
  }

  /**
   * 查工单下的全部领料任务。
   *
   * @param orderId 工单ID
   * @return 领料任务列表
   */
  public List<MesPickTaskEntity> listByOrder(Long orderId) {
    LambdaQueryWrapper<MesPickTaskEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesPickTaskEntity::getOrderId, orderId);
    wrapper.orderByAsc(MesPickTaskEntity::getId);
    return pickTaskMapper.selectList(wrapper);
  }

  /**
   * 查工单下仍缺料的领料任务，供派工前拦截。
   *
   * @param orderId 工单ID
   * @return 缺料任务列表，齐套时返回空列表
   */
  public List<MesPickTaskEntity> listShortageByOrder(Long orderId) {
    return listByOrder(orderId).stream()
        .filter(t -> !STATUS_CANCELLED.equals(t.getStatus()))
        .filter(t -> nvl(t.getPickedQty()).compareTo(t.getRequiredQty()) < 0)
        .toList();
  }

  /** 取领料任务，不存在或跨工厂抛 404。 */
  private MesPickTaskEntity requireTask(Long pickTaskId) {
    MesPickTaskEntity task = pickTaskMapper.selectById(pickTaskId);
    if (task == null
        || !Objects.equals(task.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("领料任务不存在");
    }
    return task;
  }

  /** 空值兜底为 0。 */
  private BigDecimal nvl(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }
}
