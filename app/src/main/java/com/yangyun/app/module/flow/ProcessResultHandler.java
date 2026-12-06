package com.yangyun.app.module.flow;

/**
 * 业务流程结果处理器：流程结束后的业务回写扩展点。
 *
 * <p>泛型参数 {@code T} 是该业务的单据类型（如 {@code LeaveRequestEntity}）。 监听器按流程 key 查到绑定配置的
 * businessType，再找对应处理器； 处理器只负责「按单据 ID 加载实体」和「回写」，不关心流程引擎细节。
 *
 * <p>约定：
 *
 * <ul>
 *   <li>{@link #businessType()} 必须与 {@code flowable_process_bindings.business_type} 一致；
 *   <li>{@link #load} 返回 null 表示单据不存在，监听器会跳过本次回调；
 *   <li>实现方不得抛异常打断流程，监听器已做兜底；
 *   <li>同一 businessType 只允许一个实现，重复注册会在启动时报错。
 * </ul>
 *
 * @param <T> 业务单据类型
 */
public interface ProcessResultHandler<T> {

  /** 本处理器负责的业务类型编码，如 oa_leave。 */
  String businessType();

  /**
   * 按业务单据 ID 加载单据。
   *
   * @param businessId 由绑定配置决定来源：配置了 business_id_variable 则取该变量，否则取流程实例 businessKey
   * @return 单据实体；不存在返回 null
   */
  T load(String businessId);

  /**
   * 流程结束时回调。
   *
   * @param entity 由 {@link #load} 加载的单据（保证非空）
   * @param event 流程结束事件（含绑定配置、变量快照、是否被取消）
   */
  void onFinished(T entity, ProcessFinishedEvent event);
}
