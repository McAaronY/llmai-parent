package com.yangyun.llmai.common.db;

/**
 * 用户账号状态取值（对应 {@code users.status} 列）。
 *
 * <p>该字段被登录校验、鉴权回退校验、用户管理接口与会话清理共同使用，集中在此避免字符串在多处硬编码漂移。
 */
public final class AccountStatus {

  /** 启用：可正常登录与访问。 */
  public static final String ENABLED = "enabled";

  /** 禁用：拒绝登录，且已签发 token 立即失效。 */
  public static final String DISABLED = "disabled";

  /** 已逻辑删除：拒绝登录，用户名释放。 */
  public static final String DELETED = "deleted";

  private AccountStatus() {}

  /**
   * 是否为不可登录状态（禁用或已删除）。
   *
   * @param status 账号状态，可为 {@code null}
   * @return 禁用或已删除返回 {@code true}；启用或历史数据未填返回 {@code false}
   */
  public static boolean isBlocked(String status) {
    return DISABLED.equals(status) || DELETED.equals(status);
  }
}
