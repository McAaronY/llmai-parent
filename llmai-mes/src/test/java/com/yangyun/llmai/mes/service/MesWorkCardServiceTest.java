package com.yangyun.llmai.mes.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.mes.MesOperationPlanEntity;
import com.yangyun.llmai.common.db.entity.mes.MesProductionOrderEntity;
import com.yangyun.llmai.common.db.entity.mes.MesWorkCardEntity;
import com.yangyun.llmai.common.db.mapper.mes.MesWorkCardMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.converter.WorkCardConverter;
import com.yangyun.llmai.mes.dto.WorkCardDtos;
import com.yangyun.llmai.mes.port.ItemQueryPort;
import com.yangyun.llmai.mes.statemachine.ProductionOrderStatus;
import com.yangyun.llmai.mes.statemachine.WorkCardStatus;
import java.math.BigDecimal;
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
 * 流转卡服务测试。
 *
 * <p>重点验证首次进站的工序定位：新制的卡 {@code currentOpSeq} 为空， 进站必须先落到工单的第一道工序，否则任何新卡都会在
 * 「工序序号为空」上直接失败——这条链路此前没有测试覆盖，属回归防护。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("MES 流转卡服务测试")
class MesWorkCardServiceTest {

  @Mock private MesWorkCardMapper workCardMapper;
  @Mock private MesProductionOrderService orderService;
  @Mock private ItemQueryPort itemQueryPort;
  @Mock private MesAuditLogService auditLogService;

  private MesWorkCardService workCardService;

  @BeforeEach
  void setUp() {
    // 创建 Converter 实例（MapStruct 生成的实现类）
    WorkCardConverter workCardConverter =
        org.mapstruct.factory.Mappers.getMapper(WorkCardConverter.class);
    workCardService =
        new MesWorkCardService(
            workCardMapper, orderService, itemQueryPort, auditLogService, workCardConverter);
  }

  /** 造一张待加工、未定位工序的流转卡。 */
  private MesWorkCardEntity newCard() {
    MesWorkCardEntity card = new MesWorkCardEntity();
    card.setId(1L);
    card.setFactoryId(1L);
    card.setCardNo("WC-001");
    card.setOrderId(100L);
    card.setItemId(200L);
    card.setQty(BigDecimal.TEN);
    card.setStatus(WorkCardStatus.PENDING.name());
    card.setCurrentOpSeq(null);
    card.setIsDeleted(0);
    return card;
  }

  /** 造一道工序计划。 */
  private MesOperationPlanEntity operation(int opSeq) {
    MesOperationPlanEntity op = new MesOperationPlanEntity();
    op.setOrderId(100L);
    op.setOpSeq(opSeq);
    op.setOpName("工序" + opSeq);
    op.setPlanQty(BigDecimal.TEN);
    return op;
  }

  /** 让按卡号查卡返回给定卡片。 */
  private void givenCard(MesWorkCardEntity card) {
    when(workCardMapper.selectOne(any())).thenReturn(card);
  }

  @Test
  @DisplayName("首次进站：currentOpSeq 为空时落到工单第一道工序")
  void shouldLocateFirstOperationOnFirstScanIn() {
    givenCard(newCard());
    when(orderService.listOperations(100L)).thenReturn(List.of(operation(1), operation(2)));

    WorkCardDtos.ScanRequest req = new WorkCardDtos.ScanRequest();
    req.setCardNo("WC-001");
    req.setWorkCenterId(3L);

    workCardService.scanIn(req);

    ArgumentCaptor<MesWorkCardEntity> captor = ArgumentCaptor.forClass(MesWorkCardEntity.class);
    verify(workCardMapper).updateById(captor.capture());
    MesWorkCardEntity saved = captor.getValue();
    assertEquals(WorkCardStatus.IN_PROGRESS.name(), saved.getStatus(), "进站后应为在制状态");
    assertEquals(1, saved.getCurrentOpSeq(), "首次进站应定位到工序序号 1");
    assertEquals(3L, saved.getWorkCenterId());
    assertNotNull(saved.getLastScanAt(), "进站应记录扫码时间");
  }

  @Test
  @DisplayName("工单没有任何工序时进站被拒绝")
  void shouldRejectScanInWhenOrderHasNoOperation() {
    givenCard(newCard());
    when(orderService.listOperations(100L)).thenReturn(List.of());

    WorkCardDtos.ScanRequest req = new WorkCardDtos.ScanRequest();
    req.setCardNo("WC-001");
    req.setWorkCenterId(3L);

    BusinessException ex = assertThrows(BusinessException.class, () -> workCardService.scanIn(req));
    assertTrue(ex.getMessage().contains("没有工序计划"), "应提示工单没有工序计划");
    verify(workCardMapper, never()).updateById(any(MesWorkCardEntity.class));
  }

  @Test
  @DisplayName("已在制的卡重复进站被状态机拒绝：在制不能再次进站")
  void shouldRejectScanInWhenAlreadyInProgress() {
    MesWorkCardEntity card = newCard();
    card.setStatus(WorkCardStatus.IN_PROGRESS.name());
    card.setCurrentOpSeq(2);
    givenCard(card);
    when(orderService.listOperations(100L)).thenReturn(List.of(operation(1), operation(2)));

    WorkCardDtos.ScanRequest req = new WorkCardDtos.ScanRequest();
    req.setCardNo("WC-001");
    req.setWorkCenterId(5L);

    BusinessException ex = assertThrows(BusinessException.class, () -> workCardService.scanIn(req));
    assertTrue(ex.getMessage().contains("不允许从 IN_PROGRESS"), "实际提示：" + ex.getMessage());
  }

