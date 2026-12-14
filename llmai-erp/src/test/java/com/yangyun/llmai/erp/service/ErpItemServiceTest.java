package com.yangyun.llmai.erp.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.db.entity.erp.ErpItemEntity;
import com.yangyun.llmai.common.db.mapper.erp.ErpItemMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.erp.dto.ErpItemDtos;
import com.yangyun.llmai.erp.port.ItemSyncPort;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * ERP 物料主数据服务测试。
 *
 * <p>重点覆盖采购字段搭配校验——这是「采购数量无法折算为领用数量」这类账实不符问题的源头。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ERP 物料主数据服务")
class ErpItemServiceTest {

  @Mock private ErpItemMapper itemMapper;
  @Mock private ItemSyncPort itemSyncPort;

  @InjectMocks private ErpItemService service;

  private ErpItemDtos.CreateItemRequest baseRequest;

  @BeforeEach
  void setUp() {
    baseRequest = new ErpItemDtos.CreateItemRequest();
    baseRequest.setItemCode("RAW-001");
    baseRequest.setItemName("测试原料");
    baseRequest.setItemType("RAW");
    baseRequest.setUnit("PCS");
    baseRequest.setTraceType("BATCH");
    baseRequest.setShelfLifeDays(365);
    baseRequest.setIsPurchased(1);
  }

  @Test
  @DisplayName("创建物料：正常入库并给默认版本号")
  void shouldCreateItemWithDefaultVersion() {
    when(itemMapper.selectCount(any())).thenReturn(0L);

    // 不断言 create 返回值：mock 的 insert 不会像真实数据库那样回填自增ID，
    // 断言点放在「实际入库的实体内容」上，与 MES 侧测试写法保持一致
    service.create(baseRequest);

    ArgumentCaptor<ErpItemEntity> captor = ArgumentCaptor.forClass(ErpItemEntity.class);
    verify(itemMapper).insert(captor.capture());
    ErpItemEntity saved = captor.getValue();
    assertThat(saved.getItemCode()).isEqualTo("RAW-001");
    // 未传默认版本时应兜底为 V1，避免下游工单锁版本时拿到空值
    assertThat(saved.getDefaultVersion()).isEqualTo("V1");
    assertThat(saved.getStatus()).isEqualTo("ACTIVE");
    assertThat(saved.getIsDeleted()).isZero();
    assertThat(saved.getVersionNo()).isZero();
  }

  @Test
  @DisplayName("创建物料：编码重复应被拒绝")
  void shouldRejectDuplicateItemCode() {
    when(itemMapper.selectCount(any())).thenReturn(1L);

    assertThatThrownBy(() -> service.create(baseRequest))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("已存在");
  }

  @Test
  @DisplayName("创建物料：填了采购单位但没填换算率应被拒绝")
  void shouldRejectPurchaseUnitWithoutConvertRatio() {
    baseRequest.setPurchaseUnit("BOX");

    assertThatThrownBy(() -> service.create(baseRequest))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("换算率");
  }

  @Test
  @DisplayName("创建物料：没填采购单位却填了换算率应被拒绝")
  void shouldRejectConvertRatioWithoutPurchaseUnit() {
    baseRequest.setConvertRatio(new BigDecimal("12"));

    assertThatThrownBy(() -> service.create(baseRequest))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("不应填写换算率");
  }

  @Test
  @DisplayName("创建物料：采购单位与换算率搭配正确应通过")
  void shouldAcceptValidPurchaseFields() {
    baseRequest.setPurchaseUnit("BOX");
    baseRequest.setConvertRatio(new BigDecimal("12"));
    when(itemMapper.selectCount(any())).thenReturn(0L);

    service.create(baseRequest);

    ArgumentCaptor<ErpItemEntity> captor = ArgumentCaptor.forClass(ErpItemEntity.class);
    verify(itemMapper).insert(captor.capture());
    assertThat(captor.getValue().getConvertRatio()).isEqualByComparingTo("12");
  }

  @Test
  @DisplayName("查询单个物料：不存在应抛 404")
  void shouldThrowNotFoundWhenItemMissing() {
    when(itemMapper.selectById(999L)).thenReturn(null);

    assertThatThrownBy(() -> service.get(999L)).isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("查询单个物料：已逻辑删除的应视为不存在")
  void shouldTreatDeletedItemAsMissing() {
    ErpItemEntity deleted = new ErpItemEntity();
    deleted.setId(1L);
    deleted.setTenantId(1L);
    deleted.setIsDeleted(1);
    when(itemMapper.selectById(1L)).thenReturn(deleted);

    assertThatThrownBy(() -> service.get(1L)).isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("更新物料：版本号不匹配应拒绝，防止并发覆盖")
  void shouldRejectUpdateOnVersionConflict() {
    ErpItemEntity existing = new ErpItemEntity();
    existing.setId(1L);
    existing.setTenantId(1L);
    existing.setIsDeleted(0);
    existing.setVersionNo(3);
    existing.setItemCode("RAW-001");
    when(itemMapper.selectById(1L)).thenReturn(existing);

    ErpItemDtos.UpdateItemRequest req = new ErpItemDtos.UpdateItemRequest();
    req.setVersionNo(1);
    req.setItemName("新名称");
    req.setItemType("RAW");
    req.setUnit("PCS");
    req.setTraceType("BATCH");
    req.setShelfLifeDays(365);
    req.setIsPurchased(1);

    assertThatThrownBy(() -> service.update(1L, req))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("刷新");
  }

  @Test
  @DisplayName("按编码批量查询：空集合应返回空列表而不查库")
  void shouldReturnEmptyListForEmptyCodes() {
    assertThat(service.listByCodes(null)).isEmpty();
    assertThat(service.listByCodes(java.util.List.of())).isEmpty();
  }
}
