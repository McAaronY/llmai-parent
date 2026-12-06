package com.yangyun.llmai.flowable.config;

import jakarta.annotation.PostConstruct;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

/**
 * Flowable 业务表初始化（节点配置 / 节点事件记录 / 知会抄送 / 流程业务绑定）。
 *
 * <p>只负责<b>执行 SQL 脚本</b>，不内联任何建表语句：DDL 单一定义在 {@code classpath:sql/flowable-node.sql}（幂等，IF NOT
 * EXISTS）。 脚本内容与 {@code app/.../migrations/004_flowable_node.sql} 及 {@code app/.../schema.sql}
 * 中同名表保持一致。
 *
 * <p>仅在 {@code llmai.flowable.enabled=true} 时注册。引擎自身的 ACT_/RUT_/HIS_ 表由 Flowable 引擎
 * databaseSchemaUpdate 负责，不在此处理。
 *
 * <p>注意：本类不能加 {@code @Lazy}——懒加载组件无人注入时 {@code @PostConstruct} 永不触发， 业务表将不被创建（曾因此导致
 * flowable_node_configs/events 缺失）。饿加载，应用启动即建表；业务表不依赖 Flowable 引擎的 ACT 与 HIS 系列表
 * （事件监听器运行时才写业务表，彼时引擎已就绪）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
public class FlowableSchemaInitializer {

  private static final String SCHEMA_SCRIPT = "sql/flowable-node.sql";

  /** 扩展脚本：知会/拄送表（幂等）。 */
  private static final String EXT_SCRIPT = "sql/flowable-ext.sql";

  /** 节点配置扩展列：旧库升级时需补的列，定义与 schema.sql 保持一致。 */
  private static final Map<String, String> NODE_CONFIG_EXTRA_COLUMNS =
      new LinkedHashMap<>() {
        {
          put(
              "multi_instance_type",
              "VARCHAR(20) NOT NULL DEFAULT 'none' COMMENT '会签类型：none 非会签/parallel 并行会签/sequential 串行会签'");
          put("multi_instance_assignees", "VARCHAR(2000) NULL COMMENT '会签人用户ID（逗号分隔）'");
          put(
              "multi_instance_completion",
              "VARCHAR(20) NOT NULL DEFAULT 'all' COMMENT '会签完成条件：all 全部通过/ratio 按比例'");
          put("multi_instance_ratio", "INT NULL COMMENT '会签通过比例（%，1~100，仅 ratio 生效）'");
          put(
              "multi_instance_variable",
              "VARCHAR(64) NOT NULL DEFAULT 'assignee' COMMENT '会签人循环变量名（任务 assignee 表达式引用）'");
          put("assignee_variable", "VARCHAR(64) NULL COMMENT '办理人取自哪个流程变量（任务无办理人时赋值）'");
          put("result_variable", "VARCHAR(64) NULL COMMENT '审批结果变量名，空默认 approved'");
          put("approver_variable", "VARCHAR(64) NULL COMMENT '审批人变量名，空默认 approvedBy'");
          put("candidate_departments", "VARCHAR(500) NULL COMMENT '审批人部门ID（逗号分隔，部门内所有人可审）'");
          put("candidate_roles", "VARCHAR(500) NULL COMMENT '审批人角色编码（逗号分隔，角色内所有人可审）'");
          put("candidate_users", "VARCHAR(500) NULL COMMENT '审批人用户ID（逗号分隔，仅指定人可审）'");
          put("countersign_departments", "VARCHAR(500) NULL COMMENT '会签人部门ID（逗号分隔）'");
          put("countersign_roles", "VARCHAR(500) NULL COMMENT '会签人角色编码（逗号分隔）'");
          put("countersign_users", "VARCHAR(500) NULL COMMENT '会签人用户ID（逗号分隔）'");
        }
      };

  private final DataSource dataSource;

  @PostConstruct
  public void init() {
    try (var connection = dataSource.getConnection()) {
      ScriptUtils.executeSqlScript(connection, new ClassPathResource(SCHEMA_SCRIPT));
      ScriptUtils.executeSqlScript(connection, new ClassPathResource(EXT_SCRIPT));
      addNodeConfigColumns(connection);
      log.info("Flowable 业务表初始化完成: {} + {}", SCHEMA_SCRIPT, EXT_SCRIPT);
    } catch (Exception e) {
      log.error("Flowable 业务表初始化失败，应用退出", e);
      throw new IllegalStateException("Flowable 业务表初始化失败：" + e.getMessage(), e);
    }
  }

  /**
   * 给 flowable_node_configs 补会签字段（旧库升级）。
   *
   * <p>为什么放在 Java 而非 SQL 脚本：MySQL 不支持 {@code ADD COLUMN IF NOT EXISTS}， 而用存储过程实现幂等时 {@code
   * ScriptUtils} 无法处理（它不支持 DELIMITER 语句）。 故按 information_schema 查现有列，缺哪列补哪列，保证幂等且可重复执行。
   */
  private void addNodeConfigColumns(java.sql.Connection connection) throws Exception {
    Set<String> existing = new LinkedHashSet<>();
    String sql =
        "SELECT column_name FROM information_schema.columns "
            + "WHERE table_schema = DATABASE() AND table_name = 'flowable_node_configs'";
    try (var statement = connection.prepareStatement(sql);
        var rs = statement.executeQuery()) {
      while (rs.next()) {
        existing.add(rs.getString(1).toLowerCase());
      }
    }
    for (Map.Entry<String, String> column : NODE_CONFIG_EXTRA_COLUMNS.entrySet()) {
      if (existing.contains(column.getKey())) {
        continue;
      }
      try (var statement = connection.createStatement()) {
        statement.execute(
            "ALTER TABLE flowable_node_configs ADD COLUMN "
                + column.getKey()
                + " "
                + column.getValue());
      }
      log.info("flowable_node_configs 补充扩展列: {}", column.getKey());
    }
  }
}
