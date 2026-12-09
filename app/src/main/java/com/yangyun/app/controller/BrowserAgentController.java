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
import com.yangyun.llmai.ai.tool.ToolExecutor;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.service.RagRetriever;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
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
@Slf4j
@RestController
@RequestMapping("/api/browser-agent")
@Tag(name = "浏览器 Agent", description = "无状态模型中转 + 后端工具清单与执行（工具循环由前端维护）")
public class BrowserAgentController {

  /** 对外统一显示的模型名，不暴露真实模型名。 */
  private static final String DISPLAY_MODEL = "YYL 模型";

  /** 最大消息条数，防止恶意请求拖垮模型调用。 */
  private static final int MAX_MESSAGES = 200;

  /** 单条消息 content 长度上限，防止刷超大 prompt 绕过条数限制。 */
  private static final int MAX_CONTENT_LENGTH = 32 * 1024;

  /** 单次模型调用超时（独立线程池，避免占用 Tomcat 工作线程）。 */
  private static final Duration CALL_TIMEOUT = Duration.ofSeconds(120);

  /** 单次工具执行超时。 */
  private static final Duration TOOL_TIMEOUT = Duration.ofSeconds(60);

  private static final String KB_SEARCH_TOOL = "be_kb_search";

  private final LlmRequestExecutor requestExecutor;
  private final AgentConfigProperties props;
  private final ToolFactory toolFactory;
  private final ObjectMapper objectMapper;
  private final RagRetriever ragRetriever;
  private final ChatHistoryService chatHistoryService;

  /** 中转接口专用隔离线程池，仅用于给模型调用/工具执行套超时。 */
  private final ExecutorService callExecutor =
      Executors.newFixedThreadPool(8, Thread.ofPlatform().name("browser-agent-", 0).factory());

