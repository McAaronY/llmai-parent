package com.yangyun.app.config;

import com.yangyun.app.config.mes.MesContextInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * MES Web 配置：把 MES 上下文拦截器挂到 MES 接口路径上。
 *
 * <p>只拦 {@code /api/mes/**}，不影响其他模块——OA、Agent 等模块有自己的上下文， 全局拦截会让它们白白多一次 ThreadLocal
 * 读写，还可能与既有安全过滤器相互干扰。
 */
@Configuration
@RequiredArgsConstructor
public class MesWebConfig implements WebMvcConfigurer {

  /** MES 接口路径前缀。 */
  private static final String MES_PATH_PATTERN = "/api/mes/**";

  private final MesContextInterceptor mesContextInterceptor;

  @Override
  public void addInterceptors(@NonNull InterceptorRegistry registry) {
    registry.addInterceptor(mesContextInterceptor).addPathPatterns(MES_PATH_PATTERN);
  }
}
