package com.yangyun.llmai.ai.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.fixture.SampleTools;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 函数工厂测试：注解收集 / 动态注册 / 反射调用（JSON 参数 → String、POJO 返回）/ 同步异步 */
class ToolFactoryTest {

  private ObjectMapper om;
  private ToolFactory factory;

  @BeforeEach
  void setUp() {
    om = new ObjectMapper();
    factory = new ToolFactory(om);
  }

  @Test
  @DisplayName("@AgentTool 注解扫描：元数据与反射 handler 一起收进工厂")
  void annotationScanRegistersTools() {
    SampleTools tools = new SampleTools();
    new AgentToolAnnotationProcessor(factory, om)
        .postProcessAfterInitialization(tools, "sampleTools");

    assertThat(factory.get("echo")).isNotNull();
    assertThat(factory.get("weatherPojo")).isNotNull();
    assertThat(factory.get("syncTask")).isNotNull();
    assertThat(factory.get("ping")).isNotNull();

    // allowedAgents 元数据
    assertThat(factory.get("echo").meta().allowedAgents()).containsExactly("chatAgent");
    assertThat(factory.get("weatherPojo").meta().allowedAgents()).isEmpty(); // 全局
    // sync 标记
    assertThat(factory.get("syncTask").isSync()).isTrue();
    assertThat(factory.get("echo").isSync()).isFalse();
  }

  @Test
  @DisplayName("invoke: JSON 字符串参数 → 反射映射 → String 返回值原样返回")
  void invokeWithStringReturn() {
    SampleTools tools = new SampleTools();
    new AgentToolAnnotationProcessor(factory, om)
        .postProcessAfterInitialization(tools, "sampleTools");

    String result = factory.invoke("echo", "{\"msg\":\"你好\"}");
    assertThat(result).isEqualTo("ECHO: 你好");
    assertThat(tools.echoCount.get()).isEqualTo(1);
  }

  @Test
  @DisplayName("invoke: POJO 返回值自动序列化为 JSON 字符串")
  void invokeWithPojoReturn() {
    new AgentToolAnnotationProcessor(factory, om)
        .postProcessAfterInitialization(new SampleTools(), "sampleTools");

    String result = factory.invoke("weatherPojo", "{\"city\":\"北京市\"}");
    assertThat(result).contains("\"city\":\"北京市\"");
    assertThat(result).contains("\"weather\":\"晴\"");
    assertThat(result).contains("25.0");
  }

  @Test
  @DisplayName("invoke: 无参工具允许空参数")
  void invokeNoArgTool() {
    new AgentToolAnnotationProcessor(factory, om)
        .postProcessAfterInitialization(new SampleTools(), "sampleTools");

    assertThat(factory.invoke("ping", "{}")).isEqualTo("PONG");
    assertThat(factory.invoke("ping", "")).isEqualTo("PONG");
  }

  @Test
  @DisplayName("invoke: List 参数被双重编码为字符串时能二次反序列化")
  void invokeListDoubleEncoded() throws Exception {
    // joinList 没加注解，用动态注册方式挂进去
    SampleTools tools = new SampleTools();
    factory.registerDynamic(
        "joinList",
        "拼接列表",
        "{}",
        List.of(),
        true,
        factory.reflectionHandler(
            tools, SampleTools.class.getDeclaredMethod("joinList", List.class)));

    // 大模型把数组输出成字符串的场景
    String result = factory.invoke("joinList", "{\"items\":\"[\\\"a\\\",\\\"b\\\",\\\"c\\\"]\"}");
    assertThat(result).isEqualTo("a,b,c");
  }

  @Test
  @DisplayName("未找到工具时返回错误信息而不是抛异常（保证对话链路不断）")
  void unknownToolReturnsErrorText() {
    String result = factory.invoke("notExists", "{}");
    assertThat(result).contains("工具执行失败");
  }

  @Test
  @DisplayName("HTTP/代码动态注册 lambda 工具并调用")
  void dynamicLambdaTool() {
    AtomicReference<String> received = new AtomicReference<>();
    factory.registerDynamic(
        "dynamicGreet",
        "动态问候",
        "{\"type\":\"object\",\"properties\":{\"who\":{\"type\":\"string\"}}}",
        List.of("chatAgent"),
        false,
        argsJson -> {
          received.set(argsJson);
          return Map.of("greeting", "hi"); // POJO(Map) 返回
        });

    String result = factory.invoke("dynamicGreet", "{\"who\":\"世界\"}");
    assertThat(received.get()).isEqualTo("{\"who\":\"世界\"}");
    assertThat(result).isEqualTo("{\"greeting\":\"hi\"}");
  }

