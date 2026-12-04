package com.yangyun.llmai.ai.bootstrap;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentBuilder;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.ModelProviderProperties;
import com.yangyun.llmai.ai.config.ModelProviderRegistry;
import com.yangyun.llmai.ai.memory.SemanticMemoryProperties;
import com.yangyun.llmai.ai.tool.AgentToolAnnotationProcessor;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolFactory;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 启动引导：把配置文件里 llm.agents.<key> 声明的 Agent 通过建造者模式注册进注册中心。
 *
 * <p>配置键保持与旧版兼容（如 routerAgent / chatAgent）， desc / tools 为新增可选字段；代码或 HTTP 新建的 Agent 可随时补充。
 *
 * <p>扫尾阶段会把 {@code @AgentTool(agents={...})} 中显式声明的工具名 自动写入对应 Agent 的 tools 列表（仅在该 Agent 当前 tools
 * 为空时追加）， 让注解里 "agents = {"chatAgent"}" 这种声明真正生效。
 */
@Component
//  (临时禁用 Lombok，手动声明 log)
public class AgentBootstrap {

  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(AgentBootstrap.class);

  private final AgentRegistry registry;
  private final AgentConfigProperties props;
  private final ToolFactory toolFactory;
  private final ModelProviderRegistry providerRegistry;

  /** 幂等闸门：避免 web / devtools 上下文刷新场景下重复跑自动绑定。 */
  private final AtomicBoolean autoBindDone = new AtomicBoolean(false);

  @Autowired
  public AgentBootstrap(
      AgentRegistry registry,
      AgentConfigProperties props,
      ToolFactory toolFactory,
      ModelProviderRegistry providerRegistry) {
    this.registry = registry;
    this.props = props;
    this.toolFactory = toolFactory;
    this.providerRegistry = providerRegistry;
  }

  /** 测试/手工装配兼容：没有显式 provider 注册中心时，从全局配置生成默认注册中心。 */
  public AgentBootstrap(
      AgentRegistry registry, AgentConfigProperties props, ToolFactory toolFactory) {
    this(
        registry,
        props,
        toolFactory,
        new ModelProviderRegistry(
            props, new ModelProviderProperties(), new SemanticMemoryProperties()));
  }

  /**
   * 第一阶段：创建默认 Agent。
   *
   * <p>注意：<b>不在这里</b>跑自动绑定工具，原因在于 Bean 初始化顺序不保证。 {@link AgentToolAnnotationProcessor} 在其他 Bean 的
   * {@code postProcessAfterInitialization} 中才会把 {@code @AgentTool} 注解的工具注册进 {@link
   * ToolFactory}，可能晚于本类的 {@code @PostConstruct}。自动绑定必须在所有 Bean 都初始化完成后跑， 见 {@link
   * #onContextRefreshed(ContextRefreshedEvent)}。
   */
  @PostConstruct
  public void bootstrap() {
    props
        .getAgents()
        .forEach(
            (key, instance) -> {
              if (registry.get(key).isPresent()) {
                return; // 代码里已显式注册，优先级更高
              }
              String desc =
                  instance.getDesc() == null || instance.getDesc().isBlank()
                      ? "通过配置创建的智能体"
                      : instance.getDesc();
              Agent agent =
                  Agent.builder(key)
                      .description(desc)
                      .systemPrompt(resolveSystemPrompt(key, instance, desc))
                      .tools(instance.getTools())
                      .routeExample(instance.getRouteExample())
                      // RAG 元数据（knowledge-bases 等）：yml 里配了就带到 Agent 上，
                      // 供 RagContextAugmenter / knowledgeSearch 工具读取；以前这里漏了，
                      // 导致非 FinanceAgentBootstrap 手工创建的 Agent 拿不到配置的知识库。
                      .ragMetadata(instance.getRagMetadata())
                      .memoryEnabled(
                          instance.getMemoryEnabled() == null || instance.getMemoryEnabled())
                      .configKey(resolveConfigKey(key, instance.getProvider()))
                      .handoffTo(instance.getHandoffTo())
                      .build();
              registry.registerOrReplace(agent);
            });

    // 保证默认对话 Agent 存在（意图识别降级目标）
    if (registry.get("chatAgent").isEmpty() && registry.get("chat").isEmpty()) {
      registry.registerOrReplace(
          Agent.builder("chatAgent")
              .description("通用对话助手，回答日常问题")
              .systemPrompt("你是智能助手，简洁回答问题")
              .memoryEnabled(true)
              .configKey("chatAgent")
              .build());
    }

    log.info(
        "=== Agent 引导完成（第一阶段：默认 Agent 创建）已注册: {} ===",
        registry.list().stream().map(Agent::getName).toList());
  }

