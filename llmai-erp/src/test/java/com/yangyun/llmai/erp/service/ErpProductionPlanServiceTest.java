package com.yangyun.llmai.erp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpProductionPlanEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpProductionPlanMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.CreatePlanRequest;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.DispatchOperation;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.DispatchRequest;
import com.yangyun.llmai.erp.port.WorkOrderDispatchPort;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 生产计划服务测试。
 *
 * <p>重点覆盖「计划与工单必须一致」这条底线： 工单建不出来，计划就不能变成已下发；已下发的不能重复下发。
 */
@ExtendWith(MockitoExtension.class)
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
@DisplayName("ERP 生产计划服务")
class ErpProductionPlanServiceTest {

  @Mock private ErpProductionPlanMapper planMapper;
  @Mock private ErpItemMapper itemMapper;
  @Mock private WorkOrderDispatchPort dispatchPort;

  @InjectMocks private ErpProductionPlanService service;

  /** 造物料。 */
  private ErpItemEntity material(long id, String code) {
    ErpItemEntity e = new ErpItemEntity();
    e.setId(id);
    e.setTenantId(1L);
    e.setIsDeleted(0);
    e.setItemCode(code);
    e.setItemName(code + "名称");
    e.setItemType("FINISHED");
    e.setUnit("PCS");
    return e;
  }

  /** 造计划。 */
  private ErpProductionPlanEntity plan(String status, Integer dispatched) {
    ErpProductionPlanEntity e = new ErpProductionPlanEntity();
    e.setId(1L);
    e.setTenantId(1L);
    e.setIsDeleted(0);
    e.setPlanNo("PP001");
    e.setItemId(10L);
    e.setPlanQty(new BigDecimal("100"));
    e.setPlanStartDate(new Date());
    e.setStatus(status);
    e.setDispatched(dispatched);
    e.setPriority(0);
    e.setVersionNo(0);
    return e;
  }

  /** 造合法下发请求（两道连续工序）。 */
  private DispatchRequest dispatchRequest() {
    DispatchRequest req = new DispatchRequest();
    DispatchOperation op1 = new DispatchOperation();
    op1.setOpSeq(1);
    op1.setOpName("工序一");
    DispatchOperation op2 = new DispatchOperation();
    op2.setOpSeq(2);
    op2.setOpName("工序二");
    req.setOperations(List.of(op1, op2));
    return req;
  }

  @Test
  @DisplayName("创建计划：应生成单号并落库为草稿")
  void shouldCreateDraftPlan() {
    when(itemMapper.selectById(10L)).thenReturn(material(10L, "FIN-1"));

    CreatePlanRequest req = new CreatePlanRequest();
    req.setItemId(10L);
    req.setPlanQty(new BigDecimal("50"));

    service.create(req);

    ArgumentCaptor<ErpProductionPlanEntity> captor =
        ArgumentCaptor.forClass(ErpProductionPlanEntity.class);
    verify(planMapper).insert(captor.capture());
    ErpProductionPlanEntity saved = captor.getValue();
    assertThat(saved.getPlanNo()).isNotBlank();
    assertThat(saved.getStatus()).isEqualTo("DRAFT");
    assertThat(saved.getDispatched()).isEqualTo(0);
  }

