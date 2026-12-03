package com.yangyun.app.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置（架构文档：ORM 框架）。
 *
 * <p>扫描公共库（common）、角色权限（rbac）与工作流（flowable）三个模块的 Mapper 包。 flowable 的 Mapper 随开关关闭时无人调用，注册无副作用。
 */
@Configuration
@MapperScan(
    basePackages = {
      "com.yangyun.llmai.common.db.mapper",
      "com.yangyun.llmai.rbac.mapper",
      "com.yangyun.llmai.flowable.mapper"
    })
public class MybatisPlusConfig {

  /** 单页最大条数保护，与 {@code com.yangyun.llmai.common.db.PageQuery#MAX_PAGE_SIZE} 保持一致。 */
  private static final long MAX_LIMIT = 100L;

  /**
   * 分页插件。
   *
   * <p>没有这个拦截器时 {@code selectPage} 不会追加 {@code LIMIT}，也不会执行 count 查询， 表现为「records 返回全表数据、total 恒为
   * 0」。 本项目数据源统一为 MySQL，故显式指定 {@link DbType#MYSQL} 省掉插件启动时的类型探测。
   *
   * <p>所有 Service 已通过 {@code PageQuery.normalizePageSize} 把 pageSize 压到 100 以内， 这里的 {@code
   * maxLimit} 是数据库层兜底。
   */
  @Bean
  public MybatisPlusInterceptor mybatisPlusInterceptor() {
    PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
    pagination.setMaxLimit(MAX_LIMIT);
    MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
    interceptor.addInnerInterceptor(pagination);
    return interceptor;
  }
}
