package com.yangyun.app.security;

import com.yangyun.llmai.rbac.entity.RbacApiPermissionEntity;
import com.yangyun.llmai.rbac.service.RbacService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * RBAC API 权限过滤器。
 *
 * <p>在 Spring Security 认证链之后，对已登录请求做「按接口权限点」的细粒度鉴权：</p>
 * <ul>
 *   <li>仅处理 {@code /api/**} 请求（公开接口/非 api 路径直接放行）；</li>
 *   <li>用 {@code RbacService.findMatchingPermission(method, uri)} 匹配权限点，
 *       未命中任何权限点表示无约束 → 放行；</li>
 *   <li>命中权限点后，用 {@code RbacService.isAllowed(perm, userRoles)} 校验用户角色
 *       是否在允许角色集合内；用户拥有 {@code admin} 超管角色时直接放行；</li>
 *   <li>未通过 → 403 + 统一 {@link Result} 结构。</li>
 * </ul>
 */
@Component
public class RbacPermissionFilter extends OncePerRequestFilter {

    private final RbacService rbacService;
    private final ObjectMapper objectMapper;

    public RbacPermissionFilter(RbacService rbacService, ObjectMapper objectMapper) {
        this.rbacService = rbacService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (!uri.startsWith("/api/")) {
            chain.doFilter(request, response);
            return;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        // 未认证请求由 Security 的 401 处理器兜底，这里直接放行
        if (auth == null || !auth.isAuthenticated()) {
            chain.doFilter(request, response);
            return;
        }

        RbacApiPermissionEntity perm = rbacService.findMatchingPermission(request.getMethod(), uri);
        if (perm == null) {
            // 无权限点约束 → 放行
            chain.doFilter(request, response);
            return;
        }

        Set<String> userRoles = extractRoleCodes(auth);
        // 超管/最高业务角色（admin、CEO）直接放行
        if (RbacService.isSuperRole(userRoles)) {
            chain.doFilter(request, response);
            return;
        }
        if (rbacService.isAllowed(perm, userRoles)) {
            chain.doFilter(request, response);
            return;
        }
        writeForbidden(response, "需要管理员权限或对应角色权限");
    }

    /** 从 Spring Security authorities 提取角色编码集合（去 ROLE_ 前缀，统一小写）。 */
    private Set<String> extractRoleCodes(Authentication auth) {
        Set<String> roles = new HashSet<>();
        Collection<? extends GrantedAuthority> authorities = auth.getAuthorities();
        if (authorities == null) {
            return roles;
        }
        for (GrantedAuthority a : authorities) {
            String role = a.getAuthority();
            if (role != null && role.startsWith("ROLE_")) {
                roles.add(role.substring(5).toLowerCase());
            } else if (role != null && !role.isBlank()) {
                roles.add(role.toLowerCase());
            }
        }
        return roles;
    }

    private void writeForbidden(HttpServletResponse resp, String message) throws IOException {
        resp.setStatus(HttpStatus.FORBIDDEN.value());
        resp.setContentType(MediaType.APPLICATION_JSON_VALUE);
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(resp.getWriter(), Map.of("code", 403, "message", message));
    }
}