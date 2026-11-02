package com.yangyun.llmai.ai.agent;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Agent 实例（由 {@link AgentBuilder} 建造）：
 * 包含系统提示词、关联的 functionCall 工具、RAG / MCP 元数据配置。
 *
 * <p>替代旧设计里挂在接口上的 @Agent 注解，扩展性更好：
 * 可在代码中链式新建，也可通过 HTTP 动态新建。</p>
 */
public final class Agent {

    private final String name;
    private final String description;
    private final String systemPrompt;
    private final List<String> tools;
    private final Map<String, Object> ragMetadata;
    private final Map<String, Object> mcpMetadata;
    private final boolean memoryEnabled;
    /** 模型路由使用的配置键（llm.agents.<configKey>），null 时用全局默认模型 */
    private final String configKey;
    /** 意图识别路由示例（格式：用户问题=>工具名或none），供 IntentRouter 动态生成 few-shot 提示词 */
    private final String routeExample;
    /** Handoff 目标 Agent 名称：工具执行后把结果交给该 Agent 总结；null = 标准模式 */
    private final String handoffTo;

    Agent(AgentBuilder builder) {
        this.name = builder.name;
        this.description = builder.description;
        this.systemPrompt = builder.systemPrompt;
        this.tools = List.copyOf(builder.tools);
        this.ragMetadata = Collections.unmodifiableMap(builder.ragMetadata);
        this.mcpMetadata = Collections.unmodifiableMap(builder.mcpMetadata);
        this.memoryEnabled = builder.memoryEnabled;
        // 默认 configKey 即 agent 名，兼容既有 llm.agents.<name> 配置
        this.configKey = builder.configKey != null ? builder.configKey : name;
        this.routeExample = builder.routeExample == null ? "" : builder.routeExample;
        this.handoffTo = builder.handoffTo;
    }

    public static AgentBuilder builder(String name) {
        return new AgentBuilder(name);
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    /** 绑定的工具名列表；空列表表示可用全部全局工具 */
    public List<String> getTools() {
        return tools;
    }

    public Map<String, Object> getRagMetadata() {
        return ragMetadata;
    }

    public Map<String, Object> getMcpMetadata() {
        return mcpMetadata;
    }

    public boolean isMemoryEnabled() {
        return memoryEnabled;
    }

    public String getConfigKey() {
        return configKey;
    }

    /** 路由示例原文（含 => 工具提示后缀），空串表示未声明 */
    public String getRouteExample() {
        return routeExample;
    }

    /** Handoff 目标 Agent 名称；null 表示不使用 handoff 模式 */
    public String getHandoffTo() {
        return handoffTo;
    }

    @Override
    public String toString() {
        return "Agent{name='%s', desc='%s', tools=%s}".formatted(name, description, tools);
    }
}
