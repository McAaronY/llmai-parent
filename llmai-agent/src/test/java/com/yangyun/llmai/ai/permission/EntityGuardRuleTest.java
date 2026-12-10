package com.yangyun.llmai.ai.permission;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.config.EntityGuardProperties;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolFactory;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 实体校验规则接入权限体系的行为：拒绝要带理由，优先级低于安全类规则。 */
@DisplayName("实体校验规则：拒绝理由可回喂模型，优先级低于安全规则")
class EntityGuardRuleTest {

  private static final String RESOLVER_TOOL = "fuyao-meta__get_meta_tickers_search";
  private static final String QUOTE_TOOL = "fuyao-a-share__get_a_share_prices_historical";

  private final AtomicReference<String> resolverAnswer = new AtomicReference<>("[]");
  private EntityGuardRule rule;

  @BeforeEach
  void setUp() {
    ToolFactory toolFactory = new ToolFactory(new ObjectMapper());
    toolFactory.register(
        tool(
            RESOLVER_TOOL,
            json ->
                    """
                {"code":0,"data":{"item":%s}}"""
                    .formatted(resolverAnswer.get())));
    rule = new EntityGuardRule(properties(), providerOf(toolFactory), new ObjectMapper());
  }

  @Test
  @DisplayName("幻觉实体返回 DENY 且带可操作的拒绝理由")
  void denyCarriesActionableReason() {
    resolverAnswer.set("[]");

    PermissionVerdict verdict =
        rule.evaluateWithReason("financeAgent", QUOTE_TOOL, Map.of("thscode", "999999.SZ"));

    assertThat(verdict.decision()).isEqualTo(PermissionDecision.DENY);
    assertThat(verdict.reason()).contains(RESOLVER_TOOL);
  }

  @Test
  @DisplayName("真实实体放行")
  void allowRealEntity() {
    resolverAnswer.set(
        """
        [{"thscode":"002009.SZ","name":"天奇股份"}]""");

    PermissionVerdict verdict =
        rule.evaluateWithReason("financeAgent", QUOTE_TOOL, Map.of("thscode", "002009.SZ"));

    assertThat(verdict.decision()).isEqualTo(PermissionDecision.ALLOW);
  }

  @Test
  @DisplayName("ToolFactory 尚未就绪时放行，不阻塞启动期调用")
  void allowWhenToolFactoryUnavailable() {
    EntityGuardRule pendingRule =
        new EntityGuardRule(properties(), providerOf(null), new ObjectMapper());

    PermissionVerdict verdict =
        pendingRule.evaluateWithReason("financeAgent", QUOTE_TOOL, Map.of("thscode", "x"));

    assertThat(verdict.decision()).isEqualTo(PermissionDecision.ALLOW);
  }

  @Test
  @DisplayName("优先级低于危险命令(1000)/文件范围(500)/敏感工具(100)，安全底线不被短路")
  void priorityLowerThanSecurityRules() {
    assertThat(rule.getPriority()).isLessThan(100);
    assertThat(rule.getName()).isEqualTo("entity-guard");
  }

  @Test
  @DisplayName("默认 evaluate 与 evaluateWithReason 结论一致")
  void evaluateMatchesVerdict() {
    resolverAnswer.set("[]");

    PermissionDecision decision =
        rule.evaluate("financeAgent", QUOTE_TOOL, Map.of("thscode", "999999.SZ"));

    assertThat(decision).isEqualTo(PermissionDecision.DENY);
  }

  // ==================== 测试辅助 ====================

  private EntityGuardProperties properties() {
    EntityGuardProperties props = new EntityGuardProperties();
    EntityGuardProperties.Resolver resolver = new EntityGuardProperties.Resolver();
    resolver.setMatchTools(List.of("fuyao-a-share__*"));
    resolver.setEntityArgs(List.of("thscode"));
    resolver.setResolverTool(RESOLVER_TOOL);
    props.setResolvers(List.of(resolver));
    return props;
  }

  /** 构造只可能返回指定值（或 null）的 ObjectProvider。 */
  @SuppressWarnings("unchecked")
  private static ObjectProvider<ToolFactory> providerOf(ToolFactory factory) {
    ObjectProvider<ToolFactory> provider = org.mockito.Mockito.mock(ObjectProvider.class);
    org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(factory);
    return provider;
  }

  private static ToolDefinition tool(String name, com.yangyun.llmai.ai.tool.ToolHandler handler) {
    return ToolDefinition.builder(name, name).schemaJson("{}").handler(handler).build();
  }
}
