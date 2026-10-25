package com.yangyun.llmai.ai.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.fixture.TestGraph;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 完整链路端到端测试：
 *
 * <pre>
 *   用户提问
 *     → Stub LLM（意图识别）  返回 chatAgent
 *     → Stub LLM（chatAgent）  返回 tool_calls（指向真实 MCP 工具）
 *     → ToolFactory.invoke    → McpClientManager.invokeRemote
 *     → 真实 fuyao MCP server  返回结果
 *     → Stub LLM（最终总结）  输出答案
 * </pre>
 *
 * <p>需要环境变量 {@code FUYAO_API_KEY} 存在才执行，否则跳过。</p>
 */
class McpFullPipelineTest {

    private final ObjectMapper om = new ObjectMapper();

    @Test
    @EnabledIfEnvironmentVariable(named = "FUYAO_API_KEY", matches = ".+")
    void full_pipeline_with_real_mcp_and_stub_llm() throws Exception {
        // 1. 复用 TestGraph 的装配（Stub LLM + ToolFactory + Memory + AgentRegistry）
        TestGraph g = TestGraph.create();

        // 2. 准备 SimpleMeterRegistry 验证埋点
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        // 3. 配置 fuyao-meta（市场概况类工具）
        McpProperties props = new McpProperties();
        props.getMcp().setApiKey(System.getenv("FUYAO_API_KEY"));
        props.getMcp().setAuthHeader("X-api-key");
        props.getMcp().setAuthPrefix("");

        McpProperties.McpServerConfig cfg = new McpProperties.McpServerConfig();
        cfg.setUrl("https://fuyao.aicubes.cn/mcp/meta");
        cfg.setRequestTimeoutMs(20000);
        props.getServersMap().put("fuyao-meta", cfg);

        // 4. 启动 MCP 管理器（向 ToolFactory 注册远端工具）
        McpClientManager mgr = new McpClientManager(props, g.toolFactory, registry);
        mgr.init();

        try {
            // 5. 验证工具真的被注册了
            var metaTools = mgr.toolsOf("fuyao-meta");
            assertThat(metaTools).isNotEmpty();
            System.out.println("✅ fuyao-meta 工具列表: " + metaTools);

            // 6. 把第一个工具绑给 chatAgent
            String firstTool = metaTools.iterator().next();
            Agent chatAgent = Agent.builder("chatAgent")
                    .description("通用对话助手")
                    .systemPrompt("你是智能助手，基于工具返回结果简洁回答用户问题")
                    .tool(firstTool)
                    .memoryEnabled(false)
                    .build();
            g.registry.register(chatAgent);

            // 7. 脚本化三次 LLM 响应（参考 FullPipelineFlowTest）
            String intentResp = """
                    [{"intent":"market","confidence":0.95,"targetAgent":"chatAgent","toolHint":"%s"}]
                    """.formatted(firstTool);

            // 第二轮：让 LLM "决定"调用 MCP 工具（注意工具名 = ToolFactory 里的全名）
            String toolCallResp = """
                    {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant",
                      "content":null,
                      "tool_calls":[{"id":"call_mcp_001","type":"function",
                        "function":{"name":"%s","arguments":"{}"}}]}}],"usage":{}}
                    """.formatted(firstTool);

            // 第三轮：拿到工具结果后总结（内容由 MCP server 决定，这里仅断言非空）
            String finalResp = """
                    {"choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant",
                      "content":"根据 MCP 工具返回的数据，市场概况已获取。"}}],"usage":{}}
                    """;

            g.http.script(intentResp, toolCallResp, finalResp);

            // 8. 执行完整对话
            AiConversationService.ConversationAnswer answer =
                    g.conversationService.ask("今天市场怎么样？");

            // 9. 断言：流程没异常 + LLM 最终输出存在
            assertThat(answer.answer()).isNotBlank();
            assertThat(answer.answer()).contains("市场概况");
            System.out.println("✅ 最终答案: " + answer.answer());

            // 10. 断言：埋点被打了（连接 1 次 + 工具调用 1 次）
            var connectCounter = registry.find("mcp.server.connect.count")
                    .tag("server", "fuyao-meta")
                    .tag("result", "success")
                    .counter();
            assertThat(connectCounter).isNotNull();
            assertThat(connectCounter.count()).isEqualTo(1.0);

            var invokeCounter = registry.find("mcp.tool.call.count")
                    .tag("server", "fuyao-meta")
                    .tag("outcome", "success")
                    .counter();
            assertThat(invokeCounter).isNotNull();
            assertThat(invokeCounter.count()).isEqualTo(1.0);

            var invokeTimer = registry.find("mcp.tool.call.duration")
                    .tag("server", "fuyao-meta")
                    .tag("outcome", "success")
                    .timer();
            assertThat(invokeTimer).isNotNull();
            assertThat(invokeTimer.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS))
                    .isGreaterThan(0.0);

            System.out.printf("✅ 埋点: connect=%d, invoke=%d, invoke耗时=%.1fms%n",
                    (long) connectCounter.count(),
                    (long) invokeCounter.count(),
                    invokeTimer.totalTime(java.util.concurrent.TimeUnit.MILLISECONDS));
        } finally {
            mgr.shutdown();
        }
    }
}
