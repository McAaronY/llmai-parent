package com.yangyun.llmai.flowable.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.web.BusinessException;
import java.util.Map;
import org.flowable.bpmn.model.UserTask;
import org.flowable.engine.delegate.DelegateExecution;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * FlowableServiceTaskDelegate 单元测试：通用服务任务委托。
 *
 * <p>覆盖点：log 策略记录日志、script 策略在无 Groovy 引擎时给出可读提示、 taskType 缺失/不支持时抛业务异常。引擎 mock，不依赖真实数据库。
 */
class FlowableServiceTaskDelegateTest {

  private final FlowableServiceTaskDelegate delegate = new FlowableServiceTaskDelegate();

  private DelegateExecution execution;

  @BeforeEach
  void setUp() {
    execution = mock(DelegateExecution.class);
    UserTask task = new UserTask();
    task.setId("svc-node");
    when(execution.getCurrentFlowElement()).thenReturn(task);
  }

  @Test
  void missingTaskTypeThrowsBusinessError() {
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_TYPE)).thenReturn(null);

    assertThatThrownBy(() -> delegate.execute(execution))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("taskType");
  }

  @Test
  void unsupportedTaskTypeThrowsBusinessError() {
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_TYPE)).thenReturn("unknown");

    assertThatThrownBy(() -> delegate.execute(execution))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("unknown");
  }

  @Test
  void logStrategyWithMessageAndPlaceholder() {
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_TYPE))
        .thenReturn(FlowableServiceTaskDelegate.TYPE_LOG);
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_MESSAGE))
        .thenReturn("订单 ${orderNo} 已提交");
    when(execution.getVariable("orderNo")).thenReturn("A001");
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_LOG_LEVEL)).thenReturn("info");

    delegate.execute(execution);

    // 占位符替换不抛异常即通过（日志输出由 slf4j 处理，不在此断言）
  }

  @Test
  void logStrategyWithMissingMessage() {
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_TYPE))
        .thenReturn(FlowableServiceTaskDelegate.TYPE_LOG);
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_MESSAGE)).thenReturn(null);

    // 消息缺失不抛异常，用默认文案
    delegate.execute(execution);
  }

  @Test
  void scriptStrategyExecutesGroovyAndSetsResultVariable() {
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_TYPE))
        .thenReturn(FlowableServiceTaskDelegate.TYPE_SCRIPT);
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_SCRIPT))
        .thenReturn("return 1 + 1");
    when(execution.getVariables()).thenReturn(Map.of());

    delegate.execute(execution);

    // Groovy 引擎已引入，脚本应执行并把结果写入缺省变量 scriptResult
    org.mockito.ArgumentCaptor<Object> captor = org.mockito.ArgumentCaptor.forClass(Object.class);
    org.mockito.Mockito.verify(execution)
        .setVariable(org.mockito.ArgumentMatchers.eq("scriptResult"), captor.capture());
    assertThat(captor.getValue()).isEqualTo(2);
  }

  @Test
  void scriptStrategyWithoutScriptThrows() {
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_TYPE))
        .thenReturn(FlowableServiceTaskDelegate.TYPE_SCRIPT);
    when(execution.getVariable(FlowableServiceTaskDelegate.VAR_TASK_SCRIPT)).thenReturn(null);

    assertThatThrownBy(() -> delegate.execute(execution))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("taskScript");
  }
}
