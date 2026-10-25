package com.yangyun.llmai.ai.team;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * Agent Teams 自动配置
 * <p>
 * 对应 learn-claude-code s13: Agent Teams
 */
@Configuration
// @EnableConfigurationProperties(TeamProperties.class)
// @ConditionalOnProperty(prefix = "llm.team", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TeamAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TeamAutoConfiguration.class);

    @PostConstruct
    public void init() {
        log.info("🤝 TeamAutoConfiguration 已加载");
    }

    @Bean
    public MessageBus messageBus(ObjectMapper objectMapper, TeamProperties properties) {
        log.info("🤝 TeamAutoConfiguration: 创建 MessageBus");
        return new FileMessageBus(objectMapper, properties);
    }

    @Bean
    @Lazy
    public TeammateManager teammateManager(TeamProperties properties,
                                           ObjectProvider<com.yangyun.llmai.ai.agent.AgentRegistry> agentRegistryProvider,
                                           ObjectProvider<com.yangyun.llmai.ai.client.LlmChatClient> chatClientProvider,
                                           ObjectProvider<ToolFactory> toolFactoryProvider,
                                           MessageBus messageBus,
                                           ObjectProvider<ObjectMapper> objectMapperProvider) {
        log.info("🤝 TeamAutoConfiguration: 创建 TeammateManager (lazy)");
        
        com.yangyun.llmai.ai.agent.AgentRegistry agentRegistry = agentRegistryProvider.getIfAvailable();
        if (agentRegistry == null) {
            throw new IllegalStateException("AgentRegistry 不可用");
        }
        
        ToolFactory toolFactory = toolFactoryProvider.getIfAvailable();
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable();
        
        if (toolFactory == null || objectMapper == null) {
            throw new IllegalStateException("依赖未就绪");
        }
        
        TeammateManager manager = new TeammateManager(properties, agentRegistry, chatClientProvider, toolFactory, messageBus, objectMapperProvider.getIfAvailable());
        manager.start();
        return manager;
    }

    @Bean
    @Lazy
    public TeammateTool teammateTool(ObjectProvider<TeammateManager> teammateManagerProvider, ObjectMapper objectMapper) {
        TeammateManager manager = teammateManagerProvider.getIfAvailable();
        if (manager == null) {
            log.warn("⚠️ TeammateManager 不可用，跳过 TeammateTool 创建");
            return null;
        }
        return new TeammateTool(manager, objectMapper);
    }

    @Bean
    @Lazy
    public ToolDefinition teammateToolDefinition(TeammateTool teammateTool) {
        if (teammateTool == null) {
            return null;
        }
        return ToolDefinition.builder("teammate", """
                        管理 Agent 团队（多 Agent 协作）。
                        Actions:
                        - spawn: 创建新队友 {name, role, prompt?}
                        - send: 发送消息给队友 {to, content, from?}
                        - broadcast: 广播消息给所有队友 {content, from?}
                        - list: 列出所有队友
                        - shutdown: 关闭队友 {name}
                        - status: 查看队友详细状态 {name}
                        """)
                .schemaJson("""
                        {
                          "type": "object",
                          "properties": {
                            "action": {"type": "string", "enum": ["spawn", "send", "broadcast", "list", "shutdown", "status"]},
                            "name": {"type": "string"},
                            "role": {"type": "string"},
                            "prompt": {"type": "string"},
                            "to": {"type": "string"},
                            "content": {"type": "string"},
                            "from": {"type": "string"}
                          },
                          "required": ["action"]
                        }
                        """)
                .executor("backend")
                .handler(teammateTool)
                .build();
    }

    /**
     * TeammateManager 启动器：作为 SmartLifecycle 在上下文刷新后自动启动
     */
    @Bean
    public SmartLifecycle teammateManagerStarter(TeamProperties properties, ApplicationContext applicationContext) {
        log.info("🤝 TeamAutoConfiguration: 创建 TeammateManagerStarter (SmartLifecycle)");
        return new SmartLifecycle() {
            private volatile boolean running = false;

            @Override
            public void start() {
                if (!properties.isEnabled()) {
                    log.info("⚠️ Team 功能已禁用");
                    return;
                }

                ObjectProvider<com.yangyun.llmai.ai.agent.AgentRegistry> agentRegistryProvider = applicationContext.getBeanProvider(com.yangyun.llmai.ai.agent.AgentRegistry.class);
                com.yangyun.llmai.ai.agent.AgentRegistry agentRegistry = agentRegistryProvider.getIfAvailable();
                if (agentRegistry == null) {
                    log.warn("⚠️ AgentRegistry 暂不可用，TeammateManager 将在首次使用时懒加载");
                    return;
                }

                ObjectProvider<ToolFactory> toolFactoryProvider = applicationContext.getBeanProvider(ToolFactory.class);
                ToolFactory toolFactory = toolFactoryProvider.getIfAvailable();
                ObjectProvider<ObjectMapper> objectMapperProvider = applicationContext.getBeanProvider(ObjectMapper.class);
                ObjectMapper objectMapper = objectMapperProvider.getIfAvailable();

                if (toolFactory == null || objectMapper == null) {
                    log.warn("⚠️ 依赖未就绪，TeammateManager 将在首次使用时懒加载");
                    return;
                }

                // 如果 TeammateManager 还没创建，创建它
                TeammateManager manager = applicationContext.getBeanProvider(TeammateManager.class).getIfAvailable();
                if (manager == null) {
                    log.info("🤝 TeamAutoConfiguration: 创建 TeammateManager");
                    ObjectProvider<com.yangyun.llmai.ai.client.LlmChatClient> chatClientProviderLocal = applicationContext.getBeanProvider(com.yangyun.llmai.ai.client.LlmChatClient.class);
                    ObjectProvider<ToolFactory> toolFactoryProviderLocal = applicationContext.getBeanProvider(ToolFactory.class);
                    ObjectProvider<ObjectMapper> objectMapperProviderLocal = applicationContext.getBeanProvider(ObjectMapper.class);
                    ObjectProvider<com.yangyun.llmai.ai.agent.AgentRegistry> agentRegistryProviderLocal = applicationContext.getBeanProvider(com.yangyun.llmai.ai.agent.AgentRegistry.class);
                    
                    TeammateManager newManager = new TeammateManager(properties, 
                            agentRegistryProviderLocal.getIfAvailable(),
                            applicationContext.getBeanProvider(com.yangyun.llmai.ai.client.LlmChatClient.class),
                            toolFactoryProviderLocal.getIfAvailable(), 
                            applicationContext.getBean(MessageBus.class), 
                            objectMapperProviderLocal.getIfAvailable());
                    newManager.start();
                    
                    // 注册为 bean
                    ((org.springframework.context.ConfigurableApplicationContext) applicationContext).getBeanFactory().registerSingleton("teammateManager", newManager);
                } else {
                    manager.start();
                }
                running = true;
                log.info("✅ TeammateManager 已启动");
            }

            @Override
            public void stop() {
                running = false;
            }

            @Override
            public boolean isRunning() {
                return running;
            }

            @Override
            public int getPhase() {
                return Integer.MAX_VALUE; // 最后启动
            }
        };
    }
}