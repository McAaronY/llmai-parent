package com.yangyun.llmai.ai.permission;

import com.yangyun.llmai.ai.config.EntityGuardProperties;
import com.yangyun.llmai.ai.tool.ToolFactory;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 权限模块自动配置
 *
 * <p>当 {@code llm.permission.enabled=true}（默认）时启用。
 * 自动注册内置规则：DangerousCommandRule、SensitiveToolRule、FileWriteScopeRule。
 */
@Configuration
@EnableConfigurationProperties(EntityGuardProperties.class)
@ConditionalOnProperty(
    prefix = "llm.permission",
    name = "enabled",
    havingValue = "true",
    matchIfMissing = true)
public class PermissionAutoConfiguration {

  @Bean
  public DangerousCommandRule dangerousCommandRule() {
    return new DangerousCommandRule();
  }

  @Bean
  public SensitiveToolRule sensitiveToolRule() {
    return new SensitiveToolRule();
  }

  @Bean
  public FileWriteScopeRule fileWriteScopeRule(@Value("${user.dir:.}") String workspaceDir) {
    return new FileWriteScopeRule(workspaceDir);
  }

  @Bean
  public EntityGuardRule entityGuardRule(
      EntityGuardProperties entityGuardProperties,
      ObjectProvider<ToolFactory> toolFactoryProvider,
      com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
    return new EntityGuardRule(entityGuardProperties, toolFactoryProvider, objectMapper);
  }

  @Bean
  public PermissionService permissionService(List<PermissionRule> rules) {
    return new PermissionService(true, rules);
  }
}
