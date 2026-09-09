package com.yangyun.llmai.ai.agent.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.mcp.McpClientManager;
import com.yangyun.llmai.ai.mcp.McpProperties;
import com.yangyun.llmai.ai.tool.ToolFactory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link FinanceAgentBootstrap} 测试。
 *
 * <p>直接 new，不依赖 Spring：手动设置 {@code serverTools} 模拟 MCP 注册好的工具。</p>
 */
class FinanceAgentBootstrapTest {
//
//    private final ObjectMapper om = new ObjectMapper();
//
//    @Test
//    void should_skip_register_when_no_mcp_tools() {
//        // MCP 没连上任何 server → 不应注册 financeAgent，也不抛异常
//        ToolFactory tf = new ToolFactory(om);
//        SimpleMeterRegistry registry = new SimpleMeterRegistry();
//        McpClientManager mgr = new McpClientManager(new McpProperties(), tf, registry);
//        AgentRegistry agentRegistry = new AgentRegistry();
//        com.yangyun.llmai.ai.config.AgentConfigProperties props = new com.yangyun.llmai.ai.config.AgentConfigProperties();
//
//        FinanceAgentBootstrap bootstrap = new FinanceAgentBootstrap(mgr, agentRegistry, props);
//        bootstrap.registerFinanceAgent();
//
//        assertTrue(agentRegistry.get("financeAgent").isEmpty(),
//                "没有 MCP 工具时不应注册 financeAgent");
//    }
//
//    @Test
//    void should_register_financeAgent_with_aggregated_tools() throws Exception {
//        // 模拟 MCP 已注册好的工具：用反射把 serverTools 注入到 McpClientManager
//        ToolFactory tf = new ToolFactory(om);
//        SimpleMeterRegistry registry = new SimpleMeterRegistry();
//        McpClientManager mgr = new McpClientManager(new McpProperties(), tf, registry);
//
//        // 给 ToolFactory 也注册同名工具（financeAgent 绑定后会被 getToolsForAgent 过滤到）
//        Map<String, String> fakeTools = Map.of(
//                "fuyao-a-share__get_stock_quote", "fuyao-a-share",
//                "fuyao-a-share__get_kline",       "fuyao-a-share",
//                "fuyao-a-share-index__get_index", "fuyao-a-share-index",
//                "fuyao-fund__get_fund_nav",       "fuyao-fund",
//                "fuyao-meta__market_overview",    "fuyao-meta"
//        );
//        // 注册 ToolDefinition（让 ToolFactory 有这些工具）
//        fakeTools.keySet().forEach(name -> tf.register(
//                com.yangyun.llmai.ai.tool.ToolDefinition.builder(name, "fake " + name)
//                        .schema(java.util.Map.of("type", "object"))
//                        .allowedAgents(java.util.List.of())
//                        .sync(true)
//                        .executor(com.yangyun.llmai.ai.tool.ToolExecutor.BACKEND)
//                        .handler(argsJson -> "ok")
//                        .build()
//        ));
//        // 反射设置 serverTools
//        Map<String, java.util.Set<String>> serverTools = new HashMap<>();
//        serverTools.put("fuyao-a-share",        java.util.Set.of("fuyao-a-share__get_stock_quote", "fuyao-a-share__get_kline"));
//        serverTools.put("fuyao-a-share-index",  java.util.Set.of("fuyao-a-share-index__get_index"));
//        serverTools.put("fuyao-fund",           java.util.Set.of("fuyao-fund__get_fund_nav"));
//        serverTools.put("fuyao-meta",           java.util.Set.of("fuyao-meta__market_overview"));
//        Field f = McpClientManager.class.getDeclaredField("serverTools");
//        f.setAccessible(true);
//        f.set(mgr, new java.util.concurrent.ConcurrentHashMap<>(serverTools));
//
//        // 真正测
//        AgentRegistry agentRegistry = new AgentRegistry();
//        com.yangyun.llmai.ai.config.AgentConfigProperties props = new com.yangyun.llmai.ai.config.AgentConfigProperties();
//        FinanceAgentBootstrap bootstrap = new FinanceAgentBootstrap(mgr, agentRegistry, props);
//        bootstrap.registerFinanceAgent();
//
//        // 断言：financeAgent 已注册，绑定了 5 个工具
//        var opt = agentRegistry.get("financeAgent");
//        assertTrue(opt.isPresent(), "financeAgent 应该被注册");
//        Agent agent = opt.get();
//        assertEquals(5, agent.getTools().size(), "应绑定 5 个聚合工具");
//        assertTrue(agent.getTools().contains("fuyao-a-share__get_stock_quote"));
//        assertTrue(agent.getTools().contains("fuyao-meta__market_overview"));
//
//        // 断言：description 和 systemPrompt 不空
//        assertFalse(agent.getDescription().isBlank());
//        assertFalse(agent.getSystemPrompt().isBlank());
//
//        // 断言：routeExample 含 finance 关键场景
//        assertTrue(agent.getRouteExample().contains("茅台"), "路由示例应包含茅台");
//        // 路由示例里所有 4 个 fuyao server 都应该出现一行
//        assertTrue(agent.getRouteExample().contains("fuyao-a-share"), "示例包含 a-share");
//        assertTrue(agent.getRouteExample().contains("fuyao-a-share-index"), "示例包含 a-share-index");
//        assertTrue(agent.getRouteExample().contains("fuyao-fund"), "示例包含 fund");
//        assertTrue(agent.getRouteExample().contains("fuyao-meta"), "示例包含 meta");
//    }
//
//    @Test
//    void should_register_only_configured_servers() throws Exception {
//        // 只配 fuyao-a-share，不在白名单的 server 不应被聚合
//        ToolFactory tf = new ToolFactory(om);
//        SimpleMeterRegistry registry = new SimpleMeterRegistry();
//        McpClientManager mgr = new McpClientManager(new McpProperties(), tf, registry);
//
//        Map<String, java.util.Set<String>> serverTools = new HashMap<>();
//        serverTools.put("fuyao-a-share",  java.util.Set.of("fuyao-a-share__get_stock_quote"));
//        serverTools.put("other-server",   java.util.Set.of("other__some_tool"));  // 不在白名单
//        Field f = McpClientManager.class.getDeclaredField("serverTools");
//        f.setAccessible(true);
//        f.set(mgr, new java.util.concurrent.ConcurrentHashMap<>(serverTools));
//
//        AgentRegistry agentRegistry = new AgentRegistry();
//        com.yangyun.llmai.ai.config.AgentConfigProperties props = new com.yangyun.llmai.ai.config.AgentConfigProperties();
//        new FinanceAgentBootstrap(mgr, agentRegistry, props).registerFinanceAgent();
//
//        Agent agent = agentRegistry.require("financeAgent");
//        assertEquals(1, agent.getTools().size());
//        assertTrue(agent.getTools().contains("fuyao-a-share__get_stock_quote"));
//        assertFalse(agent.getTools().contains("other__some_tool"),
//                "非白名单 server 的工具不应被聚合");
//    }
//
//    /**
//     * K 部分验证：yml 中显式配置的 routeExample 应优先于动态生成的示例。
//     */
//    @Test
//    void should_use_yml_route_example_when_configured() throws Exception {
//        ToolFactory tf = new ToolFactory(om);
//        SimpleMeterRegistry registry = new SimpleMeterRegistry();
//        McpClientManager mgr = new McpClientManager(new McpProperties(), tf, registry);
//
//        Map<String, java.util.Set<String>> serverTools = new HashMap<>();
//        serverTools.put("fuyao-a-share", java.util.Set.of("fuyao-a-share__get_stock_quote"));
//        Field f = McpClientManager.class.getDeclaredField("serverTools");
//        f.setAccessible(true);
//        f.set(mgr, new java.util.concurrent.ConcurrentHashMap<>(serverTools));
//
//        // 配置 yml financeAgent.route-example
//        com.yangyun.llmai.ai.config.AgentConfigProperties props = new com.yangyun.llmai.ai.config.AgentConfigProperties();
//        com.yangyun.llmai.ai.config.AgentConfigProperties.AgentInstance ymlCfg =
//                new com.yangyun.llmai.ai.config.AgentConfigProperties.AgentInstance();
//        ymlCfg.setDesc("yml 中的描述");
//        ymlCfg.setRouteExample("用户问题=>fuyao-a-share__get_stock_quote");
//        props.getAgents().put("financeAgent", ymlCfg);
//
//        AgentRegistry agentRegistry = new AgentRegistry();
//        new FinanceAgentBootstrap(mgr, agentRegistry, props).registerFinanceAgent();
//
//        Agent agent = agentRegistry.require("financeAgent");
//        assertEquals("yml 中的描述", agent.getDescription(), "desc 应来自 yml");
//        assertEquals("用户问题=>fuyao-a-share__get_stock_quote",
//                agent.getRouteExample(), "route-example 应来自 yml");
//    }
//
//    /**
//     * L 部分验证：yml 中配置的 ragMetadata 应被设到 Agent 上，
//     * 且 AgentRegistry.describeAll() 会把它拼进 system prompt。
//     */
//    @Test
//    void should_use_yml_rag_metadata() throws Exception {
//        ToolFactory tf = new ToolFactory(om);
//        SimpleMeterRegistry registry = new SimpleMeterRegistry();
//        McpClientManager mgr = new McpClientManager(new McpProperties(), tf, registry);
//
//        Map<String, java.util.Set<String>> serverTools = new HashMap<>();
//        serverTools.put("fuyao-a-share", java.util.Set.of("fuyao-a-share__get_stock_quote"));
//        Field f = McpClientManager.class.getDeclaredField("serverTools");
//        f.setAccessible(true);
//        f.set(mgr, new java.util.concurrent.ConcurrentHashMap<>(serverTools));
//
//        // yml 配置 ragMetadata
//        com.yangyun.llmai.ai.config.AgentConfigProperties props = new com.yangyun.llmai.ai.config.AgentConfigProperties();
//        com.yangyun.llmai.ai.config.AgentConfigProperties.AgentInstance ymlCfg =
//                new com.yangyun.llmai.ai.config.AgentConfigProperties.AgentInstance();
//        Map<String, Object> rag = new HashMap<>();
//        rag.put("knowledge-bases", java.util.List.of("finance-glossary", "annual-reports"));
//        rag.put("description", "金融词典+年报库");
//        ymlCfg.setRagMetadata(rag);
//        props.getAgents().put("financeAgent", ymlCfg);
//
//        AgentRegistry agentRegistry = new AgentRegistry();
//        new FinanceAgentBootstrap(mgr, agentRegistry, props).registerFinanceAgent();
//
//        Agent agent = agentRegistry.require("financeAgent");
//        // 验证 ragMetadata 已设到 Agent
//        assertEquals(rag, agent.getRagMetadata());
//        // 验证 AgentRegistry.describeAll() 会把它拼进输出
//        String described = agentRegistry.describeAll();
//        assertTrue(described.contains("[RAG:"), "describeAll() 应包含 RAG 标记");
//        assertTrue(described.contains("finance-glossary"), "describeAll() 应包含知识库名");
//        assertTrue(described.contains("金融词典+年报库"), "describeAll() 应包含知识库说明");
//    }
//
//    /**
//     * L 部分边界验证：ragMetadata 为空时不应输出 [RAG:] 标记。
//     */
//    @Test
//    void should_skip_rag_marker_when_no_metadata() {
//        Agent agent = com.yangyun.llmai.ai.agent.Agent.builder("chatAgent")
//                .description("普通 chat")
//                .build();
//        AgentRegistry agentRegistry = new AgentRegistry();
//        agentRegistry.register(agent);
//
//        String described = agentRegistry.describeAll();
//        assertFalse(described.contains("[RAG:"), "无 RAG 元数据时不应输出标记");
//    }
}
