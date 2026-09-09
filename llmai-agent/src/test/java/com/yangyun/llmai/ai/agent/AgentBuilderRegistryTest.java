package com.yangyun.llmai.ai.agent;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 建造者模式 + 注册中心测试
 */
class AgentBuilderRegistryTest {

    @Test
    @DisplayName("建造者链式新建 Agent：系统提示词 / functionCall / rag / mcp 元数据")
    void builderChainBuildsFullAgent() {
        Agent agent = Agent.builder("chatAgent")
                .description("通用对话助手")
                .systemPrompt("你是智能助手")
                .tool("queryWeather")
                .tools(List.of("dayNews"))
                .ragMetadata(Map.of("kbId", "kb-001"))
                .mcpMetadata(Map.of("server", "mcp://weather"))
                .memoryEnabled(false)
                .build();

        assertThat(agent.getName()).isEqualTo("chatAgent");
        assertThat(agent.getDescription()).isEqualTo("通用对话助手");
        assertThat(agent.getSystemPrompt()).isEqualTo("你是智能助手");
        assertThat(agent.getTools()).containsExactly("queryWeather", "dayNews");
        assertThat(agent.getRagMetadata()).containsEntry("kbId", "kb-001");
        assertThat(agent.getMcpMetadata()).containsEntry("server", "mcp://weather");
        assertThat(agent.isMemoryEnabled()).isFalse();
    }

    @Test
    @DisplayName("configKey 缺省等于 name，兼容既有 llm.agents.<name> 配置")
    void configKeyDefaultsToName() {
        Agent a = Agent.builder("newsAgent").description("新闻").build();
        assertThat(a.getConfigKey()).isEqualTo("newsAgent");

        Agent b = Agent.builder("custom").configKey("routerAgent").build();
        assertThat(b.getConfigKey()).isEqualTo("routerAgent");
    }

    @Test
    @DisplayName("非法参数：空名称、空 handler 拒绝构建")
    void invalidBuilderInput() {
        assertThatThrownBy(() -> Agent.builder(" ").build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Agent.builder(null).build())
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("注册中心：注册/查询/重名拒绝/覆盖/注销")
    void registryLifecycle() {
        AgentRegistry registry = new AgentRegistry();
        Agent a = Agent.builder("chatAgent").description("聊天").build();

        registry.register(a);
        assertThat(registry.get("chatAgent")).isPresent();
        assertThat(registry.require("chatAgent")).isSameAs(a);
        assertThat(registry.list()).hasSize(1);

        // 重名拒绝（代码注册防误覆盖）
        assertThatThrownBy(() -> registry.register(Agent.builder("chatAgent").build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("已存在");

        // HTTP 重建场景允许覆盖
        Agent a2 = Agent.builder("chatAgent").description("聊天v2").build();
        registry.registerOrReplace(a2);
        assertThat(registry.require("chatAgent").getDescription()).isEqualTo("聊天v2");

        // 注销
        assertThat(registry.remove("chatAgent")).isTrue();
        assertThat(registry.get("chatAgent")).isEmpty();
    }

    @Test
    @DisplayName("require 未找到时抛出带可用列表的异常")
    void requireUnknownAgent() {
        AgentRegistry registry = new AgentRegistry();
        assertThatThrownBy(() -> registry.require("ghost"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ghost");
    }

    @Test
    @DisplayName("describeAll: 输出意图识别用能力清单")
    void describeAllForIntent() {
        AgentRegistry registry = new AgentRegistry();
        registry.register(Agent.builder("chatAgent").description("回答日常问题").build());
        registry.register(Agent.builder("newsAgent").description("查询新闻资讯").build());

        String desc = registry.describeAll();
        assertThat(desc).contains("- chatAgent: 回答日常问题");
        assertThat(desc).contains("- newsAgent: 查询新闻资讯");
    }
}
