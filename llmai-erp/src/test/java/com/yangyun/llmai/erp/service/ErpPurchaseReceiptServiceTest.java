package com.yangyun.llmai.erp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpPurchaseReceiptEntity;
import com.yangyun.llmai.common.db.entity.erp.ErpPurchaseReceiptItemEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpPurchaseReceiptItemMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpPurchaseReceiptMapper;
import com.yangyun.llmai.common.db.mapper.erp.ErpSupplierMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ConfirmReceiptRequest;
import com.yangyun.llmai.erp.port.StockInboundPort;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 采购入库服务测试。
 *
 * <p>重点覆盖「凭证与库存必须一致」这条底线： 库存写不进去，凭证就不能变成已入库；已入库的不能重复入库。
 */
@ExtendWith(MockitoExtension.class)
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
@DisplayName("ERP 采购入库服务")
class ErpPurchaseReceiptServiceTest {

  @Mock private ErpPurchaseReceiptMapper receiptMapper;
  @Mock private ErpPurchaseReceiptItemMapper itemMapper;
  @Mock private ErpSupplierMapper supplierMapper;
  @Mock private ErpItemMapper itemMapperRef;
  @Mock private ErpSupplierService supplierService;
  @Mock private StockInboundPort stockInboundPort;

  @InjectMocks private ErpPurchaseReceiptService service;

  /** 造物料。 */
  private ErpItemEntity material(long id, String code, String traceType) {
    ErpItemEntity e = new ErpItemEntity();
    e.setId(id);
    e.setTenantId(1L);
    e.setIsDeleted(0);
    e.setItemCode(code);
    e.setItemName(code + "名称");
    e.setItemType("RAW");
    e.setUnit("PCS");
    e.setTraceType(traceType);
    return e;
  }

  /** 造入库单。 */
  private ErpPurchaseReceiptEntity receipt(String status, Integer inboundDone, Long warehouseId) {
    ErpPurchaseReceiptEntity e = new ErpPurchaseReceiptEntity();
    e.setId(1L);
    e.setTenantId(1L);
    e.setIsDeleted(0);
    e.setReceiptNo("PR001");
    e.setSupplierId(1L);
    e.setReceiptDate(new Date());
    e.setWarehouseId(warehouseId);
    e.setStatus(status);
    e.setTotalQty(BigDecimal.ZERO);
    e.setItemKinds(0);
    e.setMesInboundDone(inboundDone);
    e.setVersionNo(0);
    return e;
  }

  /** 造明细。 */
  private ErpPurchaseReceiptItemEntity item(long id, String batchNo) {
    ErpPurchaseReceiptItemEntity e = new ErpPurchaseReceiptItemEntity();
    e.setId(id);
    e.setTenantId(1L);
    e.setIsDeleted(0);
    e.setReceiptId(1L);
    e.setItemId(10L);
    e.setQty(new BigDecimal("100"));
    e.setUnit("PCS");
    e.setBatchNo(batchNo);
    return e;
  }

