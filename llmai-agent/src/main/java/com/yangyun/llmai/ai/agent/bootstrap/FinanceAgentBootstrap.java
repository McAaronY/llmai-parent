package com.yangyun.llmai.ai.agent.bootstrap;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.mcp.McpClientManager;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * financeAgent 启动器。
 *
 * <p>职责：项目启动后，把 fuyao 4 个 MCP server 注册到 ToolFactory 的所有工具
 * 聚合成一个 financeAgent 注册到 {@link AgentRegistry}，使意图识别能路由到它。</p>
 *
 * <h3>为什么不在 {@code @Agent} 注解里写死工具名？</h3>
 * MCP 工具名是运行时从远端 server 拉的（{@code tools/list}），编译期无法预知。
 * 注解式只能写静态名字，会跟实际工具列表错位。所以用 {@code @PostConstruct}
 * 动态构建并注册 Agent。
 *
 * <h3>配置来源（K 部分：routeExample 集中管理）</h3>
 * <ul>
 *   <li>{@code description} / {@code routeExample} / {@code ragMetadata} 全部从
 *       {@code llm.agents.financeAgent.*} yml 配置读取（与 chatAgent / systemAgent 风格一致）</li>
 *   <li>yml 未配置时回退到代码内置默认值，启动不阻塞</li>
 * </ul>
 *
 * <h3>绑定策略</h3>
 * <ul>
 *   <li>只聚合 4 个 fuyao MCP server 注册的工具（其他 MCP server 不会被自动聚合）</li>
 *   <li>聚合得到的工具列表绑定到 financeAgent（{@code boundTools} 非空 ⇒ 取交集）</li>
 *   <li>未连上任何 fuyao server 时跳过注册（不会影响应用启动）</li>
 * </ul>
 *
 * <h3>热重启兼容</h3>
 * MCP admin 接口 reload 某 server 时，{@link McpClientManager} 会更新
 * {@code ToolFactory} 的工具注册，但 <b>不会</b>自动重建 financeAgent。
 * 如需重建，调 {@code /api/admin/agents/financeAgent/rebuild}（参见
 * {@code AiRouterController}）。
 */
@Component
@RequiredArgsConstructor
public class FinanceAgentBootstrap {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(FinanceAgentBootstrap.class);

    /** 视为 financeAgent 工具源的所有 MCP server 名 */
    public static final List<String> FINANCE_MCP_SERVERS = List.of(
            "fuyao-a-share",
            "fuyao-a-share-index",
            "fuyao-fund",
            "fuyao-meta"
    );

    /** financeAgent 在 AgentRegistry / yml 中的名字 */
    public static final String AGENT_NAME = "financeAgent";

    /** 代码内置的默认描述（yml 未配 desc 时使用） */
    private static final String DEFAULT_DESC =
            "金融数据分析师，专门查询 A 股个股行情、指数行情、基金净值、宏观经济/市场概况等数据。"
                    + "输入股票代码（如 600519）、基金代码、指数名称或宏观问题，由本 Agent 通过 MCP 工具获取数据并分析。";

    /** 代码内置的默认 systemPrompt（yml 未配时使用） */
    private static final String DEFAULT_SYSTEM_PROMPT = """
            你是金融数据分析师「financeAgent」，主要职责：
            1. 根据用户问题，调用可用的 MCP 工具获取真实行情/数据；
            2. 数据回来后用自然语言给出简要分析（涨跌、对比、趋势提示），不要编造数据；
            3. 多步骤查询时（如"先查股价再查指数"），按需多次调用工具，最后汇总；
            4. 涉及主观投资建议时，明确声明"非投资建议"；
            5. 中文回答，简洁专业，避免冗长；
            6. 工具返回为空或报错时，直接告知用户，不要假装拿到了数据。
            """;

    /** 代码内置的默认 RAG 元数据（yml 未配 rag-metadata 时使用） */
    private static final Map<String, Object> DEFAULT_RAG_METADATA = Map.of(
            "knowledge-bases", List.of("finance-glossary"),
            "description", "金融术语词典，可补充金融术语解释"
    );

    private final McpClientManager mcpClientManager;
    private final AgentRegistry agentRegistry;
    private final AgentConfigProperties configProperties;

    @PostConstruct
    public void registerFinanceAgent() {
        rebuild();
    }

