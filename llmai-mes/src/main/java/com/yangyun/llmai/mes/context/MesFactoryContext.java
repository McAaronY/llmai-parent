package com.yangyun.llmai.mes.context;

/**
 * 当前请求的租户与工厂上下文。
 *
 * <p>依据《MES 系统模块与数据表设计说明》设计原则 5「隔离与权限」：所有业务表带 {@code tenant_id} 与 {@code
 * factory_id}，数据和菜单都按工厂隔离。本类是这两个值在业务代码里的唯一来源， Service 不再各自拼默认值，避免同一工厂在不同链路取到不同 ID。
 *
 * <h3>一期实现说明</h3>
 *
 * <p>一期是单工厂部署，{@link #DEFAULT_FACTORY_ID} 与 {@link #DEFAULT_TENANT_ID} 是固定值， {@code
 * MesFactoryInterceptor} 直接把默认值写入线程上下文。后续接多工厂时，只需把拦截器换成 「按登录用户查其所属工厂」的实现，Service
 * 层无需改动——这是把取值收敛到本类的目的。
 *
 * <h3>线程安全</h3>
 *
 * <p>用 {@link ThreadLocal} 保存，拦截器在请求结束时必须调 {@link #clear()} 清理。 Web
 * 容器复用线程，漏清理会让下一个请求读到上一个用户的工厂，属于越权风险。
 */
public final class MesFactoryContext {

  /** 一期默认工厂ID：单工厂部署下的固定值，与 015 迁移脚本的种子工厂一致。 */
  public static final long DEFAULT_FACTORY_ID = 1L;

  /** 一期默认租户ID：单租户部署下的固定值。 */
  public static final long DEFAULT_TENANT_ID = 1L;

  /**
   * 未设置上下文时的兜底工厂ID。
   *
   * <p>定时任务、消息消费等非 HTTP 线程不会经过拦截器，此时读到的就是本值。 一期单工厂下与默认值相同，行为正确； 多工厂上线后这类入口必须自行 {@link
   * #set}，否则会落到错误工厂。
   */
  private static final ThreadLocal<FactoryScope> CURRENT = new ThreadLocal<>();

  private MesFactoryContext() {}

  /**
   * 写入当前线程的工厂上下文。
   *
   * @param tenantId 租户ID
   * @param factoryId 工厂ID
   */
  public static void set(long tenantId, long factoryId) {
    CURRENT.set(new FactoryScope(tenantId, factoryId));
  }

  /**
   * 写入一期默认上下文（单工厂部署）。
   *
   * <p>供拦截器与非 HTTP 入口复用，避免各处散落 {@code set(DEFAULT_TENANT_ID, DEFAULT_FACTORY_ID)}。
   */
  public static void setDefault() {
    set(DEFAULT_TENANT_ID, DEFAULT_FACTORY_ID);
  }

  /** 清理当前线程上下文，必须在请求结束时调用。 */
  public static void clear() {
    CURRENT.remove();
  }

  /**
   * 当前工厂ID，未设置时回落到 {@link #DEFAULT_FACTORY_ID}。
   *
   * @return 工厂ID
   */
  public static long currentFactoryId() {
    FactoryScope scope = CURRENT.get();
    return scope == null ? DEFAULT_FACTORY_ID : scope.factoryId;
  }

  /**
   * 当前租户ID，未设置时回落到 {@link #DEFAULT_TENANT_ID}。
   *
   * @return 租户ID
   */
  public static long currentTenantId() {
    FactoryScope scope = CURRENT.get();
    return scope == null ? DEFAULT_TENANT_ID : scope.tenantId;
  }

  /** 工厂上下文快照。 */
  private record FactoryScope(long tenantId, long factoryId) {}
}
