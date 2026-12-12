package com.yangyun.app.config.mes;

import com.yangyun.llmai.mes.context.MesFactoryContext;
import com.yangyun.llmai.mes.context.MesOperatorContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * MES 请求上下文拦截器：为每个请求注入租户、工厂与操作人。
 *
 * <p>MES 所有业务表都带 {@code tenant_id} 与 {@code factory_id}（设计文档 §4.1 与原则 5「隔离与权限」）， Service 统一从 {@link
 * MesFactoryContext} 取值，不在业务代码里拼默认值。 本拦截器是这两个值在 HTTP 链路上的唯一写入口。
 *
 * <h3>为什么用拦截器而不是 MyBatis 拦截器自动加条件</h3>
 *
 * <p>一期是单工厂，注入的是固定值，自动改写 SQL 反而让「这条查询到底带了什么条件」变得不透明。 显式在 Service 里写 {@code eq(factoryId, ...)}
 * 可读性更好，多工厂上线时只需改本类。
 *
 * <h3>清理</h3>
 *
 * <p>{@code afterCompletion} 里必须清理 ThreadLocal。Web 容器复用线程，漏清理会让下一个请求 读到上一个用户的工厂，属于越权。
 */
@Slf4j
@Component
public class MesContextInterceptor implements HandlerInterceptor {

  /** JWT 中用户ID 的 claim 名，与 {@code SecurityUtils.getCurrentUserId()} 口径一致。 */
  private static final String CLAIM_USER_ID = "user_id";

  /** JWT 中用户名的 claim 名。 */
  private static final String CLAIM_USERNAME = "username";

  @Override
  public boolean preHandle(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull Object handler) {
    // 一期单工厂：租户与工厂都取默认值，多工厂上线时改为按登录用户查其所属工厂
    MesFactoryContext.setDefault();
    MesOperatorContext.set(currentUserId(), currentUsername());
    return true;
  }

  @Override
  public void afterCompletion(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull Object handler,
      Exception ex) {
    // 线程会被复用，必须清理，否则下一个请求会读到本次的上下文
    MesFactoryContext.clear();
    MesOperatorContext.clear();
  }

  /**
   * 从 JWT 解析用户ID，解析不出按匿名处理。
   *
   * @return 用户ID，匿名返回 {@code null}
   */
  private Long currentUserId() {
    Jwt jwt = currentJwt();
    if (jwt == null) {
      return null;
    }
    Object raw = jwt.getClaims().get(CLAIM_USER_ID);
    if (raw == null) {
      raw = jwt.getSubject();
    }
    if (raw == null) {
      return null;
    }
    try {
      return Long.parseLong(raw.toString());
    } catch (NumberFormatException e) {
      log.debug("[MES 上下文] 用户ID 不是数字，按匿名处理：{}", raw);
      return null;
    }
  }

  /**
   * 从 JWT 解析用户名。
   *
   * @return 用户名，解析不出返回 {@code null}
   */
  private String currentUsername() {
    Jwt jwt = currentJwt();
    return jwt == null ? null : jwt.getClaimAsString(CLAIM_USERNAME);
  }

  /** 取当前 JWT，未认证返回 {@code null}。 */
  private Jwt currentJwt() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
      return null;
    }
    return jwt;
  }
}
