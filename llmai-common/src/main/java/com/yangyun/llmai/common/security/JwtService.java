package com.yangyun.llmai.common.security;

import com.yangyun.llmai.common.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

/**
 * JWT 工具（对应 Go internal/server/tokenutils.go，HS256 + 自定义 claims）。
 *
 * <p>claims：{@code user_id}、{@code username}、{@code role}；
 * 标准声明：exp=now+2h、iat=now、nbf=now、iss="go-web-server"、sub=username。
 * 解析只接受 HMAC 签名算法（verifyWith(SecretKey) 天然拒绝非 HMAC alg）。"</p>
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
     * <p>修改密码后版本号会自增，校验时与 DB 实时值比对，
     * 不一致即视为旧 token 失效。</p>
     */
    public String generate(long userId, String username, String role, int passwordVersion) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("user_id", userId);
        claims.put("username", username);
        claims.put("role", role);
        claims.put("password_version", passwordVersion);

        Date now = new Date();
        return Jwts.builder()
                .claims(claims)
                .subject(username)
                .issuer(ISSUER)
                .issuedAt(now)
                .notBefore(now)
                .expiration(new Date(now.getTime() + EXPIRE_SECONDS * 1000))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /** 解析并验签（仅 HMAC），失败/过期抛出 JjwtException。 */
    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .requireIssuer(ISSUER)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