  @Test
  @DisplayName("确认入库：草稿单应写库存并转已入库")
  void shouldConfirmAndWriteStock() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("DRAFT", 0, 5L));
    when(itemMapper.selectList(any())).thenReturn(List.of(item(100L, "BATCH-001")));
    when(itemMapperRef.selectById(10L)).thenReturn(material(10L, "RAW-1", "BATCH"));

    ConfirmReceiptRequest req = new ConfirmReceiptRequest();
    service.confirm(1L, req);

    // 库存写了一笔
    verify(stockInboundPort).inbound(any());
    // 凭证转为已入库并标记已同步
    org.mockito.ArgumentCaptor<ErpPurchaseReceiptEntity> captor =
        org.mockito.ArgumentCaptor.forClass(ErpPurchaseReceiptEntity.class);
    verify(receiptMapper).updateById(captor.capture());
    assertThat(captor.getValue().getStatus()).isEqualTo("CONFIRMED");
    assertThat(captor.getValue().getMesInboundDone()).isEqualTo(1);
  }

  @Test
  @DisplayName("确认入库：非草稿状态应被拒绝")
  void shouldRejectConfirmWhenNotDraft() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("CONFIRMED", 1, 5L));

    assertThatThrownBy(() -> service.confirm(1L, new ConfirmReceiptRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("只有草稿状态");
    verify(stockInboundPort, never()).inbound(any());
  }

  @Test
  @DisplayName("确认入库：已同步过库存的不能重复入库")
  void shouldRejectDuplicateInbound() {
    // 状态是 DRAFT 但已标记同步过——异常数据也要拦住
    when(receiptMapper.selectById(1L)).thenReturn(receipt("DRAFT", 1, 5L));

    assertThatThrownBy(() -> service.confirm(1L, new ConfirmReceiptRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已写入库存");
    verify(stockInboundPort, never()).inbound(any());
  }

  @Test
  @DisplayName("确认入库：没有库位应被拒绝")
  void shouldRejectWhenNoLocation() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("DRAFT", 0, null));
    when(itemMapper.selectList(any())).thenReturn(List.of(item(100L, "BATCH-001")));
    when(itemMapperRef.selectById(10L)).thenReturn(material(10L, "RAW-1", "BATCH"));

    assertThatThrownBy(() -> service.confirm(1L, new ConfirmReceiptRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("库位");
    verify(stockInboundPort, never()).inbound(any());
  }

  @Test
  @DisplayName("确认入库：按批次追溯却没填批次号应被拒绝")
  void shouldRejectMissingBatchNo() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("DRAFT", 0, 5L));
    when(itemMapper.selectList(any())).thenReturn(List.of(item(100L, null)));
    when(itemMapperRef.selectById(10L)).thenReturn(material(10L, "RAW-1", "BATCH"));

    assertThatThrownBy(() -> service.confirm(1L, new ConfirmReceiptRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("批次号");
    verify(stockInboundPort, never()).inbound(any());
  }

  @Test
  @DisplayName("确认入库：不要求追溯的物料可以不填批次号")
  void shouldAllowMissingBatchWhenNoTraceNeeded() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("DRAFT", 0, 5L));
    when(itemMapper.selectList(any())).thenReturn(List.of(item(100L, null)));
    when(itemMapperRef.selectById(10L)).thenReturn(material(10L, "RAW-1", "NONE"));

    service.confirm(1L, new ConfirmReceiptRequest());

    verify(stockInboundPort).inbound(any());
  }

  @Test
  @DisplayName("确认入库：没有明细应被拒绝")
  void shouldRejectEmptyItems() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("DRAFT", 0, 5L));
    when(itemMapper.selectList(any())).thenReturn(List.of());

    assertThatThrownBy(() -> service.confirm(1L, new ConfirmReceiptRequest()))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("没有明细");
    verify(stockInboundPort, never()).inbound(any());
  }

  @Test
  @DisplayName("作废：已入库的不能直接作废")
  void shouldRejectCancelWhenConfirmed() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("CONFIRMED", 1, 5L));

    assertThatThrownBy(() -> service.cancel(1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已入库");
  }

  @Test
  @DisplayName("作废：草稿单可以作废")
  void shouldCancelDraft() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("DRAFT", 0, 5L));

    service.cancel(1L);

    org.mockito.ArgumentCaptor<ErpPurchaseReceiptEntity> captor =
        org.mockito.ArgumentCaptor.forClass(ErpPurchaseReceiptEntity.class);
    verify(receiptMapper).updateById(captor.capture());
    assertThat(captor.getValue().getStatus()).isEqualTo("CANCELLED");
  }

  @Test
  @DisplayName("作废：重复作废应被拒绝")
  void shouldRejectDoubleCancel() {
    when(receiptMapper.selectById(1L)).thenReturn(receipt("CANCELLED", 0, 5L));

    assertThatThrownBy(() -> service.cancel(1L))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已作废");
  }
}
