package com.yangyun.app.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置（架构文档：ORM 框架）。
 */
@Configuration
@MapperScan("com.yangyun.llmai.common.db.mapper")
public class MybatisPlusConfig {
}
