package com.yangyun.llmai.common.event;

/**
 * 用户账号状态已变更事件（启用 / 禁用）。
 *
 * <p>禁用时由用户管理服务发布，由持有登录会话存储的实现方监听并清除该用户全部服务端会话， 使已签发的 JWT 立即失效（立即下线）；启用时发布本事件无副作用（本来就没有会话）。
 *
 * <p>放在 {@code llmai-common} 是为了让 {@code llmai-user}（发布方）与 {@code app}（监听方） 共享事件类型，避免模块间反向依赖。
 *
 * @param userId 用户主键
 * @param username 用户名（日志排查用）
 * @param status 变更后的状态：enabled / disabled
 */
public record UserStatusChangedEvent(Long userId, String username, String status) {}