  @Test
  @DisplayName("创建计划：物料不存在应拒绝")
  void shouldRejectWhenItemMissing() {
    when(itemMapper.selectById(10L)).thenReturn(null);

    CreatePlanRequest req = new CreatePlanRequest();
    req.setItemId(10L);
    req.setPlanQty(new BigDecimal("50"));

    assertThatThrownBy(() -> service.create(req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("产出物料不存在");
    verify(planMapper, never()).insert(any(ErpProductionPlanEntity.class));
  }

  @Test
  @DisplayName("创建计划：结束时间早于开始时间应拒绝")
  void shouldRejectWhenEndBeforeStart() {
    Date start = new Date();
    Date end = new Date(start.getTime() - 86400000L);

    CreatePlanRequest req = new CreatePlanRequest();
    req.setItemId(10L);
    req.setPlanQty(new BigDecimal("50"));
    req.setPlanStartDate(start);
    req.setPlanEndDate(end);

    assertThatThrownBy(() -> service.create(req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("结束时间不能早于开始时间");
  }

  @Test
  @DisplayName("下发：草稿计划应生成工单并转已下发")
  void shouldDispatchAndCreateOrder() {
    when(planMapper.selectById(1L)).thenReturn(plan("DRAFT", 0));
    when(dispatchPort.dispatch(any())).thenReturn(999L);

    Long mesOrderId = service.dispatch(1L, dispatchRequest());

    assertThat(mesOrderId).isEqualTo(999L);
    ArgumentCaptor<ErpProductionPlanEntity> captor =
        ArgumentCaptor.forClass(ErpProductionPlanEntity.class);
    verify(planMapper).updateById(captor.capture());
    assertThat(captor.getValue().getStatus()).isEqualTo("DISPATCHED");
    assertThat(captor.getValue().getDispatched()).isEqualTo(1);
    assertThat(captor.getValue().getMesOrderId()).isEqualTo(999L);
  }

  @Test
  @DisplayName("下发：非草稿状态应拒绝")
  void shouldRejectDispatchWhenNotDraft() {
    when(planMapper.selectById(1L)).thenReturn(plan("DISPATCHED", 1));

    assertThatThrownBy(() -> service.dispatch(1L, dispatchRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("只有草稿状态的计划才能执行此操作");
    verify(dispatchPort, never()).dispatch(any());
  }

  @Test
  @DisplayName("下发：已下发标记但状态异常时应拒绝重复下发")
  void shouldRejectDuplicateDispatch() {
    ErpProductionPlanEntity p = plan("DRAFT", 1);
    when(planMapper.selectById(1L)).thenReturn(p);

    assertThatThrownBy(() -> service.dispatch(1L, dispatchRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不能重复下发");
    verify(dispatchPort, never()).dispatch(any());
  }

  @Test
  @DisplayName("下发：工序序号不连续应拒绝")
  void shouldRejectNonContinuousOperations() {
    when(planMapper.selectById(1L)).thenReturn(plan("DRAFT", 0));

    DispatchRequest req = new DispatchRequest();
    DispatchOperation op1 = new DispatchOperation();
    op1.setOpSeq(1);
    op1.setOpName("工序一");
    DispatchOperation op3 = new DispatchOperation();
    op3.setOpSeq(3);
    op3.setOpName("工序三");
    req.setOperations(List.of(op1, op3));

    assertThatThrownBy(() -> service.dispatch(1L, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("工序序号必须从 1 开始连续");
    verify(dispatchPort, never()).dispatch(any());
  }

  @Test
  @DisplayName("下发：端口抛异常时计划状态不应被改写")
  void shouldNotMarkDispatchedWhenPortFails() {
    when(planMapper.selectById(1L)).thenReturn(plan("DRAFT", 0));
    when(dispatchPort.dispatch(any())).thenThrow(new RuntimeException("工单创建失败"));

    assertThatThrownBy(() -> service.dispatch(1L, dispatchRequest()))
        .isInstanceOf(RuntimeException.class);
    // 端口失败后不应把计划标记为已下发
    verify(planMapper, never()).updateById(any(ErpProductionPlanEntity.class));
  }

  @Test
  @DisplayName("作废：草稿计划应转已作废")
  void shouldCancelDraftPlan() {
    when(planMapper.selectById(1L)).thenReturn(plan("DRAFT", 0));

    service.cancel(1L);

    ArgumentCaptor<ErpProductionPlanEntity> captor =
        ArgumentCaptor.forClass(ErpProductionPlanEntity.class);
    verify(planMapper).updateById(captor.capture());
    assertThat(captor.getValue().getStatus()).isEqualTo("CANCELLED");
  }

  @Test
  @DisplayName("作废：已下发计划应拒绝")
  void shouldRejectCancelWhenDispatched() {
    when(planMapper.selectById(1L)).thenReturn(plan("DISPATCHED", 1));

    assertThatThrownBy(() -> service.cancel(1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("只有草稿状态的计划才能执行此操作");
  }
}
