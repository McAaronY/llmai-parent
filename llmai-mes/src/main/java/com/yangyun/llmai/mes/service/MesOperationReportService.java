package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.MesNonconformEntity;
import com.yangyun.llmai.common.db.entity.mes.MesOperationPlanEntity;
import com.yangyun.llmai.common.db.entity.mes.MesOperationReportEntity;
import com.yangyun.llmai.common.db.entity.mes.MesProductionOrderEntity;
import com.yangyun.llmai.common.db.entity.mes.MesStockTransactionEntity;
import com.yangyun.llmai.common.db.entity.mes.MesWorkCardEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesNonconformMapper;
import com.yangyun.llmai.common.db.mapper.mes.MesOperationPlanMapper;
import com.yangyun.llmai.common.db.mapper.mes.MesOperationReportMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.dto.OperationReportDtos;
import com.yangyun.llmai.mes.dto.ProductionOrderDtos;
import com.yangyun.llmai.mes.dto.StockDtos;
import com.yangyun.llmai.mes.statemachine.OperationPlanStatus;
import com.yangyun.llmai.mes.statemachine.ProductionOrderStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 工序报工服务：整个执行闭环的核心。
 *
 * <p>依据设计文档 §3.3「执行流程」与原则 3「线边库与追溯」，一次报工要在**同一事务**内完成五件事：
 *
 * <ol>
 *   <li>写报工记录（人工与机器人共用，靠 {@code execSource} 区分）；
 *   <li>写不良明细（不良必须落到明细行，不能只有一个总数）；
 *   <li>倒冲扣料：写库存流水 + 扣余额；
 *   <li>回写工序计划的合格/不良/返工累计与状态；
 *   <li>生成追溯关系（投入批次 → 产出批次）。
 * </ol>
 *
 * <p>任一步失败整个事务回滚，绝不允许「报了工但没扣料」或「扣了料但追溯链路断了」。
 *
 * <h3>幂等</h3>
 *
 * <p>机器人可能重推同一任务号，{@code robotTaskId} 上有唯一索引。本服务在插入前先查一次， 命中则直接返回已有记录，
 * 让机器人重试变成无害操作；即使并发穿透，唯一索引也会让第二次插入失败回滚。
 *
 * <h3>报工不可删</h3>
 *
 * <p>只能 {@link #reverse} 冲销（文档 §4.4「禁止物理删除」）。冲销会把库存加回去、把工序累计减回去， 原记录置为 {@code REVERSED} 留痕，不删除。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MesOperationReportService {

  /** 审计日志业务类型。 */
  private static final String BIZ_TYPE = "OPERATION_REPORT";

  /** 执行来源：人工扫码。 */
  private static final String EXEC_SOURCE_MANUAL = "MANUAL";

  /** 执行来源：机器人推送。 */
  private static final String EXEC_SOURCE_ROBOT = "ROBOT";

  /** 执行来源：设备直连。 */
  private static final String EXEC_SOURCE_PLC = "PLC";

  /** 状态：已确认。 */
  private static final String STATUS_CONFIRMED = "CONFIRMED";

  /** 状态：已冲销。 */
  private static final String STATUS_REVERSED = "REVERSED";

  /** 不良状态：待处理。 */
  private static final String NONCONFORM_STATUS_OPEN = "OPEN";

  /** 不良状态：已关闭。 */
  private static final String NONCONFORM_STATUS_CLOSED = "CLOSED";

  /** 追溯对象类型：批次。 */
  private static final String TRACE_TYPE_BATCH = "BATCH";

  /** 追溯对象类型：序列号。 */
  private static final String TRACE_TYPE_SN = "SN";

  /** 报工单号时间格式。 */
  private static final DateTimeFormatter REPORT_NO_TIME =
      DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

  /** 报工单号随机后缀上界。 */
  private static final int REPORT_NO_RANDOM_BOUND = 100000;

  /** 不良明细数量上限，防批量攻击。 */
  private static final int MAX_NONCONFORM_SIZE = 100;

  private final MesOperationReportMapper reportMapper;
  private final MesOperationPlanMapper operationPlanMapper;
  private final MesNonconformMapper nonconformMapper;
  private final MesProductionOrderService orderService;
  private final MesStockService stockService;
  private final MesTraceService traceService;
  private final MesWorkCardService workCardService;
  private final MesAuditLogService auditLogService;

  /**
   * 报工：单事务内完成写报工、写不良、扣料、回写工序、生成追溯。
   *
   * @param req 报工请求
   * @return 新建报工记录ID
   */
  @Transactional
  public Long create(OperationReportDtos.CreateReportRequest req) {
    // 先做全部纯入参校验，再碰数据库：校验失败快速失败，不浪费一次查询
    validateQuantities(req);
    requireExecSourceConsistent(req);
    validateNonconformTotal(req);

    // 机器人重推同一任务号时直接返回已有记录，让重试无害
    if (isNotBlank(req.getRobotTaskId())) {
      MesOperationReportEntity existing = findByRobotTaskId(req.getRobotTaskId());
      if (existing != null) {
        log.warn(
            "[MES 报工] 机器人任务号重复，返回已有报工 id={} robotTaskId={}",
            existing.getId(),
            req.getRobotTaskId());
        return existing.getId();
      }
    }

    MesProductionOrderEntity order = orderService.requireOrder(req.getOrderId());
    requireOrderReportable(order);
    MesOperationPlanEntity plan = requirePlanInOrder(req.getOperationPlanId(), req.getOrderId());
    requirePlanReportable(plan);

    MesWorkCardEntity card = resolveWorkCard(req);
    MesOperationReportEntity report = buildReport(req, plan, card);
    reportMapper.insert(report);

    // mes_operation_report 没有 item_id 列，不良与追溯都要用物料，统一从工单的产出物料取
    Long itemId = order.getItemId();
    writeNonconforms(req, report, itemId);
    backflush(req, report, plan);
    writeBackProgress(report, plan, order);
    writeTraceRelation(report, plan, card);

    auditLogService.record(
        BIZ_TYPE,
        report.getId(),
        "REPORT",
        "合格=%s 不良=%s 来源=%s"
            .formatted(report.getQtyOk(), report.getQtyNg(), report.getExecSource()));
    log.info(
        "[MES 报工] 报工 id={} reportNo={} 工单={} 工序={} 合格={} 不良={}",
        report.getId(),
        report.getReportNo(),
        report.getOrderId(),
        plan.getOpSeq(),
        report.getQtyOk(),
        report.getQtyNg());
    return report.getId();
  }

  /**
   * 冲销报工：库存加回、工序累计减回、原记录置为已冲销。
   *
   * <p>不删除原记录（文档 §4.4）。冲销后的报工不能再被冲销，避免来回震荡把账搞乱。
   *
   * @param id 报工ID
   * @param req 冲销请求
   */
  @Transactional
  public void reverse(Long id, OperationReportDtos.ReverseRequest req) {
    MesOperationReportEntity report = requireReport(id);
    if (STATUS_REVERSED.equals(report.getStatus())) {
      throw BusinessException.badRequest("该报工已冲销，不能重复冲销");
    }

    // 1. 库存加回：逐条反向冲销倒冲流水
    reverseBackflush(report);

    // 2. 不良明细一并作废，留着会让不良率虚高
    closeNonconforms(id, req.getReason());

    // 3. 工序累计减回
    MesOperationPlanEntity plan = operationPlanMapper.selectById(report.getOperationPlanId());
    if (plan != null) {
      plan.setQtyOk(subtract(plan.getQtyOk(), report.getQtyOk()));
      plan.setQtyNg(subtract(plan.getQtyNg(), report.getQtyNg()));
      plan.setQtyRework(subtract(plan.getQtyRework(), report.getQtyRework()));
      plan.setUpdatedAt(new Date());
      operationPlanMapper.updateById(plan);
    }

    report.setStatus(STATUS_REVERSED);
    report.setRemark("冲销原因：" + req.getReason());
    report.setUpdatedAt(new Date());
    reportMapper.updateById(report);

    auditLogService.record(BIZ_TYPE, id, "REVERSE", req.getReason());
    log.info("[MES 报工] 冲销报工 id={} 原因={}", id, req.getReason());
  }

  /**
   * 查询报工详情。
   *
   * @param id 报工ID
   * @return 报工响应
   */
  public OperationReportDtos.ReportResponse getDetail(Long id) {
    return toResponse(requireReport(id));
  }

  /**
   * 分页查询报工记录。
   *
   * @param page 页码
   * @param pageSize 每页条数
   * @param orderId 工单过滤，可为空
   * @param operationPlanId 工序计划过滤，可为空
   * @param execSource 执行来源过滤，可为空
   * @return 分页结果
   */
  public PageResult<OperationReportDtos.ReportResponse> list(
      int page, int pageSize, Long orderId, Long operationPlanId, String execSource) {
    LambdaQueryWrapper<MesOperationReportEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesOperationReportEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(orderId != null, MesOperationReportEntity::getOrderId, orderId);
    wrapper.eq(
        operationPlanId != null, MesOperationReportEntity::getOperationPlanId, operationPlanId);
    wrapper.eq(
        execSource != null && !execSource.isBlank(),
        MesOperationReportEntity::getExecSource,
        execSource);
    wrapper.orderByDesc(MesOperationReportEntity::getId);
    Page<MesOperationReportEntity> result =
        reportMapper.selectPage(
            new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)),
            wrapper);
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /**
   * 查某工序下的有效报工累计，供工序进度核对。
   *
   * @param operationPlanId 工序计划ID
   * @return 有效报工（未冲销）列表
   */
  public List<MesOperationReportEntity> listEffectiveByPlan(Long operationPlanId) {
    LambdaQueryWrapper<MesOperationReportEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesOperationReportEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesOperationReportEntity::getOperationPlanId, operationPlanId);
    wrapper.eq(MesOperationReportEntity::getStatus, STATUS_CONFIRMED);
    return reportMapper.selectList(wrapper);
  }

  /** 数量校验：四项非负，且至少有一项大于 0（否则是空报工）。 */
  private void validateQuantities(OperationReportDtos.CreateReportRequest req) {
    BigDecimal total =
        nvl(req.getQtyOk())
            .add(nvl(req.getQtyNg()))
            .add(nvl(req.getQtyScrap()))
            .add(nvl(req.getQtyRework()));
    if (total.compareTo(BigDecimal.ZERO) <= 0) {
      throw BusinessException.badRequest("合格、不良、报废、返工数量之和必须大于 0");
    }
    if (req.getStartTime() != null
        && req.getEndTime() != null
        && req.getStartTime().after(req.getEndTime())) {
      throw BusinessException.badRequest("加工开始时间不能晚于结束时间");
    }
  }

  /** 执行来源一致性校验：机器人/PLC 必须带工作站与任务号。 */
  private void requireExecSourceConsistent(OperationReportDtos.CreateReportRequest req) {
    boolean automated =
        EXEC_SOURCE_ROBOT.equals(req.getExecSource())
            || EXEC_SOURCE_PLC.equals(req.getExecSource());
    if (!automated) {
      return;
    }
    if (req.getRobotStationId() == null) {
      throw BusinessException.badRequest("执行来源为 %s 时机器人工作站不能为空".formatted(req.getExecSource()));
    }
    if (!isNotBlank(req.getRobotTaskId())) {
      throw BusinessException.badRequest(
          "执行来源为 %s 时机器人任务号不能为空，用于幂等去重".formatted(req.getExecSource()));
    }
  }

  /** 不良明细合计必须等于 {@code qtyNg}，否则不良总数与明细对不上。 */
  private void validateNonconformTotal(OperationReportDtos.CreateReportRequest req) {
    List<OperationReportDtos.NonconformRequest> items = req.getNonconforms();
    BigDecimal qtyNg = nvl(req.getQtyNg());
    if (items == null || items.isEmpty()) {
      if (qtyNg.compareTo(BigDecimal.ZERO) > 0) {
        throw BusinessException.badRequest("不良数量为 %s 时必须提交不良明细".formatted(qtyNg));
      }
      return;
    }
    if (items.size() > MAX_NONCONFORM_SIZE) {
      throw BusinessException.badRequest("不良明细数不能超过 %s".formatted(MAX_NONCONFORM_SIZE));
    }
    BigDecimal sum =
        items.stream().map(i -> nvl(i.getQty())).reduce(BigDecimal.ZERO, BigDecimal::add);
    if (sum.compareTo(qtyNg) != 0) {
      throw BusinessException.badRequest("不良明细合计 %s 与不良数量 %s 不一致".formatted(sum, qtyNg));
    }
  }

  /** 校验工单状态允许报工：已下达或生产中。 */
  private void requireOrderReportable(MesProductionOrderEntity order) {
    ProductionOrderStatus status = ProductionOrderStatus.of(order.getStatus());
    if (status != ProductionOrderStatus.RELEASED && status != ProductionOrderStatus.IN_PROGRESS) {
      throw BusinessException.badRequest("工单状态 %s 不允许报工".formatted(status.name()));
    }
  }

  /** 校验工序计划属于该工单。 */
  private MesOperationPlanEntity requirePlanInOrder(Long planId, Long orderId) {
    MesOperationPlanEntity plan = operationPlanMapper.selectById(planId);
    if (plan == null
        || !Objects.equals(plan.getFactoryId(), MesFactoryContext.currentFactoryId())
        || !Objects.equals(plan.getOrderId(), orderId)) {
      throw BusinessException.badRequest("工序计划不存在或不属于该工单");
    }
    return plan;
  }

  /** 校验工序状态允许报工：已派工或生产中。 */
  private void requirePlanReportable(MesOperationPlanEntity plan) {
    OperationPlanStatus status = OperationPlanStatus.of(plan.getStatus());
    if (status != OperationPlanStatus.DISPATCHED && status != OperationPlanStatus.IN_PROGRESS) {
      throw BusinessException.badRequest("工序状态 %s 不允许报工，需先派工".formatted(status.name()));
    }
  }

  /** 解析流转卡：传了卡号就校验其属于本工单，没传表示纯数量报工。 */
  private MesWorkCardEntity resolveWorkCard(OperationReportDtos.CreateReportRequest req) {
    if (req.getWorkCardId() == null) {
      return null;
    }
    MesWorkCardEntity card = workCardService.getById(req.getWorkCardId());
    if (!Objects.equals(card.getOrderId(), req.getOrderId())) {
      throw BusinessException.badRequest("流转卡不属于该工单");
    }
    return card;
  }

  /** 构造报工实体。 */
  private MesOperationReportEntity buildReport(
      OperationReportDtos.CreateReportRequest req,
      MesOperationPlanEntity plan,
      MesWorkCardEntity card) {
    MesOperationReportEntity report = new MesOperationReportEntity();
    report.setTenantId(MesFactoryContext.currentTenantId());
    report.setFactoryId(MesFactoryContext.currentFactoryId());
    report.setReportNo(generateReportNo());
    report.setOrderId(req.getOrderId());
    report.setOperationPlanId(req.getOperationPlanId());
    report.setWorkCardId(req.getWorkCardId());
    report.setWorkCenterId(
        req.getWorkCenterId() != null ? req.getWorkCenterId() : plan.getWorkCenterId());
    report.setOperatorId(req.getOperatorId());
    report.setRobotStationId(req.getRobotStationId());
    report.setExecSource(req.getExecSource());
    report.setQtyOk(nvl(req.getQtyOk()));
    report.setQtyNg(nvl(req.getQtyNg()));
    report.setQtyScrap(nvl(req.getQtyScrap()));
    report.setQtyRework(nvl(req.getQtyRework()));
    report.setLaborMinutes(req.getLaborMinutes());
    report.setMachineMinutes(req.getMachineMinutes());
    report.setStartTime(req.getStartTime());
    report.setEndTime(req.getEndTime());
    report.setRobotTaskId(req.getRobotTaskId());
    report.setRobotProgramVersion(req.getRobotProgramVersion());
    report.setParamSnapshot(req.getParamSnapshot());
    report.setStatus(STATUS_CONFIRMED);
    report.setRemark(req.getRemark());
    report.setIsDeleted(0);
    report.setVersionNo(0);
    return report;
  }

  /** 写不良明细。 */
  private void writeNonconforms(
      OperationReportDtos.CreateReportRequest req, MesOperationReportEntity report, Long itemId) {
    if (req.getNonconforms() == null) {
      return;
    }
    for (OperationReportDtos.NonconformRequest item : req.getNonconforms()) {
      MesNonconformEntity entity = new MesNonconformEntity();
      entity.setTenantId(MesFactoryContext.currentTenantId());
      entity.setFactoryId(MesFactoryContext.currentFactoryId());
      entity.setReportId(report.getId());
      entity.setOrderId(report.getOrderId());
      entity.setWorkCardId(report.getWorkCardId());
      entity.setItemId(itemId);
      entity.setBatchNo(item.getBatchNo());
      entity.setSn(item.getSn());
      entity.setDefectCode(item.getDefectCode());
      entity.setDefectDesc(item.getDefectDesc());
      entity.setQty(item.getQty());
      entity.setStatus(NONCONFORM_STATUS_OPEN);
      entity.setRemark(item.getRemark());
      entity.setIsDeleted(0);
      entity.setVersionNo(0);
      nonconformMapper.insert(entity);
    }
  }

  /** 倒冲扣料：逐条走出库流水，与报工同事务。 */
  private void backflush(
      OperationReportDtos.CreateReportRequest req,
      MesOperationReportEntity report,
      MesOperationPlanEntity plan) {
    if (req.getBackflushes() == null) {
      return;
    }
    for (OperationReportDtos.BackflushRequest item : req.getBackflushes()) {
      StockDtos.OutboundRequest outbound = new StockDtos.OutboundRequest();
      outbound.setItemId(item.getItemId());
      outbound.setBatchNo(item.getBatchNo());
      outbound.setSn(item.getSn());
      outbound.setLocationId(item.getLocationId());
      outbound.setQty(item.getQty());
      outbound.setRefOrderId(report.getOrderId());
      outbound.setRefOperationPlanId(plan.getId());
      outbound.setRefReportId(report.getId());
      outbound.setRemark(item.getRemark() == null ? "报工倒冲" : item.getRemark());
      stockService.outbound(outbound);
    }
  }

  /** 回写工序累计与状态，并同步工单的实际起止时间。 */
  private void writeBackProgress(
      MesOperationReportEntity report,
      MesOperationPlanEntity plan,
      MesProductionOrderEntity order) {
    plan.setQtyOk(add(plan.getQtyOk(), report.getQtyOk()));
    plan.setQtyNg(add(plan.getQtyNg(), report.getQtyNg()));
    plan.setQtyRework(add(plan.getQtyRework(), report.getQtyRework()));
    plan.setStatus(OperationPlanStatus.IN_PROGRESS.name());
    plan.setUpdatedAt(new Date());
    operationPlanMapper.updateById(plan);

    orderService.markActualStartIfNeeded(report.getOrderId(), report.getStartTime());

    // 首次报工把工单从已下达推进到生产中，让看板状态与现场一致
    ProductionOrderStatus orderStatus = ProductionOrderStatus.of(order.getStatus());
    if (orderStatus == ProductionOrderStatus.RELEASED) {
      ProductionOrderDtos.TransitionRequest transition =
          new ProductionOrderDtos.TransitionRequest();
      orderService.start(report.getOrderId(), transition);
    }
  }

  /**
   * 写追溯关系：投入（流转卡的批次/序列号）→ 产出（同批次继续流转）。
   *
   * <p>只有卡上有追溯键时才写，纯数量报工没有追溯对象，写进去反而是脏数据。
   */
  private void writeTraceRelation(
      MesOperationReportEntity report, MesOperationPlanEntity plan, MesWorkCardEntity card) {
    if (card == null) {
      return;
    }
    boolean isSn = isNotBlank(card.getSn());
    String traceType = isSn ? TRACE_TYPE_SN : TRACE_TYPE_BATCH;
    String traceKey = isSn ? card.getSn() : card.getBatchNo();
    if (!isNotBlank(traceKey)) {
      return;
    }
    traceService.recordRelation(
        traceType,
        traceKey,
        traceType,
        traceKey,
        report.getOrderId(),
        plan.getId(),
        card.getId(),
        report.getExecSource(),
        report.getRobotStationId(),
        report.getRobotProgramVersion(),
        report.getQtyOk().add(report.getQtyNg()),
        report.getStartTime());
  }

  /**
   * 冲销时把倒冲出去的料加回库存。
   *
   * <p>按 {@code refReportId} 找到当时的倒冲流水，逐条走入库； 找不到流水说明当时没有倒冲，无需加回。
   */
  private void reverseBackflush(MesOperationReportEntity report) {
    for (MesStockTransactionEntity trans :
        stockService.listTransactionsByReportId(report.getId())) {
      if (!MesStockService.TRANS_TYPE_BACKFLUSH.equals(trans.getTransType())) {
        continue;
      }
      if (trans.getToLocationId() == null) {
        continue;
      }
      StockDtos.InboundRequest inbound = new StockDtos.InboundRequest();
      inbound.setItemId(trans.getItemId());
      inbound.setBatchNo(trans.getBatchNo());
      inbound.setSn(trans.getSn());
      inbound.setLocationId(trans.getToLocationId());
      inbound.setQty(trans.getQty().abs());
      inbound.setRemark("报工冲销回库：" + report.getReportNo());
      stockService.inbound(inbound);
    }
  }

  /**
   * 作废某条报工下的全部不良明细。
   *
   * <p>逐条 {@code updateById} 而不是一条 {@code UPDATE ... WHERE report_id = ?}：
   * 批量条数受报工不良明细上限（100）约束，不会形成大事务； 而逐条更新让每条记录都能单独写审计与时间戳。
   *
   * @param reportId 报工ID
   * @param reason 冲销原因，写进备注便于事后追溯
   */
  private void closeNonconforms(Long reportId, String reason) {
    LambdaQueryWrapper<MesNonconformEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesNonconformEntity::getReportId, reportId);
    wrapper.eq(MesNonconformEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    List<MesNonconformEntity> records = nonconformMapper.selectList(wrapper);
    for (MesNonconformEntity record : records) {
      if (NONCONFORM_STATUS_CLOSED.equals(record.getStatus())) {
        continue;
      }
      record.setStatus(NONCONFORM_STATUS_CLOSED);
      record.setRemark("报工冲销：" + reason);
      record.setUpdatedAt(new Date());
      nonconformMapper.updateById(record);
    }
  }

  /** 按机器人任务号查已有报工，用于幂等。 */
  private MesOperationReportEntity findByRobotTaskId(String robotTaskId) {
    LambdaQueryWrapper<MesOperationReportEntity> wrapper = new LambdaQueryWrapper<>();
    wrapper.eq(MesOperationReportEntity::getFactoryId, MesFactoryContext.currentFactoryId());
    wrapper.eq(MesOperationReportEntity::getRobotTaskId, robotTaskId);
    return reportMapper.selectOne(wrapper);
  }

  /** 取报工记录，不存在或跨工厂抛 404。 */
  private MesOperationReportEntity requireReport(Long id) {
    MesOperationReportEntity report = reportMapper.selectById(id);
    if (report == null
        || !Objects.equals(report.getFactoryId(), MesFactoryContext.currentFactoryId())) {
      throw BusinessException.notFound("报工记录不存在");
    }
    return report;
  }

  /** 生成报工单号：{@code RP + 时间戳 + 5 位随机}。 */
  private String generateReportNo() {
    String time = LocalDateTime.now().format(REPORT_NO_TIME);
    int random = ThreadLocalRandom.current().nextInt(REPORT_NO_RANDOM_BOUND);
    return "RP%s%05d".formatted(time, random);
  }

  /** 加法，空值当 0。 */
  private BigDecimal add(BigDecimal a, BigDecimal b) {
    return nvl(a).add(nvl(b));
  }

  /** 减法，结果不小于 0：累计值不应因冲销变负。 */
  private BigDecimal subtract(BigDecimal a, BigDecimal b) {
    BigDecimal result = nvl(a).subtract(nvl(b));
    return result.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : result;
  }

  /** 空值兜底。 */
  private BigDecimal nvl(BigDecimal value) {
    return value == null ? BigDecimal.ZERO : value;
  }

  /** 字符串非空白判断。 */
  private boolean isNotBlank(String value) {
    return value != null && !value.isBlank();
  }

  /** 实体转响应。 */
  private OperationReportDtos.ReportResponse toResponse(MesOperationReportEntity e) {
    OperationReportDtos.ReportResponse resp = new OperationReportDtos.ReportResponse();
    resp.setId(e.getId());
    resp.setReportNo(e.getReportNo());
    resp.setOrderId(e.getOrderId());
    resp.setOperationPlanId(e.getOperationPlanId());
    resp.setWorkCardId(e.getWorkCardId());
    resp.setWorkCenterId(e.getWorkCenterId());
    resp.setOperatorId(e.getOperatorId());
    resp.setRobotStationId(e.getRobotStationId());
    resp.setExecSource(e.getExecSource());
    resp.setQtyOk(e.getQtyOk());
    resp.setQtyNg(e.getQtyNg());
    resp.setQtyScrap(e.getQtyScrap());
    resp.setQtyRework(e.getQtyRework());
    resp.setLaborMinutes(e.getLaborMinutes());
    resp.setMachineMinutes(e.getMachineMinutes());
    resp.setStartTime(e.getStartTime());
    resp.setEndTime(e.getEndTime());
    resp.setRobotTaskId(e.getRobotTaskId());
    resp.setRobotProgramVersion(e.getRobotProgramVersion());
    resp.setParamSnapshot(e.getParamSnapshot());
    resp.setStatus(e.getStatus());
    resp.setRemark(e.getRemark());
    resp.setCreatedAt(e.getCreatedAt());
    return resp;
  }
}
