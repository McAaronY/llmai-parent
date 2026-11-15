package com.yangyun.llmai.common.security;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Component;
import com.yangyun.llmai.common.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;

/**
 * JWT 工具（对应 Go internal/server/tokenutils.go，HS256 + 自定义 claims）。
 *
 * <p>
 * claims：{@code user_id}、{@code username}、{@code role}；
 * 标准声明：exp=now+2h、iat=now、nbf=now、iss="go-web-server"、sub=username。 解析只接受 HMAC
 * 签名算法（verifyWith(SecretKey) 天然拒绝非 HMAC alg）。"
 * </p>
 */
@Slf4j
@Component
public class JwtService {

    public static final String ISSUER = "go-web-server";
    public static final long EXPIRE_SECONDS = 2 * 3600L; // 2 小时

    private final SecretKey key;

    public JwtService(AppProperties props) {
        this.key = Keys.hmacShaKeyFor(props.getJwtSecret().getBytes(StandardCharsets.UTF_8));
    }

    /** 签发 token。 */
    public String generate(long userId, String username, String role) {
        return generate(userId, username, role, 0);
    }

    /**
     * 签发 token（带密码版本号）。
     * <p>
     * 修改密码后版本号会自增，校验时与 DB 实时值比对， 不一致即视为旧 token 失效。
     * </p>
     */
    public String generate(long userId, String username, String role, int passwordVersion) {
        return generate(userId, username, role, null, passwordVersion);
    }

    /**
     * 签发 token（多角色版）。
     * <p>
     * 把 {@code users.role} 与 RBAC 多角色合并成 {@code roles} 数组写入 claims，
     * 同时保留 {@code role} 字段兼容旧前端。extraRoles 为 {@code null} 时仅用主角色。
     * </p>
     */
    public String generate(long userId, String username, String role, java.util.Set<String> extraRoles,
            int passwordVersion) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("user_id", userId);
        claims.put("username", username);
        claims.put("role", role);
        // 合并多角色：主角色 + RBAC 附加角色，去重，统一小写
        java.util.Set<String> all = new java.util.LinkedHashSet<>();
        if (role != null && !role.isBlank()) {
            all.add(role.trim().toLowerCase());
        }
        if (extraRoles != null) {
            for (String r : extraRoles) {
                if (r != null && !r.isBlank()) {
                    all.add(r.trim().toLowerCase());
                }
            }
        }
        claims.put("roles", new java.util.ArrayList<>(all));
        claims.put("password_version", passwordVersion);

        Date now = new Date();
        return Jwts.builder().claims(claims).subject(username).issuer(ISSUER).issuedAt(now)
                .notBefore(now).expiration(new Date(now.getTime() + EXPIRE_SECONDS * 1000))
                .signWith(key, Jwts.SIG.HS256).compact();
    }

    /** 解析并验签（仅 HMAC），失败/过期抛出 JjwtException。 */
    public Claims parse(String token) {
        return Jwts.parser().verifyWith(key).requireIssuer(ISSUER).build().parseSignedClaims(token)
                .getPayload();
    }
}
