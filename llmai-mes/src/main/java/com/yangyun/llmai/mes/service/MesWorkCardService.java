package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesOperationPlanEntity;
import com.yangyun.llmai.common.db.entity.mes.MesProductionOrderEntity;
import com.yangyun.llmai.common.db.entity.mes.MesWorkCardEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesWorkCardMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.WorkCardDtos;
import com.yangyun.llmai.mes.port.ItemQueryPort;
import com.yangyun.llmai.mes.statemachine.MesStateMachines;
import com.yangyun.llmai.mes.statemachine.WorkCardStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 流转卡服务：制卡、扫码进出站、冻结、报废。
 *
 * <p>依据设计文档 §3.3「执行流程」，流转卡是工序之间流转的凭证： 进站（{@link #scanIn}）把卡从待加工推进到在制并记录当前工序， 出站（{@link
 * #scanOut}）把卡推进到待检或直接完工，两张卡之间的衔接由报工与追溯关系补全。
 *
 * <p><b>卡号与批次/序列号</b>：按物料的 {@code traceType} 决定卡上填批次还是序列号—— {@code BATCH} 只填 {@code batchNo}，{@code
 * SN} 只填 {@code sn}，{@code NONE} 两者都不填。 混填会让追溯查询出现半截链路。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesWorkCardService {

  /** 审计日志业务类型。 */
  private static final String BIZ_TYPE = "WORK_CARD";

  /** 追溯粒度：按批次。 */
  private static final String TRACE_BATCH = "BATCH";

  /** 追溯粒度：按序列号。 */
  private static final String TRACE_SN = "SN";

  /** 卡号时间部分格式。 */
  private static final DateTimeFormatter CARD_NO_TIME =
      DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

  /** 卡号随机后缀上界：同秒批量制卡时靠随机数错开，唯一索引兜底。 */
  private static final int CARD_NO_RANDOM_BOUND = 100000;

  /** 单次拆卡张数上限：防止一次请求建出上万张卡撑爆事务。 */
  public static final int MAX_SPLIT_COUNT = 500;

  private final MesWorkCardMapper workCardMapper;
  private final MesProductionOrderService orderService;
  private final ItemQueryPort itemQueryPort;
  private final MesAuditLogService auditLogService;

  /**
   * 制卡。
   *
   * @param req 制卡请求
   * @return 新建流转卡ID
   */
  @Transactional
  public Long create(WorkCardDtos.CreateCardRequest req) {
    MesProductionOrderEntity order = orderService.requireOrder(req.getOrderId());
    requireOrderReleasable(order);
    itemQueryPort.requireActiveItem(req.getItemId());

    MesWorkCardEntity card = new MesWorkCardEntity();
    card.setTenantId(MesFactoryContext.currentTenantId());
    card.setFactoryId(MesFactoryContext.currentFactoryId());
    card.setCardNo(resolveCardNo(req.getCardNo()));
    card.setOrderId(req.getOrderId());
    card.setItemId(req.getItemId());
    card.setQty(req.getQty());
    applyTraceKeys(card, req.getBatchNo(), req.getSn(), req.getItemId());
    card.setStatus(WorkCardStatus.PENDING.name());
    card.setRemark(req.getRemark());
    card.setIsDeleted(0);
    card.setVersionNo(0);
    workCardMapper.insert(card);
    auditLogService.record(BIZ_TYPE, card.getId(), "CREATE", "卡号=" + card.getCardNo());
    log.info(
        "[MES 流转卡] 制卡 id={} cardNo={} 工单={}", card.getId(), card.getCardNo(), req.getOrderId());
    return card.getId();
  }

  /**
   * 批量制卡：把一个批次按 {@code splitCount} 拆成多张卡。
   *
   * <p>最后一张卡承担除不尽的余数，保证拆卡后总量与入参 {@code totalQty} 严格相等， 不丢量也不多量。
   *
   * @param req 批量制卡请求
   * @return 新建流转卡ID列表
   */
  @Transactional
  public List<Long> batchCreate(WorkCardDtos.BatchCreateRequest req) {
    if (req.getSplitCount() > MAX_SPLIT_COUNT) {
      throw BusinessException.badRequest("单次拆卡张数不能超过 %s".formatted(MAX_SPLIT_COUNT));
    }
    MesProductionOrderEntity order = orderService.requireOrder(req.getOrderId());
    requireOrderReleasable(order);
    itemQueryPort.requireActiveItem(req.getItemId());

    BigDecimal perCard =
        req.getTotalQty().divide(BigDecimal.valueOf(req.getSplitCount()), 3, RoundingMode.DOWN);
    if (perCard.compareTo(BigDecimal.ZERO) <= 0) {
      throw BusinessException.badRequest("总数量除以拆卡张数后每卡数量不足 0.001，请减少张数");
    }

    List<Long> ids = new ArrayList<>(req.getSplitCount());
    for (int i = 0; i < req.getSplitCount(); i++) {
      boolean isLast = i == req.getSplitCount() - 1;
      BigDecimal qty =
          isLast ? req.getTotalQty().subtract(perCard.multiply(BigDecimal.valueOf(i))) : perCard;
      if (qty.compareTo(BigDecimal.ZERO) <= 0) {
        throw BusinessException.badRequest("拆卡数量计算异常，请检查总数量与张数");
      }

      MesWorkCardEntity card = new MesWorkCardEntity();
      card.setTenantId(MesFactoryContext.currentTenantId());
      card.setFactoryId(MesFactoryContext.currentFactoryId());
      card.setCardNo(generateCardNo());
      card.setOrderId(req.getOrderId());
      card.setItemId(req.getItemId());
      card.setQty(qty);
      // 同批拆卡共用批次号，序列号粒度不支持批量拆卡
      applyTraceKeys(card, req.getBatchNo(), null, req.getItemId());
      card.setStatus(WorkCardStatus.PENDING.name());
      card.setRemark(req.getRemark());
      card.setIsDeleted(0);
      card.setVersionNo(0);
      workCardMapper.insert(card);
      ids.add(card.getId());
    }
    auditLogService.record(BIZ_TYPE, ids.get(0), "BATCH_CREATE", "拆卡张数=" + req.getSplitCount());
    log.info(
        "[MES 流转卡] 批量制卡 工单={} 张数={} 总量={}",
        req.getOrderId(),
        req.getSplitCount(),
        req.getTotalQty());
    return ids;
  }

  /**
   * 扫码进站：待加工 → 在制，记录当前工序与工作中心。
   *
   * @param req 扫码请求
   */
  @Transactional
  public void scanIn(WorkCardDtos.ScanRequest req) {
    MesWorkCardEntity card = requireCardByNo(req.getCardNo());
    if (WorkCardStatus.COMPLETED.name().equals(card.getStatus())) {
      throw BusinessException.badRequest("流转卡已完工，不能进站");
    }
    /*
      冻结态必须在这里显式拦：状态机里 FROZEN → IN_PROGRESS 这条边是给
      unfreeze 用的（解冻走同一条迁移），若不在入口拦，冻结卡能直接扫码进站，
      冻结就形同虚设——与服务注释「冻结期间不可进出站」相矛盾。
    */
    if (WorkCardStatus.FROZEN.name().equals(card.getStatus())) {
      throw BusinessException.badRequest("流转卡已冻结，请先解冻后再进站");
    }
    requireFirstOperation(card);

    MesOperationPlanEntity firstOp =
        requireOperationBySeq(card.getOrderId(), card.getCurrentOpSeq());
    WorkCardStatus from = WorkCardStatus.of(card.getStatus());
    WorkCardStatus to =
        MesStateMachines.WORK_CARD.requireTransition(from, WorkCardStatus.IN_PROGRESS);

    card.setStatus(to.name());
    card.setWorkCenterId(req.getWorkCenterId());
    card.setCurrentOpSeq(firstOp.getOpSeq());
    card.setLastScanAt(new Date());
    card.setRemark(req.getRemark());
    card.setUpdatedAt(new Date());
    workCardMapper.updateById(card);
    auditLogService.recordTransition(
        BIZ_TYPE, card.getId(), "SCAN_IN", from.name(), to.name(), "工序序号=" + firstOp.getOpSeq());
    log.info(
        "[MES 流转卡] 进站 cardNo={} 工序={} 工作中心={}",
        card.getCardNo(),
        firstOp.getOpSeq(),
        req.getWorkCenterId());
  }

  /**
   * 扫码出站：在制 → 待检（该工序需质检）或直接进入下一工序。
   *
   * <p>末道工序出站直接置为 {@code COMPLETED}；非末道工序推进 {@code currentOpSeq} 后回到在制。 出站本身不做库存扣减，扣料在报工环节统一处理，
   * 避免扫码与报工两处各扣一次。
   *
   * @param req 扫码请求
   */
  @Transactional
  public void scanOut(WorkCardDtos.ScanRequest req) {
    MesWorkCardEntity card = requireCardByNo(req.getCardNo());
    WorkCardStatus from = WorkCardStatus.of(card.getStatus());
    if (from != WorkCardStatus.IN_PROGRESS) {
      throw BusinessException.badRequest("流转卡当前状态 %s 不是生产中，不能出站".formatted(from.name()));
    }
    requireCurrentOperation(card);

    List<MesOperationPlanEntity> operations = orderService.listOperations(card.getOrderId());
    MesOperationPlanEntity current =
        requireOperationBySeq(card.getOrderId(), card.getCurrentOpSeq());
    MesOperationPlanEntity next = findNextOperation(operations, current.getOpSeq());

    card.setWorkCenterId(req.getWorkCenterId());
    card.setLastScanAt(new Date());
    card.setRemark(req.getRemark());
    card.setUpdatedAt(new Date());

    if (next == null) {
      // 末道工序：直接完工，不再登记迁移，因为 COMPLETED 在状态机里由业务判定
      card.setStatus(WorkCardStatus.COMPLETED.name());
      auditLogService.record(BIZ_TYPE, card.getId(), "SCAN_OUT", "末道工序出站，流转卡完工");
      orderService.markActualEnd(card.getOrderId(), new Date());
    } else {
      /*
        中间工序出站只推进工序序号，状态仍为 IN_PROGRESS。
        这里不能走状态机迁移校验：状态机不允许 IN_PROGRESS → IN_PROGRESS 自环
        （该自环会让「多工序流转卡无法推进到第二道工序」），
        而「非在制不得出站」已在方法开头用 from != IN_PROGRESS 拦住。
      */
      card.setStatus(WorkCardStatus.IN_PROGRESS.name());
      card.setCurrentOpSeq(next.getOpSeq());
      auditLogService.record(BIZ_TYPE, card.getId(), "SCAN_OUT", "推进到工序序号=" + next.getOpSeq());
    }
    workCardMapper.updateById(card);
    log.info(
        "[MES 流转卡] 出站 cardNo={} 当前工序={} 状态={}",
        card.getCardNo(),
        current.getOpSeq(),
        card.getStatus());
  }

  /**
   * 冻结流转卡：质量或设备异常时挂起，冻结期间不可进出站。
   *
   * @param id 流转卡ID
   * @param req 冻结请求
   */
  @Transactional
  public void freeze(Long id, WorkCardDtos.FreezeRequest req) {
    MesWorkCardEntity card = requireCard(id);
    WorkCardStatus from = WorkCardStatus.of(card.getStatus());
    WorkCardStatus to = MesStateMachines.WORK_CARD.requireTransition(from, WorkCardStatus.FROZEN);
    card.setStatus(to.name());
    card.setRemark(req.getReason());
    card.setUpdatedAt(new Date());
    workCardMapper.updateById(card);
    auditLogService.recordTransition(
        BIZ_TYPE, id, "FREEZE", from.name(), to.name(), req.getReason());
    log.info("[MES 流转卡] 冻结 id={} 原因={}", id, req.getReason());
  }

  /**
   * 解冻流转卡：冻结 → 在制，恢复流转。
   *
   * @param id 流转卡ID
   */
  @Transactional
  public void unfreeze(Long id) {
    MesWorkCardEntity card = requireCard(id);
    WorkCardStatus from = WorkCardStatus.of(card.getStatus());
    WorkCardStatus to =
        MesStateMachines.WORK_CARD.requireTransition(from, WorkCardStatus.IN_PROGRESS);
    card.setStatus(to.name());
    card.setUpdatedAt(new Date());
    workCardMapper.updateById(card);
    auditLogService.recordTransition(BIZ_TYPE, id, "UNFREEZE", from.name(), to.name(), null);
    log.info("[MES 流转卡] 解冻 id={}", id);
  }

  /**
   * 报废流转卡：整卡作废。
   *
   * <p>报废是终态。库存侧的物料报废走 {@code MesStockService#scrap}， 本方法只处理在制品卡的作废，两者不混用。
   *
   * @param id 流转卡ID
   * @param req 报废请求
   */
  @Transactional
  public void scrap(Long id, WorkCardDtos.ScrapRequest req) {
    MesWorkCardEntity card = requireCard(id);
    WorkCardStatus from = WorkCardStatus.of(card.getStatus());
    WorkCardStatus to = MesStateMachines.WORK_CARD.requireTransition(from, WorkCardStatus.SCRAPPED);
    card.setStatus(to.name());
    card.setRemark(req.getReason());
    card.setUpdatedAt(new Date());
    workCardMapper.updateById(card);
    auditLogService.recordTransition(
        BIZ_TYPE, id, "SCRAP", from.name(), to.name(), req.getReason());
    log.info("[MES 流转卡] 报废 id={} 原因={}", id, req.getReason());
  }

  /**
   * 按ID查流转卡，不存在或跨工厂抛 404。
   *
   * @param id 流转卡ID
   * @return 流转卡实体
   */
  public MesWorkCardEntity getById(Long id) {
    return requireCard(id);
  }

  /**
   * 按卡号查流转卡。
   *
   * @param cardNo 卡号
   * @return 流转卡实体
   */
  public MesWorkCardEntity requireCardByNo(String cardNo) {
    LambdaQueryWrapper<MesWorkCardEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesWorkCardEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesWorkCardEntity::getCardNo, cardNo);
    MesWorkCardEntity card = workCardMapper.selectOne(wrapper);
    if (card == null) {
      throw BusinessException.notFound("流转卡不存在");
    }
    return card;
  }

  /**
   * 分页查询流转卡。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param orderId 工单过滤，可为空
   * @param status 状态过滤，可为空
   * @param batchNo 批次号精确匹配，可为空
   * @param sn 序列号精确匹配，可为空
   * @return 分页结果
   */
  public PageResult<WorkCardDtos.WorkCardResponse> list(
      int page, int pageSize, Long orderId, String status, String batchNo, String sn) {
    LambdaQueryWrapper<MesWorkCardEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesWorkCardEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(orderId != null, MesWorkCardEntity::getOrderId, orderId);
    wrapper.eq(status != null && !status.isBlank(), MesWorkCardEntity::getStatus, status);
    wrapper.eq(batchNo != null && !batchNo.isBlank(), MesWorkCardEntity::getBatchNo, batchNo);
    wrapper.eq(sn != null && !sn.isBlank(), MesWorkCardEntity::getSn, sn);
    wrapper.orderByDesc(MesWorkCardEntity::getId);
    Page<MesWorkCardEntity> result =
        workCardMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /** 校验工单状态允许制卡：只有已下达或生产中的工单能制卡。 */
  private void requireOrderReleasable(MesProductionOrderEntity order) {
    String status = order.getStatus();
    if (!"RELEASED".equals(status) && !"IN_PROGRESS".equals(status) && !"PAUSED".equals(status)) {
      throw BusinessException.badRequest("工单状态 %s 不允许制卡，需先下达".formatted(status));
    }
  }

  /** 进站前校验工单已有工序计划。 */
  /**
   * 确保流转卡有可用的当前工序，没有则落到工单的第一道工序。
   *
   * <p>新制的卡在 {@code currentOpSeq} 上为空，首次进站必须先定位到首道工序， 否则后续 {@code requireOperationBySeq}
   * 会抛「工序序号为空」—— 也就是说，不在这里补上首序，任何新卡都无法进站。
   *
   * @param card 流转卡实体（就地写入 {@code currentOpSeq}）
   */
  private void requireFirstOperation(MesWorkCardEntity card) {
    List<MesOperationPlanEntity> operations = orderService.listOperations(card.getOrderId());
    if (operations.isEmpty()) {
      throw BusinessException.badRequest("工单没有工序计划，不能进站");
    }
    if (card.getCurrentOpSeq() == null) {
      card.setCurrentOpSeq(operations.get(0).getOpSeq());
    }
  }

  /** 出站前校验卡上有当前工序序号。 */
  private void requireCurrentOperation(MesWorkCardEntity card) {
    if (card.getCurrentOpSeq() == null) {
      throw BusinessException.badRequest("流转卡尚未进站，没有当前工序");
    }
  }

  /** 按工单与工序序号取工序计划，取不到抛 404。 */
  private MesOperationPlanEntity requireOperationBySeq(Long orderId, Integer opSeq) {
    if (opSeq == null) {
      throw BusinessException.badRequest("工序序号为空");
    }
    return orderService.listOperations(orderId).stream()
        .filter(op -> Objects.equals(op.getOpSeq(), opSeq))
        .findFirst()
        .orElseThrow(() -> BusinessException.notFound("工序序号 %s 不存在".formatted(opSeq)));
  }

  /** 找下一道工序，没有则返回 null 表示已是末道。 */
  private MesOperationPlanEntity findNextOperation(
      List<MesOperationPlanEntity> operations, Integer currentSeq) {
    return operations.stream()
        .filter(op -> op.getOpSeq() > currentSeq)
        .min((a, b) -> Integer.compare(a.getOpSeq(), b.getOpSeq()))
        .orElse(null);
  }

  /**
   * 按物料追溯粒度决定卡上填批次还是序列号。
   *
   * @param card 待填的流转卡
   * @param batchNo 批次号
   * @param sn 序列号
   * @param itemId 物料ID
   */
  private void applyTraceKeys(MesWorkCardEntity card, String batchNo, String sn, Long itemId) {
    String traceType = itemQueryPort.getTraceType(itemId);
    if (TRACE_SN.equals(traceType)) {
      if (sn == null || sn.isBlank()) {
        throw BusinessException.badRequest("物料按序列号追溯，制卡必须填序列号");
      }
      card.setSn(sn.trim());
      card.setBatchNo(null);
      return;
    }
    if (TRACE_BATCH.equals(traceType)) {
      if (batchNo == null || batchNo.isBlank()) {
        throw BusinessException.badRequest("物料按批次追溯，制卡必须填批次号");
      }
      card.setBatchNo(batchNo.trim());
      card.setSn(null);
      return;
    }
    // NONE：不参与追溯，批次与序列号都不填
    card.setBatchNo(null);
    card.setSn(null);
  }

  /** 卡号：入参给了就用，否则按规则生成。 */
  private String resolveCardNo(String cardNo) {
    String resolved = (cardNo == null || cardNo.isBlank()) ? generateCardNo() : cardNo.trim();
    requireCardNoAvailable(resolved);
    return resolved;
  }

  /** 生成卡号：{@code WC + 时间戳 + 5 位随机}。 */
  private String generateCardNo() {
    String time = LocalDateTime.now().format(CARD_NO_TIME);
    int random = ThreadLocalRandom.current().nextInt(CARD_NO_RANDOM_BOUND);
    return "WC%s%05d".formatted(time, random);
  }

  /** 校验卡号在本工厂内唯一。 */
  private void requireCardNoAvailable(String cardNo) {
    LambdaQueryWrapper<MesWorkCardEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesWorkCardEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesWorkCardEntity::getCardNo, cardNo);
    if (workCardMapper.selectCount(wrapper) > 0) {
      throw BusinessException.badRequest("流转卡号 %s 已存在".formatted(cardNo));
    }
  }

  /** 取流转卡，不存在或跨工厂抛 404。 */
  private MesWorkCardEntity requireCard(Long id) {
    MesWorkCardEntity card = workCardMapper.selectById(id);
    if (card == null
        || !Objects.equals(card.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("流转卡不存在");
    }
    return card;
  }

  /** 实体转响应。 */
  private WorkCardDtos.WorkCardResponse toResponse(MesWorkCardEntity e) {
    WorkCardDtos.WorkCardResponse resp = new WorkCardDtos.WorkCardResponse();
    resp.setId(e.getId());
    resp.setCardNo(e.getCardNo());
    resp.setOrderId(e.getOrderId());
    resp.setItemId(e.getItemId());
    resp.setQty(e.getQty());
    resp.setBatchNo(e.getBatchNo());
    resp.setSn(e.getSn());
    resp.setCurrentOpSeq(e.getCurrentOpSeq());
    resp.setWorkCenterId(e.getWorkCenterId());
    resp.setStatus(e.getStatus());
    resp.setLastScanAt(e.getLastScanAt());
    resp.setRemark(e.getRemark());
    resp.setCreatedAt(e.getCreatedAt());
    resp.setUpdatedAt(e.getUpdatedAt());
    return resp;
  }
}
