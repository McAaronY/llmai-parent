package com.yangyun.llmai.erp.context;

/**
 * ERP 租户上下文。
 *
 * <p>ERP 只有租户维度，没有工厂维度——物料、BOM、供应商都是集团级主数据。 这与 MES 的 {@code MesFactoryContext}（租户 + 工厂两级）不同。
 *
 * <p>为什么不复用 MES 的上下文：ERP 是 MES 的上游，若 ERP 反向依赖 MES 的上下文类， 会形成模块环。两边各自持有自己的上下文，由 app 层的拦截器分别注入。
 *
 * <p>一期单工厂，默认租户固定为 1；将来接入真实登录态时， 由拦截器调用 {@link #setScope} 写入，Service 侧代码不用改。
 */
public final class ErpTenantContext {

  /** 默认租户，一期单租户场景。 */
  private static final long DEFAULT_TENANT_ID = 1L;

  private static final ThreadLocal<Long> CURRENT = new ThreadLocal<>();

  private ErpTenantContext() {}

  /** 取当前租户ID，未设置时返回默认租户。 */
  public static long currentTenantId() {
    Long tenantId = CURRENT.get();
    return tenantId == null ? DEFAULT_TENANT_ID : tenantId;
  }

  /** 写入当前租户，由 Web 层拦截器调用。 */
  public static void setScope(Long tenantId) {
    if (tenantId == null) {
      CURRENT.remove();
      return;
    }
    CURRENT.set(tenantId);
  }

  /** 清理上下文，必须在请求结束时调用，避免线程复用串号。 */
  public static void clear() {
    CURRENT.remove();
  }
}