  private String resolveConfigKey(String agentKey, String providerKey) {
    if (providerKey == null || providerKey.isBlank()) {
      return agentKey;
    }
    String trimmed = providerKey.trim();
    return providerRegistry.contains(trimmed) ? trimmed : agentKey;
  }

  /**
   * 人设文案的来源：{@code llm.agents.<key>.system-prompt} 写了就用它，没写才退回旧的默认文案。
   *
   * <p>这一步是「不改代码、只改配置就能新增 Agent」的关键：以前配置创建的 Agent 只能拼一句「你是+desc」，写不了工作流与输出要求。
   */
  private String resolveSystemPrompt(
      String agentKey, AgentConfigProperties.AgentInstance instance, String desc) {
    String configured = instance.getSystemPrompt();
    if (configured != null && !configured.isBlank()) {
      log.info(
          "📝 Agent[{}] 人设来自配置 llm.agents.{}.system-prompt（{}字）",
          agentKey,
          agentKey,
          configured.length());
      return configured.strip();
    }
    log.info("📝 Agent[{}] 未配置 system-prompt，使用默认文案（只有一句 “你是+desc”）", agentKey);
    return "你是" + desc + "，请简洁准确地回答用户问题";
  }

  /**
   * 第二阶段：Spring 上下文刷新完成后（所有 Bean 都跑过 {@code postProcessAfterInitialization}）， 此时 {@code @AgentTool}
   * 注解的工具一定已经全部注册进 {@link ToolFactory}， 可以安全地把 {@code agents = {"xxx"}} 声明的工具绑定到对应 Agent。
   *
   * <p>{@code ContextRefreshedEvent} 可能被发布多次（父子容器、devtools 重启等）， 用 {@code autoBindDone} 闸门保证幂等。
   */
  @EventListener(ContextRefreshedEvent.class)
  public void onContextRefreshed(ContextRefreshedEvent event) {
    if (!autoBindDone.compareAndSet(false, true)) {
      return; // 已经绑过，幂等保护
    }
    log.info("=== Agent 引导完成（第二阶段：注解工具自动绑定） ===");
    autoBindToolsFromAnnotations();
    log.info("=== 全部 Agent 最终列表: {} ===", registry.list().stream().map(Agent::getName).toList());
  }

  /**
   * 扫尾逻辑：遍历 {@link ToolFactory} 中所有工具，把 {@code allowedAgents} 命中的工具名追加到对应 Agent 的 tools 列表里。
   *
   * <p>约定：
   *
   * <ul>
   *   <li>Agent 已有显式 tools（yaml/代码声明）→ 不追加，尊重显式声明；
   *   <li>Agent 当前 tools 为空 → 追加所有 allowedAgents 命中该 Agent 的工具；
   *   <li>工具 allowedAgents 为空 → 该工具不在本流程处理（语义为"全局工具"）。
   * </ul>
   */
  private void autoBindToolsFromAnnotations() {
    // 诊断：记录当前 ToolFactory 里的工具总数、其中包含 allowedAgents 的数量
    long total = toolFactory.all().size();
    long withAllowed =
        toolFactory.all().stream()
            .filter(
                def -> {
                  List<String> a = def.meta().allowedAgents();
                  return a != null && !a.isEmpty();
                })
            .count();
    log.info("🔎 自动绑定扫描：ToolFactory 中共 {} 个工具，其中 {} 个声明了 allowedAgents", total, withAllowed);
    if (withAllowed > 0) {
      toolFactory.all().stream()
          .filter(
              def -> {
                List<String> a = def.meta().allowedAgents();
                return a != null && !a.isEmpty();
              })
          .forEach(
              def -> log.info("    - 工具 {} -> agents={}", def.name(), def.meta().allowedAgents()));
    }

    for (Agent agent : new ArrayList<>(registry.list())) {
      if (!agent.getTools().isEmpty()) {
        log.debug("⏭️ Agent {} 已有显式 tools={}，跳过自动绑定", agent.getName(), agent.getTools());
        continue; // 已显式声明，不动
      }
      List<String> matched =
          toolFactory.all().stream()
              .filter(
                  def -> {
                    List<String> allowed = def.meta().allowedAgents();
                    return allowed != null && allowed.contains(agent.getName());
                  })
              .map(ToolDefinition::name)
              .toList();
      if (matched.isEmpty()) {
        log.debug("⏭️ Agent {} 未命中任何 @AgentTool.agents", agent.getName());
        continue;
      }
      Agent rebuilt = AgentBuilder.from(agent).addTools(matched).build();
      registry.registerOrReplace(rebuilt);
      log.info("🔗 自动绑定工具 {} -> Agent {} (来源: @AgentTool.agents)", matched, agent.getName());
    }
  }
}
