package com.yangyun.app.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Map;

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
}
