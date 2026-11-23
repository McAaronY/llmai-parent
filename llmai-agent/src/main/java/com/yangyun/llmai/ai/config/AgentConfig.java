package com.yangyun.llmai.ai.config;

import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({AgentConfigProperties.class, ModelProviderProperties.class})
//  (临时禁用 Lombok，手动声明 log)
public class AgentConfig {

  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AgentConfig.class);

  private final AgentConfigProperties properties;
  private final ModelProviderProperties providerProperties;

  public AgentConfig(AgentConfigProperties properties, ModelProviderProperties providerProperties) {
    this.properties = properties;
    this.providerProperties = providerProperties;
  }

  @PostConstruct
  public void logConfig() {
    log.info("=== AgentConfigProperties 加载完成 ===");
    log.info(
        "全局 baseUrl={}, model={}, temperature={}, maxTokens={}",
        properties.getBaseUrl(),
        properties.getDefaultModel(),
        properties.getDefaultTemperature(),
        properties.getDefaultMaxTokens());
    log.info(
        "agents.size={}, agents.keys={}",
        properties.getAgents().size(),
        properties.getAgents().keySet());
    properties
        .getAgents()
        .forEach(
            (k, v) ->
                log.info(
                    "agent[{}]: model={}, baseUrl={},apikey={}, temperature={}, memoryEnabled={}",
                    k,
                    v.getModel(),
                    v.getBaseUrl(),
                    v.getApiKey(),
                    v.getTemperature(),
                    properties.isMemoryEnabled()));
    log.info(
        "modelProviders.size={}, modelProviders.keys={}",
        providerProperties.getModelProviders().size(),
        providerProperties.getModelProviders().keySet());
    checkRouterBudget();
  }

  /**
   * 意图识别的模型预算自检：它是分类任务，只该回一段几十个字 JSON。
   *
   * <p>2026-09-16 事故：routerAgent 沿用了聊天配置（temperature 0.5 / max-tokens 16384），
   * 于是它面对「你是一名资深博主,请写一篇…」直接写完整篇文章，路由 JSON 没有了、 整轮降级到 chatAgent。配置写歪不该等线上才发现，启动就喊一声。
   */
  private void checkRouterBudget() {
    AgentConfigProperties.AgentInstance router = properties.getAgents().get("routerAgent");
    if (router == null) {
      return;
    }
    Double temperature = router.getTemperature();
    Integer maxTokens = router.getMaxTokens();
    // 思考内容也计入 completion：额度给小了会「只思考没正文」，给大了等于允许它答题
    if ((temperature != null && temperature > 0.2)
        || (maxTokens != null && (maxTokens > 4096 || maxTokens < 512))) {
      log.warn(
          "⚠️ routerAgent 配置像聊天任务（temperature={} max-tokens={}）：意图识别只该输出"
              + "几十个字 JSON，建议 temperature<=0.1、max-tokens<=512，"
              + "否则模型可能自己去回答用户问题而不是做路由分类",
          temperature,
          maxTokens);
    } else {
      log.info("🧭 routerAgent 预算正常: temperature={} max-tokens={}", temperature, maxTokens);
    }
  }
}
