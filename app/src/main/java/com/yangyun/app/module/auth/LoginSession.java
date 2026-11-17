package com.yangyun.app.module.auth;

import java.time.Instant;

/**
 * 服务端登录会话（存 Redis，key {@code llmai:login:session:<tokenHash>}）。
 *
 * <p>只保存登录态需要的最小信息，**不保存 token 明文**：
 * {@code tokenHash} 由 {@code LoginSessionStore} 用 SHA-256 计算后拼进 key。</p>
 *
 * @param userId 用户主键
 * @param username 用户名（与 JWT 的 {@code sub}/{@code username} 一致）
 * @param role 主角色（{@code users.role}，用于展示，鉴权仍以 JWT 的 {@code roles} 为准）
 * @param passwordVersion 签发 token 时的密码版本号，用于识别"改密后旧 token"
 * @param loginAt 登录时间
 * @param expiresAt 会话过期时间（与 JWT exp 对齐）
 * @param clientIp 登录来源 IP（{@code X-Forwarded-For} 首个地址优先）
 * @param userAgent 登录来源 User-Agent，超长已截断
 */
public record LoginSession(
        Long userId,
        String username,
        String role,
        int passwordVersion,
        Instant loginAt,
        Instant expiresAt,
        String clientIp,
        String userAgent) {
}