package com.yangyun.llmai.ai.hook;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Hook 框架自动配置
 * <p>
 * 当 {@code llm.hooks.enabled=true}（默认）且存在 MeterRegistry 时启用。
 * 自动注册内置 Hook：AuditLogHook、MetricsHook、CircuitBreakerHook。
 */
@Configuration
@ConditionalOnProperty(prefix = "llm.hooks", name = "enabled", havingValue = "true", matchIfMissing = true)
public class HookAutoConfiguration {

    @Bean
    public HookRegistry hookRegistry() {
        return new HookRegistry();
    }

    @Bean
    public AuditLogHook auditLogHook() {
        return new AuditLogHook();
    }

    @Bean
    @ConditionalOnBean(MeterRegistry.class)
    public MetricsHook metricsHook(MeterRegistry meterRegistry) {
        return new MetricsHook(meterRegistry);
    }

    @Bean
    public CircuitBreakerHook circuitBreakerHook() {
        return new CircuitBreakerHook();
    }

    @Bean
    public HookRegistrar hookRegistrar(HookRegistry registry,
                                        AuditLogHook auditLogHook,
                                        ObjectProvider<MetricsHook> metricsHookProvider,
                                        CircuitBreakerHook circuitBreakerHook) {
        return new HookRegistrar(registry, auditLogHook, metricsHookProvider, circuitBreakerHook);
    }

    /**
     * Hook 自动注册器：Spring 启动时自动将内置 Hook 注册到 HookRegistry
     */
    static class HookRegistrar {
        HookRegistrar(HookRegistry registry,
                      AuditLogHook auditLogHook,
                      ObjectProvider<MetricsHook> metricsHookProvider,
                      CircuitBreakerHook circuitBreakerHook) {
            registry.register(auditLogHook);
            metricsHookProvider.ifAvailable(registry::register);
            registry.register(circuitBreakerHook);
        }
    }
}