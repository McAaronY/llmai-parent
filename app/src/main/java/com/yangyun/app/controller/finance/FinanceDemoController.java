package com.yangyun.app.controller.finance;

import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * financeAgent 演示 Controller。
 *
 * <p>提供几个典型金融查询的快捷入口，便于 Swagger 直接试用，验证
 * "用户问 → 意图识别 → financeAgent → fuyao MCP 工具 → 结果返回" 完整链路。
 * 所有端点都把请求转发到 {@link AiConversationService#ask(String)}，
 * 跟正式 {@code /ai/chat} 走同样的意图识别 + 工具调用流程。</p>
 *
 * <h3>典型查询模板</h3>
 * <ul>
 *   <li>{@code GET /api/finance/demo/stock/{code}} —— 查个股行情（如 600519）</li>
 *   <li>{@code GET /api/finance/demo/fund/{code}} —— 查基金净值（如 005827）</li>
 *   <li>{@code GET /api/finance/demo/index/{name}} —— 查指数点位（如 上证指数）</li>
 *   <li>{@code GET /api/finance/demo/market} —— 查今日市场概况</li>
 *   <li>{@code GET /api/finance/demo/ask} —— 任意自然语言查询（手动问）</li>
 * </ul>
 *
 * <h3>与 {@code /ai/chat} 的关系</h3>
 * <ul>
 *   <li>本 Controller 不做新的业务逻辑，<b>不</b>直接调 MCP 工具 —— 那样会绕过意图识别</li>
 *   <li>只是把 "用户问法" 模板化，让 Swagger 一键试用不同场景</li>
 *   <li>所有端点都需登录（继承自 SecurityConfig 的 {@code /api/**} 鉴权）</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/finance/demo")
@Tag(name = "FinanceAgent 演示",
        description = "financeAgent 典型查询入口（Swagger 试用），实际走 /ai/chat 完整链路")
@SecurityRequirement(name = "bearerAuth")
public class FinanceDemoController {

    private static final Logger log = LoggerFactory.getLogger(FinanceDemoController.class);

    private final AiConversationService conversationService;
    private final AgentRegistry agentRegistry;

    public FinanceDemoController(AiConversationService conversationService, AgentRegistry agentRegistry) {
        this.conversationService = conversationService;
        this.agentRegistry = agentRegistry;
    }

    /**
     * 启动期预检：financeAgent 是否已注册？
     * 未注册时返回明确错误，提示用户先配置 fuyao MCP。
     */
    private Result<AiConversationService.ConversationAnswer> ensureFinanceAgent() {
        return agentRegistry.get(
                com.yangyun.llmai.ai.agent.bootstrap.FinanceAgentBootstrap.AGENT_NAME)
                .<Result<AiConversationService.ConversationAnswer>>map(a -> null)
                .orElseGet(() -> Resp.err(503,
                        "financeAgent 未注册：请检查 llm.mcp-servers 配置和 FUYAO_API_KEY 环境变量"));
    }

    private Result<AiConversationService.ConversationAnswer> ask(String query) {
        Result<AiConversationService.ConversationAnswer> guard = ensureFinanceAgent();
        if (guard != null) return guard;
        try {
            log.info("📊 financeDemo 查询: {}", query);
            return Resp.ok(conversationService.ask(query));
        } catch (Exception e) {
            log.error("❌ financeDemo 查询失败: {}", query, e);
            return Resp.err(500, "查询失败: " + e.getMessage());
        }
    }

    // ==================== 个股行情 ====================

    @GetMapping("/stock/{code}")
    @Operation(summary = "查个股行情",
               description = "例如 code=600519（贵州茅台），返回 financeAgent 通过 fuyao MCP 拉到的实时行情 + 简要分析")
    public Result<AiConversationService.ConversationAnswer> stock(
            @Parameter(description = "股票代码，如 600519、000001、300750")
            @PathVariable String code) {
        return ask("查股票 " + code + " 的最新行情");
    }

    // ==================== 基金净值 ====================

    @GetMapping("/fund/{code}")
    @Operation(summary = "查基金净值",
               description = "例如 code=005827（易方达蓝筹精选），返回基金最新单位净值 + 近期走势")
    public Result<AiConversationService.ConversationAnswer> fund(
            @Parameter(description = "基金代码，如 005827、161725")
            @PathVariable String code) {
        return ask("查基金 " + code + " 的最新净值");
    }

    // ==================== 指数行情 ====================

    @GetMapping("/index/{name}")
    @Operation(summary = "查指数行情",
               description = "例如 name=上证指数、创业板指、沪深300，返回指数当前点位")
    public Result<AiConversationService.ConversationAnswer> index(
            @Parameter(description = "指数名称，如 上证指数、深证成指、创业板指、沪深300")
            @PathVariable String name) {
        return ask(name + " 现在多少点？");
    }

    // ==================== 市场概况 ====================

    @GetMapping("/market")
    @Operation(summary = "今日市场概况",
               description = "通过 fuyao meta 工具获取市场整体表现（涨跌家数、领涨板块等）")
    public Result<AiConversationService.ConversationAnswer> market() {
        return ask("今天 A 股市场整体怎么样？请简要分析。");
    }

    // ==================== 自定义查询 ====================

    @GetMapping("/ask")
    @Operation(summary = "任意自然语言查询",
               description = "直接传入 query，会被意图识别路由到 financeAgent 或其他 Agent")
    public Result<AiConversationService.ConversationAnswer> askEndpoint(
            @Parameter(description = "自然语言查询", example = "贵州茅台和五粮液股价对比")
            @RequestParam("q") String q) {
        return ask(q);
    }

    // ==================== 健康检查 ====================

    @GetMapping("/status")
    @Operation(summary = "financeAgent 状态检查",
               description = "返回 financeAgent 是否已注册、绑定的工具数、RAG 元数据等")
    public Result<Map<String, Object>> status() {
        Map<String, Object> data = new LinkedHashMap<>();
        var opt = agentRegistry.get(
                com.yangyun.llmai.ai.agent.bootstrap.FinanceAgentBootstrap.AGENT_NAME);
        if (opt.isEmpty()) {
            data.put("registered", false);
            data.put("hint", "financeAgent 未注册。请检查 FUYAO_API_KEY 环境变量、llm.mcp-servers 配置。");
            return Resp.ok(data);
        }
        var a = opt.get();
        data.put("registered", true);
        data.put("name", a.getName());
        data.put("description", a.getDescription());
        data.put("toolCount", a.getTools().size());
        data.put("tools", a.getTools());
        data.put("ragMetadata", a.getRagMetadata());
        data.put("memoryEnabled", a.isMemoryEnabled());
        return Resp.ok(data);
    }
}
