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

/**
 * 实体标识校验测试：大模型编造的股票代码必须在工具执行前被拦住。
 *
 * <p>真实场景：模型把「天奇股份」写成 002004（实际是华邦健康），行情工具照常返回数据，结论看似完整却是错的。
 */
@DisplayName("实体标识校验：幻觉实体被拦截，真实实体放行")
class EntityValidatorTest {

  private static final String RESOLVER_TOOL = "fuyao-meta__get_meta_tickers_search";
  private static final String QUOTE_TOOL = "fuyao-a-share__get_a_share_prices_historical";

  /** 查证工具本轮要返回的正文，各用例按需指定 */
  private final AtomicReference<String> resolverAnswer = new AtomicReference<>("[]");

  private ToolFactory toolFactory;
  private EntityValidator validator;

  @BeforeEach
  void setUp() {
    toolFactory = new ToolFactory(new ObjectMapper());
    toolFactory.register(
        tool(
            RESOLVER_TOOL,
            json ->
                    """
                {"code":0,"message":"success","data":{"item":%s}}"""
                    .formatted(resolverAnswer.get())));
    toolFactory.register(tool(QUOTE_TOOL, json -> "ok"));

    validator = newValidator(toolFactory);
  }

  @Test
  @DisplayName("查证得到结果时放行")
  void passesWhenEntityExists() {
    resolverAnswer.set(
        """
        [{"thscode":"002004.SZ","name":"华邦健康"}]""");

    EntityValidator.EntityCheck check =
        validator.check(QUOTE_TOOL, Map.of("thscode", "002004.SZ", "interval", "1d"));

    assertThat(check.passed()).isTrue();
  }

  @Test
  @DisplayName("查证不到结果时拒绝，理由里带上查证工具名与可疑值")
  void rejectsHallucinatedEntity() {
    resolverAnswer.set("[]");

    EntityValidator.EntityCheck check = validator.check(QUOTE_TOOL, Map.of("thscode", "999999.SZ"));

    assertThat(check.passed()).isFalse();
    assertThat(check.reason()).contains(RESOLVER_TOOL).contains("999999.SZ");
  }

  @Test
  @DisplayName("复数字段 thscodes 支持逗号分隔与数组，任一值查不到即拒绝")
  void rejectsWhenAnyValueInListMissing() {
    resolverAnswer.set("[]");

    assertThat(validator.check(QUOTE_TOOL, Map.of("thscodes", "002009.SZ,999999.SZ")).passed())
        .isFalse();
    assertThat(
            validator
                .check(QUOTE_TOOL, Map.of("thscodes", List.of("002009.SZ", "999999.SZ")))
                .passed())
        .isFalse();
  }

  @Test
  @DisplayName("未命中 match-tools 的工具不做校验")
  void skipsUnmatchedTool() {
    resolverAnswer.set("[]");

    assertThat(validator.check("someOtherTool", Map.of("thscode", "x")).passed()).isTrue();
  }

  @Test
  @DisplayName("查证工具自身不被校验，避免递归")
  void skipsResolverToolItself() {
    resolverAnswer.set("[]");

    assertThat(validator.check(RESOLVER_TOOL, Map.of("q", "whatever")).passed()).isTrue();
  }

  @Test
  @DisplayName("查证服务异常时放行，不因查证不可用阻塞正常业务")
  void passesWhenResolverUnavailable() {
    // 空工厂：查证工具没注册，invoke 会抛异常
    EntityValidator freshValidator = newValidator(new ToolFactory(new ObjectMapper()));

    assertThat(freshValidator.check(QUOTE_TOOL, Map.of("thscode", "002009.SZ")).passed()).isTrue();
  }

  @Test
  @DisplayName("参数为空时放行")
  void passesWhenArgsEmpty() {
    assertThat(validator.check(QUOTE_TOOL, Map.of()).passed()).isTrue();
    assertThat(validator.check(QUOTE_TOOL, null).passed()).isTrue();
  }

  @Test
  @DisplayName("总开关关闭时不做任何校验")
  void skipsWhenDisabled() {
    resolverAnswer.set("[]");
    EntityGuardProperties props = new EntityGuardProperties();
    props.setEnabled(false);
    EntityValidator disabled = new EntityValidator(props, toolFactory, new ObjectMapper());

    assertThat(disabled.check(QUOTE_TOOL, Map.of("thscode", "999999.SZ")).passed()).isTrue();
  }

  // ==================== 测试辅助 ====================

  private EntityValidator newValidator(ToolFactory factory) {
    EntityGuardProperties props = new EntityGuardProperties();
    EntityGuardProperties.Resolver resolver = new EntityGuardProperties.Resolver();
    resolver.setMatchTools(List.of("fuyao-a-share__*", "fuyao-fund__*"));
    resolver.setEntityArgs(List.of("thscode", "thscodes"));
    resolver.setResolverTool(RESOLVER_TOOL);
    resolver.setResolverArg("q");
    props.setResolvers(List.of(resolver));
    return new EntityValidator(props, factory, new ObjectMapper());
  }

  private static ToolDefinition tool(String name, com.yangyun.llmai.ai.tool.ToolHandler handler) {
    return ToolDefinition.builder(name, name).schemaJson("{}").handler(handler).build();
  }
}
