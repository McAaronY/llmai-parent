package com.yangyun.llmai.flowable.config;

import javax.sql.DataSource;

import org.flowable.engine.ProcessEngine;
import org.flowable.engine.ProcessEngineConfiguration;
import org.flowable.spring.SpringProcessEngineConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import com.yangyun.llmai.flowable.service.FlowableService;

/**
 * Flowable 配置类，用于显式创建 FlowableService Bean 和 ProcessEngine.
 * 这样可以确保在需要时正确注入 Flowable 引擎服务。
 *
 * <p>由 {@code llmai.flowable.enabled} 开关控制，<b>默认关闭</b>。
 * 关闭时本类不注册任何 Bean，引擎不会初始化、不会建表、不会启动异步执行器。
 * {@code FlowableController} 与 Swagger 的 flowable 分组使用同一个开关，一并关闭。</p>
 */
@Configuration
@Lazy
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
public class FlowableConfig {

    @Autowired
    private DataSource dataSource;

    @Autowired(required = false)
    private DataSourceTransactionManager transactionManager;

    @Bean
    @Lazy
    public SpringProcessEngineConfiguration processEngineConfiguration() {
        SpringProcessEngineConfiguration conf = new SpringProcessEngineConfiguration();
        conf.setDataSource(dataSource);
        if (transactionManager != null) {
            conf.setTransactionManager(transactionManager);
        }
        // 自动更新数据库 schema 以匹配 Flowable 引擎版本
        conf.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
        // 禁用 EventRegistry / IdmEngine 默认 configurator（ServiceLoader 会无条件加载它们，导致启动时连接数据库做 Liquibase 校验）
        conf.setDisableEventRegistry(true);
        conf.setDisableIdmEngine(true);
        return conf;
    }

    @Bean
    @Lazy
    public ProcessEngine processEngine(SpringProcessEngineConfiguration processEngineConfiguration) {
        return processEngineConfiguration.buildProcessEngine();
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
