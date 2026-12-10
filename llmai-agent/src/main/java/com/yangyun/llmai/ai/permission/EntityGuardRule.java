package com.yangyun.llmai.ai.permission;

import com.yangyun.llmai.ai.config.EntityGuardProperties;
import com.yangyun.llmai.ai.tool.ToolFactory;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 实体标识校验规则：调用带实体参数的工具前，先向查证工具核实该实体是否真实存在。
 *
 * <p>拦截大模型凭记忆编造的实体标识（股票代码 / 基金代码等）。查不到即 DENY， 并把「请先用查证工具按名称查真实标识」的提示回喂模型，让它自行纠正后重试。
 *
 * <p>优先级低于安全类规则（危险命令 1000 / 文件范围 500 / 敏感工具 100）：安全底线不能被实体校验短路， 实体参数错误属于调用质量问题，在安全规则之后、工具执行之前拦住即可。
 *
 * <p>{@link ToolFactory} 用 {@link ObjectProvider} 延迟获取：本规则由 PermissionService 在容器早期装配， 直接构造器注入会把
 * ToolFactory 及其依赖链提前实例化，跳过后置处理。
 */
public class EntityGuardRule implements PermissionRule {

  private static final Logger log = LoggerFactory.getLogger(EntityGuardRule.class);

  private final EntityGuardProperties properties;
  private final ObjectProvider<ToolFactory> toolFactoryProvider;
  private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;

  /** 校验器按需创建（ToolFactory 到位后才能建），创建后复用。 */
  private volatile EntityValidator validator;

  public EntityGuardRule(
      EntityGuardProperties properties,
      ObjectProvider<ToolFactory> toolFactoryProvider,
      com.fasterxml.jackson.databind.ObjectMapper objectMapper) {
    this.properties = properties;
    this.toolFactoryProvider = toolFactoryProvider;
    this.objectMapper = objectMapper;
  }

  @Override
  public PermissionDecision evaluate(String agentName, String toolName, Map<String, Object> args) {
    return evaluateWithReason(agentName, toolName, args).decision();
  }

  @Override
  public PermissionVerdict evaluateWithReason(
      String agentName, String toolName, Map<String, Object> args) {
    if (!properties.isEnabled()) {
      return PermissionVerdict.of(PermissionDecision.ALLOW);
    }
    EntityValidator current = validator();
    if (current == null) {
      return PermissionVerdict.of(PermissionDecision.ALLOW);
    }
    EntityValidator.EntityCheck check = current.check(toolName, args);
    if (check.passed()) {
      return PermissionVerdict.of(PermissionDecision.ALLOW);
    }
    log.warn("🛡️ Agent[{}] 工具 {} 被实体校验拦截", agentName, toolName);
    return PermissionVerdict.of(PermissionDecision.DENY, check.reason());
  }

  @Override
  public int getPriority() {
    // 低于所有安全类规则（1000 / 500 / 100），仅高于默认值 0
    return 50;
  }

  @Override
  public String getName() {
    return "entity-guard";
  }

  /** 首次使用时创建校验器；ToolFactory 尚未就绪时返回 null（本次放行）。 */
  private EntityValidator validator() {
    EntityValidator current = validator;
    if (current != null) {
      return current;
    }
    synchronized (this) {
      if (validator == null) {
        ToolFactory factory = toolFactoryProvider.getIfAvailable();
        if (factory == null) {
          return null;
        }
        validator = new EntityValidator(properties, factory, objectMapper);
      }
      return validator;
    }
  }
}
