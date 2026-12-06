package com.yangyun.app.module.flow;

import com.yangyun.llmai.flowable.entity.FlowableProcessBindingEntity;
import com.yangyun.llmai.flowable.service.ProcessBindingService;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.flowable.common.engine.api.delegate.event.FlowableEngineEventType;
import org.flowable.common.engine.api.delegate.event.FlowableEvent;
import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.event.FlowableProcessEngineEvent;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 流程生命周期监听器（通用，不含任何业务字段）。
 *
 * <p>职责只有一件：流程结束/被取消时，按流程定义 key 查 {@code flowable_process_bindings} 拿到业务类型，再分发到对应 {@link
 * ProcessResultHandler} 回写业务表。
 *
 * <p>为什么不写具体业务：如果把请假写进监听器，接离职、报销就得不断新增监听器并改本类。 现在新增业务流程只需新增一个 handler 实现类，本类无需改动。
 *
 * <p>任务办理人指派不在这里：由 flowable 模块的 {@code ProcessEventListener} 按节点配置 的 {@code assignee_variable}
 * 处理，属于节点级能力。
 *
 * <p>异常策略：回调异常只记日志不外抛，避免业务回写失败导致流程回滚。
 */
@Slf4j
@Component
public class ProcessLifecycleListener
    implements org.flowable.common.engine.api.delegate.event.FlowableEventListener {

  /** businessType -> 结果处理器。各业务单据类型不同，存入时退化为通配符，取用由 dispatch 捕获。 */
  private final Map<String, ProcessResultHandler<?>> handlers;

  /** 绑定配置服务；flowable 未启用时为空。 */
  private final ObjectProvider<ProcessBindingService> bindingServiceProvider;

  public ProcessLifecycleListener(
      List<ProcessResultHandler<?>> resultHandlers,
      ObjectProvider<ProcessBindingService> bindingServiceProvider) {
    this.bindingServiceProvider = bindingServiceProvider;
    Map<String, ProcessResultHandler<?>> map = new HashMap<>();
    for (ProcessResultHandler<?> handler : resultHandlers) {
      ProcessResultHandler<?> previous = map.put(handler.businessType(), handler);
      if (previous != null) {
        throw new IllegalStateException(
            "同一业务类型注册了多个结果处理器: businessType="
                + handler.businessType()
                + " ("
                + previous.getClass().getSimpleName()
                + " / "
                + handler.getClass().getSimpleName()
                + ")");
      }
    }
    this.handlers = map;
  }

  @Override
  public void onEvent(FlowableEvent event) {
    if (!(event.getType() instanceof FlowableEngineEventType type) || !isFinishEvent(type)) {
      return;
    }
    if (!(event instanceof FlowableProcessEngineEvent processEvent)) {
      return;
    }
    DelegateExecution execution = processEvent.getExecution();
    if (execution == null) {
      return;
    }
    ProcessBindingService bindingService = bindingServiceProvider.getIfAvailable();
    if (bindingService == null) {
      return;
    }
    String processKey = processKeyOf(execution.getProcessDefinitionId());
    FlowableProcessBindingEntity binding = bindingService.findEnabled(processKey);
    if (binding == null) {
      // 未绑定业务的流程属通用流程，结束时不回写任何业务表
      return;
    }
    ProcessResultHandler<?> handler = handlers.get(binding.getBusinessType());
    if (handler == null) {
      log.warn(
          "流程绑定了业务类型但没有对应处理器，跳过回写: key={} businessType={}", processKey, binding.getBusinessType());
      return;
    }
    ProcessFinishedEvent finishedEvent =
        new ProcessFinishedEvent(
            execution.getProcessInstanceId(),
            execution.getProcessInstanceBusinessKey(),
            type == FlowableEngineEventType.PROCESS_CANCELLED,
            binding,
            execution.getVariables(),
            new Date());
    safeRun(
        () -> dispatch(handler, finishedEvent),
        "流程结束回调业务处理器失败: key=" + processKey + " instanceId=" + finishedEvent.processInstanceId());
  }

  /**
   * 调用业务处理器。
   *
   * <p>{@code T} 由调用方把 {@code ProcessResultHandler<?>} 传入私有泛型方法后捕获， 使 {@link
   * ProcessResultHandler#load} 与 {@link ProcessResultHandler#onFinished} 用同一个具体类型， 业务侧因此能拿到强类型实体。
   */
  private <T> void dispatch(ProcessResultHandler<T> handler, ProcessFinishedEvent event) {
    String businessId = event.businessId();
    if (businessId == null || businessId.isBlank()) {
      log.warn(
          "流程结束但取不到业务单据ID，跳过回调: key={} instanceId={}",
          event.processKey(),
          event.processInstanceId());
      return;
    }
    T entity = handler.load(businessId);
    if (entity == null) {
      log.warn(
          "流程结束但业务单据不存在，跳过回调: businessType={} businessId={}", event.businessType(), businessId);
      return;
    }
    handler.onFinished(entity, event);
  }

  /** 是否属于「流程结束」类事件。 */
  private boolean isFinishEvent(FlowableEngineEventType type) {
    return type == FlowableEngineEventType.PROCESS_COMPLETED
        || type == FlowableEngineEventType.PROCESS_COMPLETED_WITH_TERMINATE_END_EVENT
        || type == FlowableEngineEventType.PROCESS_CANCELLED;
  }

  /** 流程定义 ID 形如 leaveRequest:5:242，取第一个冒号前的部分即 key。 */
  private String processKeyOf(String processDefinitionId) {
    if (processDefinitionId == null) {
      return null;
    }
    int idx = processDefinitionId.indexOf(':');
    return idx < 0 ? processDefinitionId : processDefinitionId.substring(0, idx);
  }

  /** 回调异常只记日志，不影响流程推进。 */
  private void safeRun(Runnable action, String message) {
    try {
      action.run();
    } catch (Exception e) {
      log.error(message, e);
    }
  }

  @Override
  public boolean isFailOnException() {
    return false;
  }

  @Override
  public boolean isFireOnTransactionLifecycleEvent() {
    return false;
  }

  /** 不走事务生命周期分发（isFireOnTransactionLifecycleEvent=false），本方法不会被调用。 */
  @Override
  public String getOnTransaction() {
    return null;
  }

  /** 只订阅流程结束三类事件。 */
  @Override
  public List<FlowableEngineEventType> getTypes() {
    return List.of(
        FlowableEngineEventType.PROCESS_COMPLETED,
        FlowableEngineEventType.PROCESS_COMPLETED_WITH_TERMINATE_END_EVENT,
        FlowableEngineEventType.PROCESS_CANCELLED);
  }
}
