package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableProcessBindingEntity;
import com.yangyun.llmai.flowable.mapper.FlowableProcessBindingMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** ProcessBindingService 单元测试：绑定 upsert / 查询 / 启停 / 删除。 */
@ExtendWith(MockitoExtension.class)
class ProcessBindingServiceTest {

  private static final String KEY = "leaveRequest";
  private static final String BUSINESS_TYPE = "oa_leave";

  @Mock private FlowableProcessBindingMapper bindingMapper;

  private ProcessBindingService service;

  @BeforeEach
  void setUp() {
    service = new ProcessBindingService(bindingMapper);
  }

  private FlowableDtos.ProcessBindingRequest request(String businessIdVariable) {
    FlowableDtos.ProcessBindingRequest req = new FlowableDtos.ProcessBindingRequest();
    req.setBusinessType(BUSINESS_TYPE);
    req.setBusinessIdVariable(businessIdVariable);
    return req;
  }

  private FlowableProcessBindingEntity existing() {
    FlowableProcessBindingEntity entity = new FlowableProcessBindingEntity();
    entity.setId(1L);
    entity.setProcessDefinitionKey(KEY);
    entity.setBusinessType(BUSINESS_TYPE);
    entity.setStatus(1);
    return entity;
  }

  @Test
  @DisplayName("新增绑定：默认启用")
  void saveInsertsEnabledByDefault() {
    when(bindingMapper.selectOne(any())).thenReturn(null);

    FlowableDtos.ProcessBindingResponse resp = service.save(KEY, request(null));

    assertThat(resp.getProcessDefinitionKey()).isEqualTo(KEY);
    assertThat(resp.getBusinessType()).isEqualTo(BUSINESS_TYPE);
    assertThat(resp.getStatus()).isEqualTo(1);
    verify(bindingMapper).insert(any(FlowableProcessBindingEntity.class));
    verify(bindingMapper, never()).updateById(any(FlowableProcessBindingEntity.class));
  }

  @Test
  @DisplayName("已存在绑定时更新而不是新增")
  void saveUpdatesExisting() {
    when(bindingMapper.selectOne(any())).thenReturn(existing());

    FlowableDtos.ProcessBindingResponse resp = service.save(KEY, request("orderId"));

    assertThat(resp.getBusinessIdVariable()).isEqualTo("orderId");
    verify(bindingMapper).updateById(any(FlowableProcessBindingEntity.class));
    verify(bindingMapper, never()).insert(any(FlowableProcessBindingEntity.class));
  }

  @Test
  @DisplayName("流程 key 为空时报 400")
  void saveRejectsBlankKey() {
    assertThatThrownBy(() -> service.save("  ", request(null)))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("流程定义Key不能为空");
  }

  @Test
  @DisplayName("查未绑定的流程返回 null")
  void getReturnsNullWhenAbsent() {
    when(bindingMapper.selectOne(any())).thenReturn(null);

    assertThat(service.get("unknown")).isNull();
  }

  @Test
  @DisplayName("findEnabled 未绑定返回 null")
  void findEnabledReturnsNullForUnknownKey() {
    when(bindingMapper.selectEnabledByKey("leaveRequest")).thenReturn(null);

    assertThat(service.findEnabled(KEY)).isNull();
  }

  @Test
  @DisplayName("findEnabled 取到绑定")
  void findEnabledReturnsBinding() {
    when(bindingMapper.selectEnabledByKey(KEY)).thenReturn(existing());

    assertThat(service.findEnabled(KEY).getBusinessType()).isEqualTo(BUSINESS_TYPE);
  }

  @Test
  @DisplayName("更新状态：非 1 一律按停用处理")
  void updateStatusNormalizes() {
    when(bindingMapper.selectOne(any())).thenReturn(existing());

    assertThat(service.updateStatus(KEY, 7).getStatus()).isZero();
  }

  @Test
  @DisplayName("更新不存在的绑定报 404")
  void updateStatusRejectsMissing() {
    when(bindingMapper.selectOne(any())).thenReturn(null);

    assertThatThrownBy(() -> service.updateStatus(KEY, 1))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("流程绑定不存在");
  }

  @Test
  @DisplayName("删除已存在的绑定返回 true，不存在返回 false")
  void deleteReflectsExistence() {
    when(bindingMapper.selectOne(any())).thenReturn(existing());
    assertThat(service.delete(KEY)).isTrue();

    when(bindingMapper.selectOne(any())).thenReturn(null);
    assertThat(service.delete(KEY)).isFalse();
  }

  @Test
  @DisplayName("列表返回全部绑定")
  void listReturnsAll() {
    when(bindingMapper.selectList(any())).thenReturn(List.of(existing()));

    assertThat(service.list()).hasSize(1);
  }
}