  @Test
  @DisplayName("getToolsForAgent: allowedAgents 过滤 + agent 绑定工具交集")
  void filterToolsForAgent() {
    new AgentToolAnnotationProcessor(factory, om)
        .postProcessAfterInitialization(new SampleTools(), "sampleTools");

    // chatAgent: 全局(ping/weatherPojo) + 绑定(echo/syncTask)
    List<String> forChat =
        factory.getToolsForAgent("chatAgent", Set.of()).stream()
            .map(t -> t.funcName())
            .sorted()
            .toList();
    assertThat(forChat).containsExactlyInAnyOrder("echo", "weatherPojo", "syncTask", "ping");

    // 其他 agent 只能用全局工具（syncTask/weatherPojo/ping 均未限定 agents，属于全局）
    List<String> forOther =
        factory.getToolsForAgent("systemAgent", Set.of()).stream()
            .map(t -> t.funcName())
            .sorted()
            .toList();
    assertThat(forOther).containsExactlyInAnyOrder("weatherPojo", "syncTask", "ping");

    // agent 显式绑定后取交集
    List<String> bounded =
        factory.getToolsForAgent("chatAgent", Set.of("echo")).stream()
            .map(t -> t.funcName())
            .toList();
    assertThat(bounded).containsExactly("echo");
  }

  @Test
  @DisplayName("getToolsForAgent: boundTools 尾部 * 按前缀匹配（MCP serverName__* 绑定整台 server）")
  void wildcardBoundToolsMatchByPrefix() {
    factory.register(mcpTool("fuyao-a-share__get_stock_quote"));
    factory.register(mcpTool("fuyao-a-share__get_a_share_prices"));
    // 前缀重叠的另一台 server：不得被 fuyao-a-share__* 误匹配
    factory.register(mcpTool("fuyao-a-share-index__get_index_quote"));

    List<String> matched =
        factory.getToolsForAgent("financeAgent", Set.of("fuyao-a-share__*")).stream()
            .map(ToolMeta::funcName)
            .sorted()
            .toList();

    assertThat(matched)
        .containsExactly("fuyao-a-share__get_a_share_prices", "fuyao-a-share__get_stock_quote");
  }

  @Test
  @DisplayName("getToolsForAgent: 通配与精确名混用、空条目不影响匹配结果")
  void wildcardMixedWithExactNamesAndBlankEntries() {
    factory.register(mcpTool("fuyao-fund__get_fund_info"));
    factory.register(mcpTool("fe_Echarts"));
    factory.register(mcpTool("knowledgeSearch"));

    List<String> matched =
        factory
            .getToolsForAgent("financeAgent", Set.of("fuyao-fund__*", "knowledgeSearch", "  "))
            .stream()
            .map(ToolMeta::funcName)
            .sorted()
            .toList();

    // 通配符命中 fuyao-fund、精确名命中 knowledgeSearch；fe_Echarts 未被绑定所以不出现
    assertThat(matched).containsExactly("fuyao-fund__get_fund_info", "knowledgeSearch");
  }

  /** 构造一个 MCP 远端工具（allowedAgents 置空 = 全局可用，与 fuyao server 配置一致）。 */
  private static ToolDefinition mcpTool(String fullName) {
    return ToolDefinition.builder(fullName, "MCP 工具 " + fullName)
        .schemaJson("{}")
        .handler(json -> "ok")
        .build();
  }

  @Test
  @DisplayName("convertToLlmTools: 转换为 OpenAI function 结构")
  void convertToLlmToolsStructure() throws Exception {
    new AgentToolAnnotationProcessor(factory, om)
        .postProcessAfterInitialization(new SampleTools(), "sampleTools");

    var llmTools = factory.convertToLlmTools(factory.getToolsForAgent("chatAgent", Set.of("echo")));
    assertThat(llmTools).hasSize(1);
    String json = om.writeValueAsString(llmTools.getFirst());
    assertThat(json).contains("\"type\":\"function\"");
    assertThat(json).contains("\"name\":\"echo\"");
    assertThat(json).contains("\"description\":\"原样返回消息\"");
  }

  @Test
  @DisplayName("invokeAll: sync 工具同步线程执行，默认工具线程池并行执行，结果按顺序对应")
  void invokeAllMixedSyncAsync() {
    SampleTools tools = new SampleTools();
    ToolFactory f2 = new ToolFactory(new ObjectMapper());
    new AgentToolAnnotationProcessor(f2, om).postProcessAfterInitialization(tools, "s");

    var calls =
        List.of(
            new ToolCall("1", "function", new ToolCallFunction("echo", "{\"msg\":\"a\"}")),
            new ToolCall("2", "function", new ToolCallFunction("syncTask", "{\"name\":\"b\"}")));

    List<String> results = f2.invokeAll(calls);

    assertThat(results).containsExactly("ECHO: a", "SYNC-DONE: b");
    // syncTask 在调用者线程执行（同步）
    assertThat(tools.lastSyncThread).isEqualTo(Thread.currentThread());
    // echo 在线程池线程执行（异步）
    assertThat(f2.get("echo").isSync()).isFalse();
  }

  @Test
  @DisplayName("同名工具覆盖注册并告警；remove 生效")
  void registerOverrideAndRemove() {
    factory.registerDynamic("dup", "v1", "{}", List.of(), false, args -> "v1");
    factory.registerDynamic("dup", "v2", "{}", List.of(), false, args -> "v2");
    assertThat(factory.invoke("dup", "{}")).isEqualTo("v2");

    assertThat(factory.remove("dup")).isTrue();
    assertThat(factory.get("dup")).isNull();
  }

  @Test
  @DisplayName("缺少 handler 的工具定义不允许构建")
  void toolDefinitionRequiresHandler() {
    assertThatThrownBy(() -> ToolDefinition.builder("bad", "无handler").build())
        .isInstanceOf(IllegalStateException.class);
  }
}
