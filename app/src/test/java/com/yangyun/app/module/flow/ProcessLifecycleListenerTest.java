package com.yangyun.app.module.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.flowable.entity.FlowableProcessBindingEntity;
import com.yangyun.llmai.flowable.service.ProcessBindingService;
import java.util.List;
import java.util.Map;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.event.FlowableProcessEngineEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

/** {@link ProcessLifecycleListener} 单元测试：按绑定配置分发、异常隔离。 */
@ExtendWith(MockitoExtension.class)
class ProcessLifecycleListenerTest {

  private static final String DEF_ID = "leaveRequest:5:242";
  private static final String BUSINESS_TYPE = "oa_leave";

  @Mock private ProcessBindingService bindingService;
  @Mock private ProcessResultHandler<String> handler;
  @Mock private ObjectProvider<ProcessBindingService> bindingServiceProvider;

  private ProcessLifecycleListener listener() {
    lenient().when(bindingServiceProvider.getIfAvailable()).thenReturn(bindingService);
    return new ProcessLifecycleListener(List.of(handler), bindingServiceProvider);
  }

  private FlowableProcessBindingEntity binding(String businessIdVariable) {
    FlowableProcessBindingEntity entity = new FlowableProcessBindingEntity();
    entity.setProcessDefinitionKey("leaveRequest");
    entity.setBusinessType(BUSINESS_TYPE);
    entity.setBusinessIdVariable(businessIdVariable);
    entity.setStatus(1);
    return entity;
  }

  /** 构造流程结束事件。 */
  private FlowableEvent finishEvent(
      FlowableEngineEventType type,
      String definitionId,
      String businessKey,
      Map<String, Object> variables) {
    DelegateExecution execution = mock(DelegateExecution.class);
    lenient().when(execution.getProcessDefinitionId()).thenReturn(definitionId);
    lenient().when(execution.getProcessInstanceId()).thenReturn("inst-1");
    lenient().when(execution.getProcessInstanceBusinessKey()).thenReturn(businessKey);
    lenient().when(execution.getVariables()).thenReturn(variables);
    FlowableProcessEngineEvent event = mock(FlowableProcessEngineEvent.class);
    lenient().when(event.getType()).thenReturn(type);
    lenient().when(event.getExecution()).thenReturn(execution);
    return event;
  }

  @Test
  @DisplayName("按绑定配置分发到对应业务处理器（businessKey 作单据ID）")
  void dispatchesByBindingWithBusinessKey() {
    when(handler.businessType()).thenReturn(BUSINESS_TYPE);
    when(bindingService.findEnabled("leaveRequest")).thenReturn(binding(null));
    when(handler.load("2")).thenReturn("entity");

    listener()
        .onEvent(finishEvent(FlowableEngineEventType.PROCESS_COMPLETED, DEF_ID, "2", Map.of()));

    verify(handler).onFinished(any(), any());
  }

  @Test
  @DisplayName("配置单据ID变量时按变量取值定位单据")
  void usesBusinessIdVariableWhenConfigured() {
    when(handler.businessType()).thenReturn(BUSINESS_TYPE);
    when(bindingService.findEnabled("leaveRequest")).thenReturn(binding("orderId"));
    when(handler.load("99")).thenReturn("entity");

    listener()
        .onEvent(
            finishEvent(
                FlowableEngineEventType.PROCESS_COMPLETED, DEF_ID, "2", Map.of("orderId", 99)));

    verify(handler).onFinished(any(), any());
  }

  @Test
  @DisplayName("取消事件标记 cancelled=true")
  void marksCancelledFlag() {
    when(handler.businessType()).thenReturn(BUSINESS_TYPE);
    when(bindingService.findEnabled("leaveRequest")).thenReturn(binding(null));
    when(handler.load("2")).thenReturn("entity");
    ArgumentCaptor<ProcessFinishedEvent> captor =
        ArgumentCaptor.forClass(ProcessFinishedEvent.class);

    listener()
        .onEvent(finishEvent(FlowableEngineEventType.PROCESS_CANCELLED, DEF_ID, "2", Map.of()));

    verify(handler).onFinished(any(), captor.capture());
    assertThat(captor.getValue().cancelled()).isTrue();
    assertThat(captor.getValue().businessType()).isEqualTo(BUSINESS_TYPE);
  }

  @Test
  @DisplayName("未绑定业务的流程不触发回写")
  void skipsUnboundProcess() {
    when(handler.businessType()).thenReturn(BUSINESS_TYPE);
    when(bindingService.findEnabled("leaveRequest")).thenReturn(null);

    listener()
        .onEvent(finishEvent(FlowableEngineEventType.PROCESS_COMPLETED, DEF_ID, "2", Map.of()));

    verify(handler, never()).onFinished(any(), any());
  }

  @Test
  @DisplayName("绑定业务类型无处理器时跳过并记录")
  void skipsWhenNoHandler() {
    when(handler.businessType()).thenReturn("other_business");
    when(bindingService.findEnabled("leaveRequest")).thenReturn(binding(null));

    listener()
        .onEvent(finishEvent(FlowableEngineEventType.PROCESS_COMPLETED, DEF_ID, "2", Map.of()));

    verify(handler, never()).onFinished(any(), any());
  }

  @Test
  @DisplayName("非结束类事件不分发")
  void ignoresNonFinishEvent() {
    listener()
        .onEvent(finishEvent(FlowableEngineEventType.ACTIVITY_COMPLETED, DEF_ID, "2", Map.of()));

    verify(bindingService, never()).findEnabled(anyString());
  }

  @Test
  @DisplayName("取不到单据ID时跳过")
  void skipsWithoutBusinessId() {
    when(handler.businessType()).thenReturn(BUSINESS_TYPE);
    when(bindingService.findEnabled("leaveRequest")).thenReturn(binding(null));

    listener()
        .onEvent(finishEvent(FlowableEngineEventType.PROCESS_COMPLETED, DEF_ID, null, Map.of()));

    verify(handler, never()).load(anyString());
  }

  @Test
  @DisplayName("处理器异常不外抛")
  void swallowsHandlerException() {
    when(handler.businessType()).thenReturn(BUSINESS_TYPE);
    when(bindingService.findEnabled("leaveRequest")).thenReturn(binding(null));
    when(handler.load("2")).thenReturn("entity");
    org.mockito.Mockito.doThrow(new RuntimeException("回写失败"))
        .when(handler)
        .onFinished(any(), any());

    assertThatCode(
            () ->
                listener()
                    .onEvent(
                        finishEvent(
                            FlowableEngineEventType.PROCESS_COMPLETED, DEF_ID, "2", Map.of())))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("flowable 未启用（无绑定服务）时不报错")
  void toleratesMissingBindingService() {
    when(bindingServiceProvider.getIfAvailable()).thenReturn(null);
    ProcessLifecycleListener listener =
        new ProcessLifecycleListener(List.of(handler), bindingServiceProvider);

    assertThatCode(
            () ->
                listener.onEvent(
                    finishEvent(FlowableEngineEventType.PROCESS_COMPLETED, DEF_ID, "2", Map.of())))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("同一业务类型重复注册时启动即报错")
  void rejectsDuplicateHandler() {
    ProcessResultHandler<String> other = mock(ProcessResultHandler.class);
    when(handler.businessType()).thenReturn(BUSINESS_TYPE);
    when(other.businessType()).thenReturn(BUSINESS_TYPE);

    assertThatThrownBy(
            () -> new ProcessLifecycleListener(List.of(handler, other), bindingServiceProvider))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("同一业务类型注册了多个结果处理器");
  }
}