  /** 进程退出时回收中转线程池。 */
  @PreDestroy
  void shutdownCallExecutor() {
    callExecutor.shutdownNow();
  }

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
    List<Map<String, Object>> tools = normalizeTools(req.tools());
    try {
      ChatResponse response =
          withTimeout(CALL_TIMEOUT, () -> requestExecutor.chat(config, req.messages(), tools));
      return Resp.ok(toResponse(response));
    } catch (TimeoutException e) {
      log.warn("浏览器 Agent complete 调用超时，耗时 {}s", CALL_TIMEOUT.getSeconds());
      throw new BusinessException(504, "模型调用超时，请重试或缩短对话内容");
    } catch (Exception e) {
      // 不把真实模型名、key、供应商错误原文透给前端
      log.error("浏览器 Agent complete 模型调用失败", e);
      throw new BusinessException(502, "模型服务暂时不可用，请稍后重试");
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
      // 浏览器本地工具由前端自行维护，后端不暴露也不执行
      if (def.meta().executor() == ToolExecutor.FRONTEND) {
        continue;
      }
      items.add(
          new ToolMetaItem(
              def.name(),
              def.meta().description(),
              def.meta().parametersSchema(),
              sourceOf(def),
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
    if (def == null || !def.isBrowserCallable() || def.meta().executor() == ToolExecutor.FRONTEND) {
      throw BusinessException.badRequest("工具不存在或未对浏览器 Agent 开放: " + req.name());
    }
    validateArguments(req.name(), args, def.meta().parametersSchema());
    String argsJson;
    try {
      argsJson = objectMapper.writeValueAsString(args);
    } catch (Exception e) {
      throw BusinessException.badRequest("arguments 不是合法的参数对象: " + req.name());
    }
    try {
      // invokeOutcome 内部已把异常转成 error 结果，这里只需识别失败语义后转成可读提示
      ToolOutcome outcome =
          withTimeout(TOOL_TIMEOUT, () -> toolFactory.invokeOutcome(req.name(), argsJson));
      if (outcome.error()) {
        log.warn("浏览器 Agent 工具执行失败，工具={}，原因={}", req.name(), outcome.text());
        throw new BusinessException(502, "工具执行失败: " + req.name());
      }
      return Resp.ok(new ExecuteToolResponse(outcome.textOrEmpty()));
    } catch (TimeoutException e) {
      log.warn("浏览器 Agent 工具执行超时，工具={}，耗时 {}s", req.name(), TOOL_TIMEOUT.getSeconds());
      throw new BusinessException(504, "工具执行超时: " + req.name());
    } catch (BusinessException e) {
      throw e;
    } catch (Exception e) {
      log.error("浏览器 Agent 工具执行异常，工具={}", req.name(), e);
      throw new BusinessException(502, "工具执行失败: " + req.name());
    }
  }

  /** 工具来源标识：与设计文档约定一致（FUNCTION / MCP / KNOWLEDGE_BASE）。 */
  private String sourceOf(ToolDefinition def) {
    // 知识库检索是后端内置能力，按名称直接识别，不依赖命名前缀约定
    if (KB_SEARCH_TOOL.equals(def.name())) {
      return "KNOWLEDGE_BASE";
    }
    return "FUNCTION";
  }

  /** 参数 JSON Schema 校验：只对声明了 schema 的工具生效，快速失败避免把非法参数送给工具。 */
  private void validateArguments(
      String toolName, Map<String, Object> args, Map<String, Object> schema) {
    if (schema == null || schema.isEmpty()) {
      return;
    }
    Object requiredValue = schema.get("required");
    if (!(requiredValue instanceof List<?> required) || required.isEmpty()) {
      return;
    }
    List<String> missing = new ArrayList<>();
    for (Object item : required) {
      String key = String.valueOf(item);
      if (!args.containsKey(key) || args.get(key) == null) {
        missing.add(key);
      }
    }
    if (!missing.isEmpty()) {
      throw BusinessException.badRequest(
          "工具 " + toolName + " 参数不合法，缺少必填参数: " + String.join(", ", missing));
    }
  }

  /** 给阻塞调用套超时，超时抛 {@link TimeoutException}，避免单次外部调用无限拖住请求线程。 */
  private <T> T withTimeout(Duration timeout, Callable<T> action) throws TimeoutException {
    Future<T> future = callExecutor.submit(action);
    try {
      return future.get(timeout.toSeconds(), TimeUnit.SECONDS);
    } catch (TimeoutException e) {
      future.cancel(true);
      throw e;
    } catch (ExecutionException e) {
      Throwable cause = e.getCause() == null ? e : e.getCause();
      if (cause instanceof RuntimeException re) {
        throw re;
      }
      if (cause instanceof Error err) {
        throw err;
      }
      throw new IllegalStateException(cause == null ? "调用失败" : cause.getMessage(), cause);
    } catch (InterruptedException e) {
      future.cancel(true);
      Thread.currentThread().interrupt();
      throw new BusinessException(500, "请求被中断，请重试");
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

  /**
   * 把前端扁平工具 DTO 规范化为 OpenAI function calling 格式。 前端 /tools 返回 {name, description, inputSchema,
   * source}，模型要求 {type:"function", function:{name, description, parameters}}。已是标准格式的原样保留。
   */
  private List<Map<String, Object>> normalizeTools(List<Map<String, Object>> rawTools) {
    if (rawTools == null || rawTools.isEmpty()) return List.of();
    List<Map<String, Object>> normalized = new ArrayList<>(rawTools.size());
    for (Map<String, Object> tool : rawTools) {
      if (tool == null) continue;
      // 已是标准格式（带 type/function）的不再包装
      if ("function".equals(tool.get("type")) && tool.get("function") instanceof Map) {
        normalized.add(tool);
        continue;
      }
      Object name = tool.get("name");
      if (!(name instanceof String) || ((String) name).isBlank()) {
        continue; // 非法工具定义直接丢弃，避免整批 400
      }
      Object schema = tool.get("inputSchema");
      if (!(schema instanceof Map)) schema = Map.of();
      Map<String, Object> function = new LinkedHashMap<>();
      function.put("name", name);
      Object description = tool.get("description");
      if (description instanceof String) function.put("description", description);
      function.put("parameters", schema);
      Map<String, Object> wrapped = new LinkedHashMap<>();
      wrapped.put("type", "function");
      wrapped.put("function", function);
      normalized.add(wrapped);
    }
    return normalized;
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
      if (contentLength(message.content()) > MAX_CONTENT_LENGTH) {
        throw BusinessException.badRequest(
            "message.content 长度超过上限 " + MAX_CONTENT_LENGTH + "，请精简对话内容");
      }
    }
  }

  /** 估算单条消息文本长度：纯字符串按字符数，多模态分段按各段文本长度累加。 */
  private int contentLength(Object content) {
    if (content == null) {
      return 0;
    }
    if (content instanceof String text) {
      return text.length();
    }
    if (content instanceof List<?> parts) {
      int total = 0;
      for (Object part : parts) {
        total += part == null ? 0 : part.toString().length();
      }
      return total;
    }
    return content.toString().length();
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
    if (response == null || response.choices() == null || response.choices().isEmpty()) {
      // 模型返回空结果时给出可读错误，而不是 500 兜底文案
      throw new BusinessException(502, "模型未返回内容，请稍后重试");
    }
    ChatMessage message = response.choices().getFirst().message();
    if (message == null) {
      throw new BusinessException(502, "模型未返回内容，请稍后重试");
    }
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
