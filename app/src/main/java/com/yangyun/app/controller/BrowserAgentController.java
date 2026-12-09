package com.yangyun.app.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.app.controller.BrowserAgentDtos.CompleteRequest;
import com.yangyun.app.controller.BrowserAgentDtos.CompleteResponse;
import com.yangyun.app.controller.BrowserAgentDtos.ExecuteToolRequest;
import com.yangyun.app.controller.BrowserAgentDtos.ExecuteToolResponse;
import com.yangyun.app.controller.BrowserAgentDtos.ToolCallItem;
import com.yangyun.app.controller.BrowserAgentDtos.ToolMetaItem;
import com.yangyun.app.module.chat.ChatHistoryService;
import com.yangyun.llmai.ai.client.LlmRequestExecutor;
import com.yangyun.llmai.ai.client.model.ChatMessage;
import com.yangyun.llmai.ai.client.model.ChatResponse;
import com.yangyun.llmai.ai.client.model.ResolvedConfig;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.dto.TokenUsage;
import com.yangyun.llmai.ai.tool.ToolCall;
import com.yangyun.llmai.ai.tool.ToolDefinition;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.service.RagRetriever;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 浏览器 Agent 的中转接口：只负责调用模型一次并返回结果，不定义角色、不持有会话状态、不参与工具循环。
 *
 * <p>工具循环由前端维护；后端提供的能力以工具清单形式暴露（见设计文档 BROWSER_AGENT_DESIGN.md）。
 */
@RestController
@RequestMapping("/api/browser-agent")
@Tag(name = "浏览器 Agent", description = "无状态模型中转 + 后端工具清单与执行（工具循环由前端维护）")
public class BrowserAgentController {

  /** 对外统一显示的模型名，不暴露真实模型名。 */
  private static final String DISPLAY_MODEL = "YYL 模型";

  /** 最大消息条数，防止恶意请求拖垮模型调用。 */
  private static final int MAX_MESSAGES = 200;

  private static final String KB_SEARCH_TOOL = "be_kb_search";

  private final LlmRequestExecutor requestExecutor;
  private final AgentConfigProperties props;
  private final ToolFactory toolFactory;
  private final ObjectMapper objectMapper;
  private final RagRetriever ragRetriever;
  private final ChatHistoryService chatHistoryService;

  public BrowserAgentController(
      LlmRequestExecutor requestExecutor,
      AgentConfigProperties props,
      ToolFactory toolFactory,
      ObjectMapper objectMapper,
      RagRetriever ragRetriever,
      ChatHistoryService chatHistoryService) {
    this.requestExecutor = requestExecutor;
    this.props = props;
    this.toolFactory = toolFactory;
    this.objectMapper = objectMapper;
    this.ragRetriever = ragRetriever;
    this.chatHistoryService = chatHistoryService;
  }

  /** 单次模型调用：请求自带完整 messages/tools，后端原样透传，调用一次即返回。 */
  @PostMapping("/complete")
  @Operation(
      summary = "单次模型调用（无状态中转）",
      description = "前端维护对话状态与工具循环；本接口只调一次模型并返回文本或 tool_calls，不存会话、不做角色定义。")
  public Result<CompleteResponse> complete(@RequestBody CompleteRequest req) {
    validateMessages(req.messages());
    ResolvedConfig config = resolveConfig(req);
    try {
      ChatResponse response =
          requestExecutor.chat(
              config, req.messages(), req.tools() == null ? List.of() : req.tools());
      return Resp.ok(toResponse(response));
    } catch (Exception e) {
      // 不把真实模型名、key、供应商错误原文透给前端
      throw new IllegalStateException("模型调用失败，请稍后重试", e);
    }
  }

  /** 后端可提供工具清单：只暴露显式标记 browserCallable 的工具 + 知识库查询。 */
  @GetMapping("/tools")
  @Operation(summary = "浏览器 Agent 可用工具清单", description = "只返回显式开放给浏览器 Agent 的后端工具，浏览器本地工具由前端自行维护。")
  public Result<List<ToolMetaItem>> tools() {
    List<ToolMetaItem> items = new ArrayList<>();
    Collection<ToolDefinition> defs = toolFactory.all();
    for (ToolDefinition def : defs) {
      if (!def.isBrowserCallable()) {
        continue;
      }
      items.add(
          new ToolMetaItem(
              def.name(),
              def.meta().description(),
              def.meta().parametersSchema(),
              def.meta().executor().name(),
              true));
    }
    Map<String, Object> kbProperties =
        Map.of(
            "query",
            Map.of("type", "string", "description", "检索问题"),
            "knowledgeBases",
            Map.of(
                "type", "array",
                "items", Map.of("type", "string"),
                "description", "可选，知识库编码列表，不传则检索全部启用知识库"),
            "topK",
            Map.of("type", "integer", "description", "可选，返回条数"));
    Map<String, Object> kbSchema =
        Map.of("type", "object", "properties", kbProperties, "required", List.of("query"));
    items.add(
        new ToolMetaItem(
            KB_SEARCH_TOOL, "查询知识库：根据用户问题检索已启用的知识库内容，返回相关片段。", kbSchema, "KNOWLEDGE_BASE", true));
    return Resp.ok(items);
  }