  @Test
  @DisplayName("中间工序出站：推进到下一道工序，状态保持在制")
  void shouldAdvanceToNextOperationOnScanOut() {
    MesWorkCardEntity card = newCard();
    card.setStatus(WorkCardStatus.IN_PROGRESS.name());
    card.setCurrentOpSeq(1);
    givenCard(card);
    when(orderService.listOperations(100L))
        .thenReturn(List.of(operation(1), operation(2), operation(3)));

    WorkCardDtos.ScanRequest req = new WorkCardDtos.ScanRequest();
    req.setCardNo("WC-001");
    req.setWorkCenterId(3L);

    workCardService.scanOut(req);

    ArgumentCaptor<MesWorkCardEntity> captor = ArgumentCaptor.forClass(MesWorkCardEntity.class);
    verify(workCardMapper).updateById(captor.capture());
    MesWorkCardEntity saved = captor.getValue();
    assertEquals(2, saved.getCurrentOpSeq(), "出站后应推进到工序 2");
    assertEquals(WorkCardStatus.IN_PROGRESS.name(), saved.getStatus(), "中间工序出站状态应保持 IN_PROGRESS");
  }

  @Test
  @DisplayName("末道工序出站：流转卡置为已完工")
  void shouldCompleteCardOnLastOperationScanOut() {
    MesWorkCardEntity card = newCard();
    card.setStatus(WorkCardStatus.IN_PROGRESS.name());
    card.setCurrentOpSeq(2);
    givenCard(card);
    when(orderService.listOperations(100L)).thenReturn(List.of(operation(1), operation(2)));

    WorkCardDtos.ScanRequest req = new WorkCardDtos.ScanRequest();
    req.setCardNo("WC-001");
    req.setWorkCenterId(3L);

    workCardService.scanOut(req);

    ArgumentCaptor<MesWorkCardEntity> captor = ArgumentCaptor.forClass(MesWorkCardEntity.class);
    verify(workCardMapper).updateById(captor.capture());
    MesWorkCardEntity saved = captor.getValue();
    assertEquals(WorkCardStatus.COMPLETED.name(), saved.getStatus(), "末道工序出站后应完工");
    verify(orderService).markActualEnd(eq(100L), any());
  }

  @Test
  @DisplayName("非在制状态不能出站：待加工卡出站被拒绝")
  void shouldRejectScanOutWhenNotInProgress() {
    MesWorkCardEntity card = newCard();
    card.setStatus(WorkCardStatus.PENDING.name());
    card.setCurrentOpSeq(1);
    givenCard(card);

    WorkCardDtos.ScanRequest req = new WorkCardDtos.ScanRequest();
    req.setCardNo("WC-001");
    req.setWorkCenterId(3L);

    BusinessException ex =
        assertThrows(BusinessException.class, () -> workCardService.scanOut(req));
    assertTrue(ex.getMessage().contains("不是生产中"), "应提示状态不是生产中：" + ex.getMessage());
  }

  @Test
  @DisplayName("已完工的卡不能进站")
  void shouldRejectScanInForCompletedCard() {
    MesWorkCardEntity card = newCard();
    card.setStatus(WorkCardStatus.COMPLETED.name());
    givenCard(card);

    WorkCardDtos.ScanRequest req = new WorkCardDtos.ScanRequest();
    req.setCardNo("WC-001");
    req.setWorkCenterId(3L);

    BusinessException ex = assertThrows(BusinessException.class, () -> workCardService.scanIn(req));
    assertTrue(ex.getMessage().contains("已完工"), "应提示已完工不能进站");
  }

  @Test
  @DisplayName("冻结的卡不能进站")
  void shouldRejectScanInForFrozenCard() {
    MesWorkCardEntity card = newCard();
    card.setStatus(WorkCardStatus.FROZEN.name());
    card.setCurrentOpSeq(1);
    givenCard(card);
    when(orderService.listOperations(100L)).thenReturn(List.of(operation(1)));

    WorkCardDtos.ScanRequest req = new WorkCardDtos.ScanRequest();
    req.setCardNo("WC-001");
    req.setWorkCenterId(3L);

    BusinessException ex = assertThrows(BusinessException.class, () -> workCardService.scanIn(req));
    assertTrue(ex.getMessage().contains("已冻结"), "应提示已冻结需先解冻：" + ex.getMessage());
  }

  @Test
  @DisplayName("工单未下达时不能制卡：制卡前必须已锁定版本快照")
  void shouldRejectCreateCardForDraftOrder() {
    MesProductionOrderEntity order = new MesProductionOrderEntity();
    order.setId(100L);
    order.setStatus(ProductionOrderStatus.DRAFT.name());
    when(orderService.requireOrder(100L)).thenReturn(order);

    WorkCardDtos.CreateCardRequest req = new WorkCardDtos.CreateCardRequest();
    req.setOrderId(100L);
    req.setItemId(200L);
    req.setQty(BigDecimal.TEN);
    req.setBatchNo("B-001");

    BusinessException ex = assertThrows(BusinessException.class, () -> workCardService.create(req));
    assertTrue(ex.getMessage().contains("下达"), "草稿工单应被拒绝制卡");
    verify(workCardMapper, never()).insert(any(MesWorkCardEntity.class));
  }
}
