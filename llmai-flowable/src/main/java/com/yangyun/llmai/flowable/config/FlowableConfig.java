package com.yangyun.llmai.flowable.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.flowable.listener.ProcessEventListener;
import com.yangyun.llmai.flowable.service.FlowableService;
import com.yangyun.llmai.flowable.service.NodeAssigneeService;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.spring.SpringProcessEngineConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * Flowable 配置类，手工装配 ProcessEngine 与节点事件监听器。
 *
 * <p>由 {@code llmai.flowable.enabled} 开关控制，<b>默认关闭</b>。关闭时本类不注册任何 Bean，
 * 引擎不初始化、不建表、不启动异步执行器。打开后首次启动会先建业务表（节点配置/事件）， 再由引擎自动创建 ACT_/RUT_/HIS_
 * 引擎表（databaseSchemaUpdate=true）。
 *
 * <p>监听器注册方式：引擎构建前把 {@link ProcessEventListener} 并入配置的 eventListeners （引擎在 {@code
 * buildProcessEngine} 时拷贝该列表到自身），构建后再回填 RepositoryService （监听器按流程定义ID反查 key，避免与引擎构建产生循环依赖）。
 */
@Slf4j
@Configuration
@Lazy
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
public class FlowableConfig {

  @Autowired private DataSource dataSource;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private ObjectMapper objectMapper;

  @Autowired private ApplicationContext applicationContext;

  @Autowired(required = false)
  private DataSourceTransactionManager transactionManager;

  /**
   * 外部模块注册的额外引擎事件监听器（可选）。
   *
   * <p>用途：业务模块（如 app 层的请假编排）需要在流程结束/取消时回写自己的业务表， 又不方便让 flowable 模块反向依赖它。这里收集 Spring 容器中所有 {@code
   * FlowableEventListener} Bean 一并注册进引擎，业务模块只要声明 {@code @Component} 即可生效。
   */
  @Autowired(required = false)
  private ObjectProvider<org.flowable.common.engine.api.delegate.event.FlowableEventListener>
      extraEventListeners;

  /**
   * 范围内无人可办时是否自动审核通过。
   *
   * <p>默认 false 只能人工处理；打开后配置错误的节点会直接过审，属于测试便利开关， 生产环境务必保持关闭，否则审批流会静默放行。
   */
  @Value("${llmai.flowable.fallback-auto-approve:false}")
  private boolean fallbackAutoApprove;

  @Bean
  @Lazy
  public ProcessEventListener processEventListener(
      org.springframework.beans.factory.ObjectProvider<NodeAssigneeService>
          nodeAssigneeServiceProvider) {
    return new ProcessEventListener(
        jdbcTemplate, objectMapper, nodeAssigneeServiceProvider, fallbackAutoApprove);
  }

  @Bean
  @Lazy
  public SpringProcessEngineConfiguration processEngineConfiguration(
      ProcessEventListener processEventListener) {
    SpringProcessEngineConfiguration conf = new SpringProcessEngineConfiguration();
    conf.setDataSource(dataSource);
    // 注入 Spring 应用上下文：让 BPMN 里的 delegateExpression（如
    // ${flowableServiceTaskDelegate}）能解析到 Spring 容器中的委托 Bean。
    conf.setApplicationContext(applicationContext);
    if (transactionManager != null) {
      conf.setTransactionManager(transactionManager);
    }
    // 修复多库场景下的跨库误判：6.8 的 isTablePresent 在未设 databaseCatalog 时
    // 走 getTables(catalog=null)，MySQL JDBC 会跨当前用户可见的所有库查表。
    // 同一实例存在已建过 Flowable 表的老库时，空目标库会被误判为"表已存在"而跳过建表，
    // 随后读 schema.version 报 Table doesn't exist。显式锁定当前目标库。
    conf.setDatabaseCatalog(currentDatabase());
    // 自动更新数据库 schema 以匹配 Flowable 引擎版本（ACT_/RUT_/HIS_ 表）
    conf.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
    // 禁用 EventRegistry / IdmEngine 默认 configurator（ServiceLoader 会无条件加载它们，
    // 导致启动时连接数据库做 Liquibase 校验）
    conf.setDisableEventRegistry(true);
    conf.setDisableIdmEngine(true);
    // 注册节点事件监听器（任务角色绑定 + 节点开始/结果事件记录）。
    // 注意：新构建的 conf 此时 getEventListeners() 尚未初始化返回 null，需先判空再拷贝。
    List<org.flowable.common.engine.api.delegate.event.FlowableEventListener> listeners =
        conf.getEventListeners() == null
            ? new ArrayList<>()
            : new ArrayList<>(conf.getEventListeners());
    listeners.add(processEventListener);
    if (extraEventListeners != null) {
      extraEventListeners.orderedStream().forEach(listeners::add);
    }
    conf.setEventListeners(listeners);
    // 异步执行器：默认激活，保证 timer 等定时事件可触发。
    // buildProcessEngine 内部顺序为先建表/升级、后启动执行器，无需额外控制启动时机。
    conf.setAsyncExecutorActivate(true);
    return conf;
  }

  /** 当前数据源连接的目标库名（MySQL 中 catalog 即 database）。 */
  private String currentDatabase() {
    String database = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);
    if (database != null && !database.isBlank()) {
      return database;
    }
    throw new IllegalStateException("无法确定目标数据库名（SELECT DATABASE() 返回空），Flowable 建表无法锁定库");
  }

  @Bean
  @Lazy
  public ProcessEngine processEngine(
      SpringProcessEngineConfiguration processEngineConfiguration,
      ProcessEventListener processEventListener) {
    ProcessEngine engine = processEngineConfiguration.buildProcessEngine();
    // 引擎构建完成后回填 RepositoryService（监听器按流程定义ID反查 key）
    processEventListener.bindRepositoryService(engine.getRepositoryService(), engine);
    log.info("Flowable 引擎已启动，节点事件监听器已注册");
    return engine;
  }

  @Bean
  @Lazy
  public FlowableService flowableService(ProcessEngine processEngine) {
    return new FlowableService(
        processEngine.getRepositoryService(),
        processEngine.getRuntimeService(),
        processEngine.getTaskService());
  }
}
