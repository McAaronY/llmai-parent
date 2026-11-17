package com.yangyun.app.security;

import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
public class SecurityUtils {

    public static String getCurrentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
            return "anonymous";
        }
        Object userId = jwt.getClaims().get("user_id");
        return userId == null ? jwt.getSubject() : userId.toString();
    }

    /** 当前登录用户名（token 的 sub 与 username claim）。 */
    public static String getCurrentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
            return "anonymous";
        }
        return jwt.getClaimAsString("username");
    }

    public static Map<String, Object> getCurrentUserClaims() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
            return Map.of();
        }
        return jwt.getClaims();
    }

    /**
     * 当前请求携带的原始 Bearer token（登出删会话用）。
     *
     * @return token 原文；未认证或非 JWT 认证返回 {@code null}
     */
    public static String getCurrentToken() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            return jwtAuth.getToken().getTokenValue();
        }
        return null;
    }
}
