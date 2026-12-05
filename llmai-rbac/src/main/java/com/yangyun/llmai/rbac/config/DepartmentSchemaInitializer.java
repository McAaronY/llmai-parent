package com.yangyun.llmai.rbac.config;

import jakarta.annotation.PostConstruct;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

/**
 * 部门表初始化（departments / department_members）。
 *
 * <p>DDL 单一定义在 {@code classpath:sql/rbac-department.sql}（幂等 IF NOT EXISTS）， 与 {@code
 * app/.../migrations/009_department.sql} 及 {@code app/.../schema.sql} 保持一致。
 *
 * <p>不加 {@code @Lazy}：懒加载组件无人注入时 {@code @PostConstruct} 不会触发，表就不会建。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DepartmentSchemaInitializer {

  private static final String SCHEMA_SCRIPT = "sql/rbac-department.sql";

  private final DataSource dataSource;

  @PostConstruct
  public void init() {
    try (var connection = dataSource.getConnection()) {
      ScriptUtils.executeSqlScript(connection, new ClassPathResource(SCHEMA_SCRIPT));
      log.info("部门表初始化完成: {}", SCHEMA_SCRIPT);
    } catch (Exception e) {
      log.error("部门表初始化失败，应用退出", e);
      throw new IllegalStateException("部门表初始化失败：" + e.getMessage(), e);
    }
  }
}
