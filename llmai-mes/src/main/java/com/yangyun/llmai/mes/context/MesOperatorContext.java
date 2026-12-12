package com.yangyun.llmai.mes.context;

/**
 * 当前操作人上下文。
 *
 * <p>报工、派工、状态流转都要把操作人写进业务表与审计日志。取值口径与 {@code app} 模块的 {@code SecurityUtils.getCurrentUserId()}
 * 一致（JWT 的 {@code user_id} claim），但 MES 模块不依赖 {@code app}，故由 Web 层在拦截器里解析后注入本类。
 *
 * <p>与 {@link MesFactoryContext} 分开的理由：工厂是<strong>数据边界</strong>（决定能看哪些行），
 * 操作人是<strong>审计归属</strong>（决定这行是谁写的）。两者生命周期与变更频率不同， 混在一个类里会导致「换工厂但操作人没变」这类场景要整体重建上下文。
 *
 * @see MesFactoryContext
 */
public final class MesOperatorContext {

  /** 匿名或解析失败时的操作人ID，与 file_records.uploader_id 的既有口径一致。 */
  public static final long ANONYMOUS_OPERATOR_ID = 0L;

  private static final ThreadLocal<Operator> CURRENT = new ThreadLocal<>();

  private MesOperatorContext() {}

  /**
   * 写入当前线程的操作人。
   *
   * @param operatorId 操作人ID，非正数按匿名处理
   * @param operatorName 操作人名称，可为空
   */
  public static void set(Long operatorId, String operatorName) {
    long id = operatorId == null || operatorId <= 0 ? ANONYMOUS_OPERATOR_ID : operatorId;
    CURRENT.set(new Operator(id, operatorName));
  }

  /** 清理当前线程上下文，必须在请求结束时调用。 */
  public static void clear() {
    CURRENT.remove();
  }

  /**
   * 当前操作人ID，未设置时返回 {@link #ANONYMOUS_OPERATOR_ID}。
   *
   * @return 操作人ID
   */
  public static long currentOperatorId() {
    Operator op = CURRENT.get();
    return op == null ? ANONYMOUS_OPERATOR_ID : op.id();
  }

  /**
   * 当前操作人名称，未设置时返回 {@code null}。
   *
   * @return 操作人名称
   */
  public static String currentOperatorName() {
    Operator op = CURRENT.get();
    return op == null ? null : op.name();
  }

  /** 操作人快照。 */
  private record Operator(long id, String name) {}
}
