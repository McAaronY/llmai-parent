package com.yangyun.llmai.common.event;

/**
 * 用户密码已修改事件。
 *
 * <p>密码自增 {@code passwordVersion} 后发布，由持有登录会话存储的实现方监听，
 * 用于清除该用户的全部服务端登录会话（旧 JWT 立即失效）。</p>
 *
 * <p>放在 {@code llmai-common} 是为了让 {@code llmai-auth}（发布方）与 {@code app}
 * （监听方）共享事件类型，而不必让 {@code llmai-auth} 反向依赖 Redis 相关模块。</p>
 *
 * @param userId 用户主键
 * @param username 用户名（日志排查用）
 */
public record PasswordChangedEvent(Long userId, String username) {
}