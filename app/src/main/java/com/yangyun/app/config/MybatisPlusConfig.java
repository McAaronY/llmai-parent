package com.yangyun.app.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置（架构文档：ORM 框架）。
 * <p>扫描公共库（common）与角色权限（rbac）两个模块的 Mapper 包。</p>
 */
@Configuration
@MapperScan(basePackages = {"com.yangyun.llmai.common.db.mapper", "com.yangyun.llmai.rbac.mapper"})
public class MybatisPlusConfig {
}
