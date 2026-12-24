package com.yangyun.llmai.mes.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.mes.MesOperationPlanEntity;
import com.yangyun.llmai.common.db.entity.mes.MesOperationReportEntity;
import com.yangyun.llmai.common.db.entity.mes.MesProductionOrderEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesNonconformMapper;
import com.yangyun.llmai.common.db.mapper.mes.MesOperationPlanMapper;
import com.yangyun.llmai.common.db.mapper.mes.MesOperationReportMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.converter.OperationReportConverter;
import com.yangyun.llmai.mes.dto.OperationReportDtos;
import com.yangyun.llmai.mes.dto.StockDtos;
import com.yangyun.llmai.mes.statemachine.OperationPlanStatus;
import com.yangyun.llmai.mes.statemachine.ProductionOrderStatus;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/**
 * 报工服务单元测试。
 *
 * <p>报工是整个执行闭环的核心，一次调用要在同一事务内做五件事。本测试锁住其中最容易出错的判定：
 *
 * <ul>
 *   <li>数量校验：四项之和必须大于 0，不良明细合计必须等于不良总数；
 *   <li>执行来源一致性：机器人报工必须带工作站与任务号；
 *   <li>幂等：机器人重推同一任务号不能重复写入；
 *   <li>状态门槛：工单未下达、工序未派工都不能报工。
 * </ul>
 *
 * <p>库存扣减与追溯写入通过 mock 验证「确实被调用」，事务边界由 {@code @Transactional} 保证， 不在此处用单测断言。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("MES 报工服务测试")
class MesOperationReportServiceTest {

  @Mock private MesOperationReportMapper reportMapper;
  @Mock private MesOperationPlanMapper operationPlanMapper;
  @Mock private MesNonconformMapper nonconformMapper;
  @Mock private MesProductionOrderService orderService;
  @Mock private MesStockService stockService;
  @Mock private MesTraceService traceService;
  @Mock private MesWorkCardService workCardService;
  @Mock private MesAuditLogService auditLogService;

  private MesOperationReportService reportService;

  @BeforeEach
  void setUp() {
    // 创建 Converter 实例（MapStruct 生成的实现类）
    OperationReportConverter reportConverter =
        org.mapstruct.factory.Mappers.getMapper(OperationReportConverter.class);
    reportService =
        new MesOperationReportService(
            reportMapper,
            operationPlanMapper,
            nonconformMapper,
            orderService,
            stockService,
            traceService,
            workCardService,
            auditLogService,
            reportConverter);
  }

  /** 造一条人工报工请求，数量合法。 */
  private OperationReportDtos.CreateReportRequest manualRequest(BigDecimal qtyOk) {
    OperationReportDtos.CreateReportRequest req = new OperationReportDtos.CreateReportRequest();
    req.setOrderId(1L);
    req.setOperationPlanId(10L);
    req.setExecSource("MANUAL");
    req.setQtyOk(qtyOk);
    req.setQtyNg(BigDecimal.ZERO);
    req.setQtyScrap(BigDecimal.ZERO);
    req.setQtyRework(BigDecimal.ZERO);
    req.setStartTime(new Date());
    return req;
  }

  /** 造一个可报工的工单。 */
  private MesProductionOrderEntity reportableOrder() {
    MesProductionOrderEntity order = new MesProductionOrderEntity();
    order.setId(1L);
    order.setFactoryId(1L);
    order.setItemId(100L);
    order.setStatus(ProductionOrderStatus.IN_PROGRESS.name());
    return order;
  }

  /** 造一个已派工的工序计划。 */
  private MesOperationPlanEntity dispatchedPlan() {
    MesOperationPlanEntity plan = new MesOperationPlanEntity();
    plan.setId(10L);
    plan.setFactoryId(1L);
    plan.setOrderId(1L);
    plan.setOpSeq(1);
    plan.setStatus(OperationPlanStatus.DISPATCHED.name());
    plan.setQtyOk(BigDecimal.ZERO);
    plan.setQtyNg(BigDecimal.ZERO);
    plan.setQtyRework(BigDecimal.ZERO);
    return plan;
  }

  @Test
  @DisplayName("人工报工：写入报工记录并回写工序累计")
  void shouldWriteReportAndBackfillProgress() {
    when(orderService.requireOrder(1L)).thenReturn(reportableOrder());
    when(operationPlanMapper.selectById(10L)).thenReturn(dispatchedPlan());
    when(nonconformMapper.selectList(any())).thenReturn(List.of());

    reportService.create(manualRequest(new BigDecimal("5")));

    ArgumentCaptor<MesOperationReportEntity> captor =
        ArgumentCaptor.forClass(MesOperationReportEntity.class);
    verify(reportMapper).insert(captor.capture());
    assertEquals(new BigDecimal("5"), captor.getValue().getQtyOk());
    assertEquals("CONFIRMED", captor.getValue().getStatus());
    assertTrue(captor.getValue().getReportNo().startsWith("RP"), "报工单号应以 RP 前缀开头");

    ArgumentCaptor<MesOperationPlanEntity> planCaptor =
        ArgumentCaptor.forClass(MesOperationPlanEntity.class);
    verify(operationPlanMapper).updateById(planCaptor.capture());
    assertEquals(new BigDecimal("5"), planCaptor.getValue().getQtyOk());
    assertEquals(OperationPlanStatus.IN_PROGRESS.name(), planCaptor.getValue().getStatus());
  }

  @Test
  @DisplayName("四项数量全为 0 时拒绝：空报工没有业务意义")
  void shouldRejectAllZeroQuantities() {
    OperationReportDtos.CreateReportRequest req = manualRequest(BigDecimal.ZERO);
    BusinessException ex = assertThrows(BusinessException.class, () -> reportService.create(req));
    assertTrue(ex.getMessage().contains("大于 0"));
    verify(reportMapper, never()).insert(any(MesOperationReportEntity.class));
  }

  @Test
  @DisplayName("不良总数为 3 但明细为空：拒绝，不良必须落明细")
  void shouldRejectNgWithoutDetail() {
    OperationReportDtos.CreateReportRequest req = manualRequest(BigDecimal.ZERO);
    req.setQtyNg(new BigDecimal("3"));

    BusinessException ex = assertThrows(BusinessException.class, () -> reportService.create(req));
    assertTrue(ex.getMessage().contains("不良明细"));
  }

  @Test
  @DisplayName("不良明细合计与不良总数不一致：拒绝")
  void shouldRejectMismatchedNonconformTotal() {
    OperationReportDtos.CreateReportRequest req = manualRequest(BigDecimal.ZERO);
    req.setQtyNg(new BigDecimal("5"));
    OperationReportDtos.NonconformRequest item = new OperationReportDtos.NonconformRequest();
    item.setDefectCode("D001");
    item.setQty(new BigDecimal("2"));
    req.setNonconforms(List.of(item));

    BusinessException ex = assertThrows(BusinessException.class, () -> reportService.create(req));
    assertTrue(ex.getMessage().contains("不一致"));
  }

  @Test
  @DisplayName("不良明细合计正确时正常写入")
  void shouldAcceptMatchedNonconformTotal() {
    when(orderService.requireOrder(1L)).thenReturn(reportableOrder());
    when(operationPlanMapper.selectById(10L)).thenReturn(dispatchedPlan());
    when(nonconformMapper.selectList(any())).thenReturn(List.of());

    OperationReportDtos.CreateReportRequest req = manualRequest(new BigDecimal("7"));
    req.setQtyNg(new BigDecimal("3"));
    OperationReportDtos.NonconformRequest item = new OperationReportDtos.NonconformRequest();
    item.setDefectCode("D001");
    item.setQty(new BigDecimal("3"));
    req.setNonconforms(List.of(item));

    reportService.create(req);

    verify(nonconformMapper)
        .insert(any(com.yangyun.llmai.common.db.entity.mes.MesNonconformEntity.class));
  }

  @Test
  @DisplayName("机器人报工缺工作站：拒绝")
  void shouldRejectRobotReportWithoutStation() {
    OperationReportDtos.CreateReportRequest req = manualRequest(BigDecimal.ONE);
    req.setExecSource("ROBOT");
    req.setRobotTaskId("TASK-001");

    BusinessException ex = assertThrows(BusinessException.class, () -> reportService.create(req));
    assertTrue(ex.getMessage().contains("机器人工作站"));
  }

  @Test
  @DisplayName("机器人报工缺任务号：拒绝，任务号是幂等依据")
  void shouldRejectRobotReportWithoutTaskId() {
    OperationReportDtos.CreateReportRequest req = manualRequest(BigDecimal.ONE);
    req.setExecSource("ROBOT");
    req.setRobotStationId(5L);

    BusinessException ex = assertThrows(BusinessException.class, () -> reportService.create(req));
    assertTrue(ex.getMessage().contains("机器人任务号"));
  }

  @Test
  @DisplayName("机器人重推同一任务号：返回已有记录，不重复写入")
  void shouldReturnExistingOnDuplicateRobotTaskId() {
    MesOperationReportEntity existing = new MesOperationReportEntity();
    existing.setId(999L);
    when(reportMapper.selectOne(any())).thenReturn(existing);

    OperationReportDtos.CreateReportRequest req = manualRequest(BigDecimal.ONE);
    req.setExecSource("ROBOT");
    req.setRobotStationId(5L);
    req.setRobotTaskId("TASK-DUP");

    Long id = reportService.create(req);

    assertEquals(999L, id);
    verify(reportMapper, never()).insert(any(MesOperationReportEntity.class));
  }

  @Test
  @DisplayName("工单状态不允许报工：拒绝")
  void shouldRejectWhenOrderNotReportable() {
    MesProductionOrderEntity order = reportableOrder();
    order.setStatus(ProductionOrderStatus.DRAFT.name());
    when(orderService.requireOrder(1L)).thenReturn(order);

    BusinessException ex =
        assertThrows(
            BusinessException.class, () -> reportService.create(manualRequest(BigDecimal.ONE)));
    assertTrue(ex.getMessage().contains("不允许报工"));
  }

  @Test
  @DisplayName("工序未派工：拒绝，必须先派工")
  void shouldRejectWhenPlanNotDispatched() {
    when(orderService.requireOrder(1L)).thenReturn(reportableOrder());
    MesOperationPlanEntity plan = dispatchedPlan();
    plan.setStatus(OperationPlanStatus.PENDING_DISPATCH.name());
    when(operationPlanMapper.selectById(10L)).thenReturn(plan);

    BusinessException ex =
        assertThrows(
            BusinessException.class, () -> reportService.create(manualRequest(BigDecimal.ONE)));
    assertTrue(ex.getMessage().contains("需先派工"));
  }

  @Test
  @DisplayName("倒冲明细：逐条走出库流水并关联报工ID")
  void shouldBackflushEachItem() {
    when(orderService.requireOrder(1L)).thenReturn(reportableOrder());
    when(operationPlanMapper.selectById(10L)).thenReturn(dispatchedPlan());
    when(nonconformMapper.selectList(any())).thenReturn(List.of());

    OperationReportDtos.CreateReportRequest req = manualRequest(BigDecimal.ONE);
    OperationReportDtos.BackflushRequest backflush = new OperationReportDtos.BackflushRequest();
    backflush.setItemId(200L);
    backflush.setLocationId(3L);
    backflush.setQty(new BigDecimal("2"));
    req.setBackflushes(List.of(backflush, backflush));

    reportService.create(req);

    verify(stockService, times(2)).outbound(any(StockDtos.OutboundRequest.class));
  }

  @Test
  @DisplayName("冲销：已冲销的记录不能重复冲销")
  void shouldRejectReversingTwice() {
    MesOperationReportEntity report = new MesOperationReportEntity();
    report.setId(1L);
    report.setFactoryId(1L);
    report.setStatus("REVERSED");
    when(reportMapper.selectById(1L)).thenReturn(report);

    OperationReportDtos.ReverseRequest req = new OperationReportDtos.ReverseRequest();
    req.setReason("录错数量");

    BusinessException ex =
        assertThrows(BusinessException.class, () -> reportService.reverse(1L, req));
    assertTrue(ex.getMessage().contains("已冲销"));
  }

  @Test
  @DisplayName("冲销：库存加回、工序累计减回、状态置为已冲销")
  void shouldReverseAndRestoreBalance() {
    MesOperationReportEntity report = new MesOperationReportEntity();
    report.setId(1L);
    report.setFactoryId(1L);
    report.setStatus("CONFIRMED");
    report.setReportNo("RP20260101000001");
    report.setOperationPlanId(10L);
    report.setQtyOk(new BigDecimal("5"));
    report.setQtyNg(BigDecimal.ZERO);
    report.setQtyRework(BigDecimal.ZERO);
    when(reportMapper.selectById(1L)).thenReturn(report);
    when(stockService.listTransactionsByReportId(1L)).thenReturn(List.of());

    MesOperationPlanEntity plan = dispatchedPlan();
    plan.setQtyOk(new BigDecimal("5"));
    when(operationPlanMapper.selectById(10L)).thenReturn(plan);

    OperationReportDtos.ReverseRequest req = new OperationReportDtos.ReverseRequest();
    req.setReason("录错数量");
    reportService.reverse(1L, req);

    ArgumentCaptor<MesOperationReportEntity> captor =
        ArgumentCaptor.forClass(MesOperationReportEntity.class);
    verify(reportMapper).updateById(captor.capture());
    assertEquals("REVERSED", captor.getValue().getStatus());

    ArgumentCaptor<MesOperationPlanEntity> planCaptor =
        ArgumentCaptor.forClass(MesOperationPlanEntity.class);
    verify(operationPlanMapper).updateById(planCaptor.capture());
    assertEquals(new BigDecimal("0"), planCaptor.getValue().getQtyOk());
  }

  @Test
  @DisplayName("冲销扣减后累计不会变负数")
  void shouldNotGoNegativeOnReverse() {
    MesOperationReportEntity report = new MesOperationReportEntity();
    report.setId(1L);
    report.setFactoryId(1L);
    report.setStatus("CONFIRMED");
    report.setReportNo("RP20260101000002");
    report.setOperationPlanId(10L);
    report.setQtyOk(new BigDecimal("99"));
    report.setQtyNg(BigDecimal.ZERO);
    report.setQtyRework(BigDecimal.ZERO);
    when(reportMapper.selectById(1L)).thenReturn(report);
    when(stockService.listTransactionsByReportId(1L)).thenReturn(List.of());

    MesOperationPlanEntity plan = dispatchedPlan();
    plan.setQtyOk(new BigDecimal("5"));
    when(operationPlanMapper.selectById(10L)).thenReturn(plan);

    OperationReportDtos.ReverseRequest req = new OperationReportDtos.ReverseRequest();
    req.setReason("数据修复");
    reportService.reverse(1L, req);

    ArgumentCaptor<MesOperationPlanEntity> planCaptor =
        ArgumentCaptor.forClass(MesOperationPlanEntity.class);
    verify(operationPlanMapper).updateById(planCaptor.capture());
    assertEquals(0, BigDecimal.ZERO.compareTo(planCaptor.getValue().getQtyOk()), "累计不应为负");
  }

  @Test
  @DisplayName("工单首次报工：把工单从已下达推进到生产中")
  void shouldStartOrderOnFirstReport() {
    MesProductionOrderEntity order = reportableOrder();
    order.setStatus(ProductionOrderStatus.RELEASED.name());
    when(orderService.requireOrder(1L)).thenReturn(order);
    when(operationPlanMapper.selectById(10L)).thenReturn(dispatchedPlan());
    when(nonconformMapper.selectList(any())).thenReturn(List.of());

    reportService.create(manualRequest(BigDecimal.ONE));

    verify(orderService).start(eq(1L), any());
  }
}
