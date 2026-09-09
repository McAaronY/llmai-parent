package com.yangyun.llmai.auth.dto;

import com.yangyun.llmai.common.db.entity.UserEntity;

import java.time.Instant;

/**
 * 当前登录用户信息响应（GET /auth/me）。
 *
 * <p>字段按需追加。新增字段时只动 record 与本文件，不影响 controller 外层包装，
 * 前端解析路径 {@code data.xxx} 保持稳定。</p>
 *
 * @param userId          用户主键（来自 JWT claims，与 DB 一致）
 * @param username        用户名（实时查 DB，反映最新 username —— 若未来允许改用户名）
 * @param role            角色（实时查 DB；为空时回落 'user'，与 login 行为对齐）
 * @param passwordVersion 密码版本号（实时查 DB，配合"改密后旧 token 失效"机制）
 * @param issuedAt        JWT 签发时间（秒，0 表示未知）
 * @param expiresAt       JWT 过期时间（秒，0 表示未知）
 */
public record CurrentUserResponse(
        Long userId,
        String username,
        String role,
        Integer passwordVersion,
        Long issuedAt,
        Long expiresAt) {

    /**
     * 安全从 {@link Number}（Integer/Long 都可能，jjwt 行为）取 long 值，null/非数字则返回 0。
     */
    private static long safeLong(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        return 0L;
    }

    /**
     * 工厂：从 DB 用户 + JWT claims 构造。
     *
     * @param user       数据库实时用户实体（提供 username/role/passwordVersion）
     * @param jwtUserId  JWT claims 中的 user_id（与 user.id 强一致，作为兜底）
     * @param jwtIat     JWT 签发时间（秒）
     * @param jwtExp     JWT 过期时间（秒）
     */
    public static CurrentUserResponse of(UserEntity user, long jwtUserId, long jwtIat, long jwtExp) {
        long userId = user.getId() != null ? user.getId() : jwtUserId;
        return new CurrentUserResponse(
                userId,
                user.getUsername(),
                user.getRole() == null || user.getRole().isBlank() ? "user" : user.getRole(),
                user.getPasswordVersion() == null ? 0 : user.getPasswordVersion(),
                jwtIat,
                jwtExp);
    }

    /**
     * 重载：直接从 claims Map 解析（兼容 Map 里的 Number 类型）。
     */
    public static CurrentUserResponse of(UserEntity user, Object userIdClaim, Object iatClaim, Object expClaim) {
        return of(user, safeLong(userIdClaim), safeLong(iatClaim), safeLong(expClaim));
    }

    /** 给前端展示用的当前时间锚点（毫秒），便于排查时间相关问题。不计入业务字段。 */
    public long serverNowMillis() {
        return Instant.now().toEpochMilli();
    }
}