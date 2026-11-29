package com.yangyun.llmai.flowable.service;

import java.util.List;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * 当前登录用户读取（flowable 模块内部版）。
 *
 * <p>JWT 由 llmai-auth 签发：{@code sub}=userId、{@code username}、{@code roles}（RBAC 多角色数组， 登录时合并主角色）。与
 * app 模块 SecurityUtils 同源，不跨模块依赖。
 */
final class CurrentUser {

  private static final String ANONYMOUS = "anonymous";

  private CurrentUser() {}

  /** 当前用户 ID；未认证返回 "anonymous"。 */
  static String id() {
    Jwt jwt = jwt();
    if (jwt == null) {
      return ANONYMOUS;
    }
    Object userId = jwt.getClaims().get("user_id");
    return userId == null ? jwt.getSubject() : userId.toString();
  }

  /** 当前用户角色编码列表；未认证返回空。 */
  static List<String> roles() {
    Jwt jwt = jwt();
    if (jwt == null) {
      return List.of();
    }
    Object roles = jwt.getClaims().get("roles");
    if (roles instanceof List<?> list) {
      return list.stream().map(String::valueOf).toList();
    }
    String single = jwt.getClaimAsString("role");
    return single == null ? List.of() : List.of(single);
  }

  private static Jwt jwt() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && auth.getPrincipal() instanceof Jwt jwt) {
      return jwt;
    }
    return null;
  }
}