    /**
     * 重建 financeAgent：重新聚合 MCP 工具 + 重新读取 yml 配置。
     * 可供 admin 接口热重发（如 MCP server reload 后调用）。
     *
     * @return 是否成功重建。false 表示未发现 fuyao MCP 工具，跳过重建
     */
    public boolean rebuild() {
        // 1. 聚合所有 fuyao MCP server 已注册的工具
        List<String> allTools = new ArrayList<>();
        for (String serverName : FINANCE_MCP_SERVERS) {
            Set<String> tools = mcpClientManager.toolsOf(serverName);
            if (!tools.isEmpty()) {
                allTools.addAll(tools);
                log.info("📊 financeAgent 聚合 [{}] 工具 {} 个", serverName, tools.size());
            }
        }

        // 2. 没聚合到任何工具时跳过（启动时不阻塞）
        if (allTools.isEmpty()) {
            log.warn("⚠️ financeAgent 跳过注册：未发现 fuyao MCP server 工具，" +
                    "请检查 llm.mcp-servers 配置和 FUYAO_API_KEY 环境变量");
            return false;
        }

        // 3. 读取 yml 配置（K 部分：routeExample / desc / ragMetadata 集中管理）
        AgentConfigProperties.AgentInstance ymlCfg =
                configProperties.resolveAgentConfig(AGENT_NAME);
        String description = (ymlCfg != null && ymlCfg.getDesc() != null && !ymlCfg.getDesc().isBlank())
                ? ymlCfg.getDesc() : DEFAULT_DESC;
        String ymlRouteExample = (ymlCfg != null) ? ymlCfg.getRouteExample() : null;
        Map<String, Object> ragMetadata = (ymlCfg != null && ymlCfg.getRagMetadata() != null
                && !ymlCfg.getRagMetadata().isEmpty())
                ? ymlCfg.getRagMetadata() : DEFAULT_RAG_METADATA;

        // 4. 路由示例优先级：yml 显式配置 > 动态生成（基于真实工具名）> 内置默认
        String routeExample = resolveRouteExample(ymlRouteExample);

        // 5. 构建并注册 financeAgent
        Agent financeAgent = Agent.builder(AGENT_NAME)
                .description(description)
                .systemPrompt(DEFAULT_SYSTEM_PROMPT)
                .tools(allTools)
                .ragMetadata(ragMetadata)
                .memoryEnabled(true)
                // configKey 默认是 agent 名，所以 yml 里 llm.agents.financeAgent.*
                // 会自动被 DefaultModelRouter 读到（baseUrl / model / apiKey / temperature）
                .routeExample(routeExample)
                .build();

        try {
            agentRegistry.registerOrReplace(financeAgent);
            log.info("✅ financeAgent 已注册，绑定 {} 个 MCP 工具，RAG 元数据: {}",
                    allTools.size(), ragMetadata);
            return true;
        } catch (Exception e) {
            log.error("❌ financeAgent 注册失败", e);
            return false;
        }
    }

    /**
     * K 部分：路由示例解析优先级。
     *
     * <ol>
     *   <li>yml 显式配置了 {@code llm.agents.financeAgent.route-example} ⇒ 直接用（运维可控）</li>
     *   <li>否则根据 MCP 实际注册的工具动态生成 few-shot（避免 toolHint 写错）</li>
     * </ol>
     */
    private String resolveRouteExample(String ymlRouteExample) {
        if (ymlRouteExample != null && !ymlRouteExample.isBlank()) {
            log.info("📝 financeAgent.route-example 来自 yml 配置");
            return ymlRouteExample;
        }
        log.info("📝 financeAgent.route-example 动态生成（基于真实工具名）");
        return generateRouteExampleFromMcp();
    }

    /** 动态生成路由示例：每个 fuyao server 取第一个工具作为 toolHint */
    private String generateRouteExampleFromMcp() {
        StringBuilder sb = new StringBuilder();
        sb.append("查贵州茅台股价=>").append(firstToolOf("fuyao-a-share")).append('\n');
        sb.append("贵州茅台 600519 现在多少？=>").append(firstToolOf("fuyao-a-share")).append('\n');
        sb.append("上证指数今天点位=>").append(firstToolOf("fuyao-a-share-index")).append('\n');
        sb.append("易方达蓝筹精选 005827 净值=>").append(firstToolOf("fuyao-fund")).append('\n');
        sb.append("今天市场整体怎么样？=>").append(firstToolOf("fuyao-meta")).append('\n');
        return sb.toString().trim();
    }

    /** 取某个 server 的第一个工具名（路由示例里用作 fallback 提示） */
    private String firstToolOf(String serverName) {
        Set<String> tools = mcpClientManager.toolsOf(serverName);
        if (tools.isEmpty()) {
            return "none";
        }
        return tools.iterator().next();
    }
}
