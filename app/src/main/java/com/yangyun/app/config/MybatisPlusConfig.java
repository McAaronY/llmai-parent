package com.yangyun.app.config;

import org.mybatis.spring.annotation.MapperScan;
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
public class MybatisPlusConfig {}
