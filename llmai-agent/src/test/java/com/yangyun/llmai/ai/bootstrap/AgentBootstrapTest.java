package com.yangyun.llmai.ai.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.tool.AgentToolAnnotationProcessor;
import com.yangyun.llmai.ai.tool.ToolFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 启动引导测试：
 * 验证 {@code @AgentTool(agents={...})} 中的声明会被自动绑定到对应 Agent。
 *
 * <p>完整生命周期模拟：
 * <ol>
 *   <li>{@code @PostConstruct bootstrap()} —— 创建默认 Agent</li>
 *   <li>{@code ContextRefreshedEvent} —— 自动绑定注解声明的工具</li>
 * </ol>
 *
 * <p>复用了 {@link com.yangyun.llmai.ai.fixture.SampleTools}：
 * 只有 {@code echo} 声明了 {@code agents={"chatAgent"}}，
 * 其他工具 ({@code weatherPojo / syncTask / ping}) 是 allowedAgents 为空的"全局工具"，
 * 不会被自动绑定到任何 Agent。</p>
 */
class AgentBootstrapTest {

    private AgentRegistry registry;
    private ToolFactory toolFactory;
    private AgentConfigProperties props;
    private GenericApplicationContext appCtx;

    @BeforeEach
    void setUp() {
        ObjectMapper om = new ObjectMapper();
        registry = new AgentRegistry();
        toolFactory = new ToolFactory(om);

        // 模拟 Spring BeanPostProcessor 阶段的注解扫描
        new AgentToolAnnotationProcessor(toolFactory, om)
                .postProcessAfterInitialization(
                        new com.yangyun.llmai.ai.fixture.SampleTools(), "sampleTools");

        // 不使用 yaml（空配置），避免外部干扰
        props = new AgentConfigProperties();

        // 用于发布 ContextRefreshedEvent（触发自动绑定）
        appCtx = new GenericApplicationContext();
        appCtx.refresh();
    }

    /**
     * 走完完整的两阶段生命周期：bootstrap + 触发 ContextRefreshedEvent。
     */
    private AgentBootstrap runFullLifecycle() {
        AgentBootstrap bootstrap = new AgentBootstrap(registry, props, toolFactory);
        bootstrap.bootstrap();
        bootstrap.onContextRefreshed(new ContextRefreshedEvent(appCtx));
        return bootstrap;
    }

    @Test
    @DisplayName("全链路: chatAgent 创建后，ContextRefreshedEvent 触发时自动绑定 echo")
    void chatAgentAutoBoundOnContextRefreshed() {
        // 第一阶段后：chatAgent 已存在但 tools=[]
        AgentBootstrap bootstrap = new AgentBootstrap(registry, props, toolFactory);
        bootstrap.bootstrap();
        assertThat(registry.require("chatAgent").getTools())
                .as("bootstrap() 阶段 chatAgent.tools 仍为空，自动绑定要等 ContextRefreshedEvent")
                .isEmpty();

        // 第二阶段：触发自动绑定
        // （appCtx 里并没有把 AgentBootstrap 注册成 Bean，publishEvent 不会回调到它，所以直接调监听方法）
        bootstrap.onContextRefreshed(new ContextRefreshedEvent(appCtx));

        assertThat(registry.require("chatAgent").getTools())
                .as("ContextRefreshedEvent 之后，echo 应当自动绑定到 chatAgent")
                .containsExactlyInAnyOrder("echo");
    }

    @Test
    @DisplayName("全链路: yaml 显式声明 tools 时，自动绑定不会覆盖（尊重显式声明）")
    void explicitYamlToolsNotOverridden() {
        // 提前手动放一个带显式 tools 的 chatAgent
        registry.registerOrReplace(Agent.builder("chatAgent")
                .description("自定义")
                .tools(List.of("explicitOnly"))
                .build());

        runFullLifecycle();

        Agent chat = registry.require("chatAgent");
        // 不应被注解扫描结果覆盖
        assertThat(chat.getTools()).containsExactly("explicitOnly");
    }

    @Test
    @DisplayName("全链路: 没有任何工具命中 @AgentTool.agents 时，Agent 保持空 tools")
    void noAnnotationMatchLeavesAgentEmpty() {
        runFullLifecycle();

        // 再注册一个孤岛 agent
        registry.registerOrReplace(Agent.builder("orphanAgent")
                .description("无人绑定")
                .build());

        // 再次触发自动绑定（已经触发过，幂等）
        appCtx.publishEvent(new ContextRefreshedEvent(appCtx));

        Agent orphan = registry.require("orphanAgent");
        assertThat(orphan.getTools()).isEmpty();
    }

    @Test
    @DisplayName("全链路: ContextRefreshedEvent 多次触发安全（idempotent），不会重复追加同一工具")
    void contextRefreshedIsIdempotent() {
        AgentBootstrap bootstrap = new AgentBootstrap(registry, props, toolFactory);
        bootstrap.bootstrap();
        bootstrap.onContextRefreshed(new ContextRefreshedEvent(appCtx));
        bootstrap.onContextRefreshed(new ContextRefreshedEvent(appCtx));

        Agent chat = registry.require("chatAgent");
        assertThat(chat.getTools())
                .as("重复触发 ContextRefreshedEvent 不应把同一工具追加多次")
                .containsExactlyInAnyOrder("echo");
    }

    @Test
    @DisplayName("配置里写了 system-prompt 时，人设原样进 Agent（只改配置就能新增 Agent）")
    void systemPromptComesFromConfig() {
        AgentConfigProperties.AgentInstance blog = new AgentConfigProperties.AgentInstance();
        blog.setDesc("博客写作助手，帮用户写博客");
        blog.setSystemPrompt("你是博客写作助手。\n# 工作流\n1. 先问清读者与字数\n2. 再给大纲\n");
        props.getAgents().put("blogAgent", blog);

        new AgentBootstrap(registry, props, toolFactory).bootstrap();

        Agent blogAgent = registry.require("blogAgent");
        assertThat(blogAgent.getSystemPrompt())
                .as("提示词逐字来自配置，首尾空白裁掉")
                .isEqualTo("你是博客写作助手。\n# 工作流\n1. 先问清读者与字数\n2. 再给大纲");
        assertThat(blogAgent.getDescription()).contains("博客写作助手");
    }

    @Test
    @DisplayName("没配 system-prompt 时退回旧的默认文案（不影响既有 Agent）")
    void systemPromptFallsBackToTemplate() {
        AgentConfigProperties.AgentInstance legacy = new AgentConfigProperties.AgentInstance();
        legacy.setDesc("天气助手");
        props.getAgents().put("legacyAgent", legacy);

        new AgentBootstrap(registry, props, toolFactory).bootstrap();

        assertThat(registry.require("legacyAgent").getSystemPrompt())
                .isEqualTo("你是天气助手，请简洁准确地回答用户问题");
    }

    @Test
    @DisplayName("全链路: 同时支持 chatAgent 与 systemAgent 各自绑定各自的工具")
    void multipleAgentsBoundIndependently() {
        // 在 registry 里预先放一个 systemAgent，tools 为空
        registry.registerOrReplace(Agent.builder("systemAgent")
                .description("系统助手")
                .build());

        // 工具侧加一个 systemAgent 专属工具
        toolFactory.registerDynamic("systemOnly", "系统专用",
                "{}", List.of("systemAgent"), false,
                args -> "sys-ok");

        runFullLifecycle();

        Agent chat = registry.require("chatAgent");
        Agent sys = registry.require("systemAgent");

        assertThat(chat.getTools()).containsExactly("echo");
        assertThat(sys.getTools()).containsExactly("systemOnly");
    }
}