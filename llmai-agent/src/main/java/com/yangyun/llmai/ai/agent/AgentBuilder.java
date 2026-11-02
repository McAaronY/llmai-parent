package com.yangyun.llmai.ai.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agent 建造者（链式新建，替代旧的 @Agent 接口注解方式）：
 *
 * <pre>{@code
 * Agent chatAgent = Agent.builder("chatAgent")
 *         .description("通用对话助手")
 *         .systemPrompt("你是智能助手，简洁回答问题")
 *         .tool("queryWeather")          // 关联 functionCall
 *         .ragMetadata(Map.of("kbId", "kb-001"))  // rag 元数据
 *         .mcpMetadata(Map.of("server", "mcp://weather")) // mcp 元数据
 *         .memoryEnabled(true)
 *         .build();
 * }</pre>
 */
public class AgentBuilder {

    final String name;
    String description = "";
    String systemPrompt = "";
    final List<String> tools = new ArrayList<>();
    final Map<String, Object> ragMetadata = new LinkedHashMap<>();
    final Map<String, Object> mcpMetadata = new LinkedHashMap<>();
    boolean memoryEnabled = true;
    String configKey;
    String routeExample = "";
    String handoffTo;

    AgentBuilder(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Agent name 不能为空");
        }
        this.name = name;
    }

    /**
     * 从一个已有 Agent 重建一个 Builder，复用其全部已有字段。
     * 用于启动阶段需要追加字段（如根据 {@code @AgentTool.agents} 自动补齐 tools）的场景。
     */
    public static AgentBuilder from(Agent agent) {
        AgentBuilder b = new AgentBuilder(agent.getName());
        b.description = agent.getDescription();
        b.systemPrompt = agent.getSystemPrompt();
        b.tools.addAll(agent.getTools());
        b.ragMetadata.putAll(agent.getRagMetadata());
        b.mcpMetadata.putAll(agent.getMcpMetadata());
        b.memoryEnabled = agent.isMemoryEnabled();
        b.configKey = agent.getConfigKey();
        b.routeExample = agent.getRouteExample();
        b.handoffTo = agent.getHandoffTo();
        return b;
    }

    public AgentBuilder description(String description) {
        this.description = description == null ? "" : description;
        return this;
    }

    public AgentBuilder systemPrompt(String systemPrompt) {
        this.systemPrompt = systemPrompt == null ? "" : systemPrompt;
        return this;
    }

    /** 绑定一个 functionCall 工具 */
    public AgentBuilder tool(String toolName) {
        if (toolName != null && !toolName.isBlank()) {
            this.tools.add(toolName);
        }
        return this;
    }

    /** 批量绑定 functionCall 工具 */
    public AgentBuilder tools(List<String> toolNames) {
        if (toolNames != null) toolNames.forEach(this::tool);
        return this;
    }

    /**
     * 追加工具名（不重置已有列表）。
     * 用于 AgentBootstrap 在 Agent 当前 tools 为空时，根据 {@code @AgentTool(agents={...})}
     * 的声明自动补齐绑定关系。
     */
    public AgentBuilder addTools(List<String> toolNames) {
        if (toolNames != null) toolNames.forEach(this::tool);
        return this;
    }

    /** 追加 RAG 元数据 */
    public AgentBuilder ragMetadata(Map<String, Object> rag) {
        if (rag != null) this.ragMetadata.putAll(rag);
        return this;
    }

    /** 追加 MCP 元数据 */
    public AgentBuilder mcpMetadata(Map<String, Object> mcp) {
        if (mcp != null) this.mcpMetadata.putAll(mcp);
        return this;
    }

    public AgentBuilder memoryEnabled(boolean memoryEnabled) {
        this.memoryEnabled = memoryEnabled;
        return this;
    }

    /** 关联配置键 llm.agents.<key>，用于模型路由时读取该 agent 的专属模型配置 */
    public AgentBuilder configKey(String configKey) {
        this.configKey = configKey;
        return this;
    }

    /** 声明意图识别路由示例，格式：用户问题=>工具名或none */
    public AgentBuilder routeExample(String routeExample) {
        this.routeExample = routeExample == null ? "" : routeExample;
        return this;
    }

    /** 设置 Handoff 目标 Agent 名称（工具执行后交给该 Agent 总结） */
    public AgentBuilder handoffTo(String handoffTo) {
        this.handoffTo = handoffTo;
        return this;
    }

    public Agent build() {
        return new Agent(this);
    }
}