  /** 执行后端工具：白名单校验 + 参数校验 + 登录校验（知识库类）。 */
  @PostMapping("/tools/execute")
  @Operation(summary = "执行后端工具", description = "前端在工具循环中执行后端工具时调用；只接受白名单工具。")
  public Result<ExecuteToolResponse> execute(@RequestBody ExecuteToolRequest req) {
    if (req.name() == null || req.name().isBlank()) {
      throw BusinessException.badRequest("工具名不能为空");
    }
    Map<String, Object> args = req.arguments() == null ? Map.of() : req.arguments();
    if (KB_SEARCH_TOOL.equals(req.name())) {
      return Resp.ok(new ExecuteToolResponse(searchKnowledge(args)));
    }
    ToolDefinition def = toolFactory.get(req.name());
    if (def == null || !def.isBrowserCallable()) {
      throw BusinessException.badRequest("工具不存在或未对浏览器 Agent 开放: " + req.name());
    }
    try {
      String result =
          toolFactory
              .invokeOutcome(req.name(), objectMapper.writeValueAsString(args))
              .textOrEmpty();
      return Resp.ok(new ExecuteToolResponse(result));
    } catch (Exception e) {
      throw new IllegalStateException("工具执行失败: " + req.name(), e);
    }
  }

  /** 知识库检索：必须登录，按当前用户可见范围由 RagRetriever 统一过滤。 */
  private String searchKnowledge(Map<String, Object> args) {
    if (chatHistoryService.currentUser() == null) {
      throw BusinessException.badRequest("知识库查询需要登录");
    }
    Object queryValue = args.get("query");
    if (!(queryValue instanceof String query) || query.isBlank()) {
      throw BusinessException.badRequest("query 不能为空");
    }
    @SuppressWarnings("unchecked")
    List<String> bases =
        args.get("knowledgeBases") instanceof List<?> list ? (List<String>) list : null;
    Integer topK = args.get("topK") instanceof Number n ? n.intValue() : null;
    List<RagDtos.SearchHit> hits = ragRetriever.search(bases, query, topK, null);
    try {
      return objectMapper.writeValueAsString(hits);
    } catch (Exception e) {
      throw new IllegalStateException("知识库结果序列化失败", e);
    }
  }

  /** 校验 messages 的基本结构，格式错误快速失败。 */
  private void validateMessages(List<ChatMessage> messages) {
    if (messages == null || messages.isEmpty()) {
      throw BusinessException.badRequest("messages 不能为空");
    }
    if (messages.size() > MAX_MESSAGES) {
      throw BusinessException.badRequest("messages 条数超过上限 " + MAX_MESSAGES);
    }
    for (ChatMessage message : messages) {
      if (message.role() == null
          || !List.of("system", "user", "assistant", "tool").contains(message.role())) {
        throw BusinessException.badRequest("message.role 非法，仅允许 system/user/assistant/tool");
      }
    }
  }

  private ResolvedConfig resolveConfig(CompleteRequest req) {
    double temperature =
        req.temperature() == null ? props.getDefaultTemperature() : req.temperature();
    int maxTokens = req.maxTokens() == null ? props.getDefaultMaxTokens() : req.maxTokens();
    return new ResolvedConfig(
        props.getBaseUrl(),
        props.getApiKey(),
        props.getDefaultModel(),
        temperature,
        maxTokens,
        false);
  }

  private CompleteResponse toResponse(ChatResponse response) {
    ChatMessage message = response.choices().getFirst().message();
    String text = message.content() == null ? "" : message.content().toString();
    List<ToolCallItem> calls = new ArrayList<>();
    if (message.toolCalls() != null) {
      for (ToolCall call : message.toolCalls()) {
        calls.add(new ToolCallItem(call.id(), call.function().name(), call.function().arguments()));
      }
    }
    TokenUsage usage = LlmRequestExecutor.toUsage(response.usage());
    return new CompleteResponse(text, calls, usage, DISPLAY_MODEL);
  }
}
