package com.yangyun.llmai.flowable.config;

import jakarta.annotation.PostConstruct;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

/**
 * Flowable 业务表初始化（节点配置 / 节点事件记录）。
 *
 * <p>只负责<b>执行 SQL 脚本</b>，不内联任何建表语句：DDL 单一定义在 {@code classpath:sql/flowable-node.sql}（幂等，IF NOT
 * EXISTS）。 脚本内容与 {@code app/.../migrations/004_flowable_node.sql} 及 {@code app/.../schema.sql}
 * 中同名表保持一致。
 *
 * <p>仅在 {@code llmai.flowable.enabled=true} 时注册。引擎自身的 ACT_/RUT_/HIS_ 表由 Flowable 引擎
 * databaseSchemaUpdate 负责，不在此处理。
 */
@Slf4j
@Lazy
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
public class FlowableSchemaInitializer {

  private static final String SCHEMA_SCRIPT = "sql/flowable-node.sql";

  private final DataSource dataSource;

  @PostConstruct
  public void init() {
    try (var connection = dataSource.getConnection()) {
      ScriptUtils.executeSqlScript(connection, new ClassPathResource(SCHEMA_SCRIPT));
      log.info("Flowable 业务表初始化完成: {}", SCHEMA_SCRIPT);
    } catch (Exception e) {
      log.error("Flowable 业务表初始化失败，应用退出", e);
      throw new IllegalStateException("Flowable 业务表初始化失败：" + e.getMessage(), e);
    }
  }
}
