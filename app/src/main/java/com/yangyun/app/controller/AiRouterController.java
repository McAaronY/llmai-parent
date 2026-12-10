package com.yangyun.app.controller;

import com.yangyun.app.module.chat.ChatHistoryService;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentBuilder;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import com.yangyun.llmai.ai.tool.ToolExecutor;
import com.yangyun.llmai.ai.tool.ToolFactory;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.file.PathGuard;
import com.yangyun.llmai.file.TextDetector;
import com.yangyun.llmai.file.storage.FileRecordService;
import com.yangyun.llmai.file.storage.FileStorage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * AI 对话与 Agent 管理入口。
 *
 * <p>核心链路：POST /ai/chat —— 用户提问题（可附加文件） → 意图识别 → Agent调用 → 工具调用 → 输出用户。
 *
 * <p><b>响应统一：</b>所有方法返回 {@link Result}，业务数据放在 {@code data} 下。 {@code /ai/chat} 响应里的 {@link
 * AiConversationService.ConversationAnswer} 视为 一等业务对象直接透传，整体仍包在 {@link Result} 内。
 */
@RequiredArgsConstructor
@RestController
@Tag(name = "AI Agent", description = "AI Agent 对话 / Agent 与工具动态管理")
@SecurityRequirement(name = "bearerAuth")
public class AiRouterController {

  private final AiConversationService conversationService;
  private final AgentRegistry agentRegistry;
  private final ToolFactory toolFactory;

  /**
   * MCP 客户端管理器：{@code GET /api/tools} 靠它剔除 MCP 远端工具。
   *
   * <p>用 {@link ObjectProvider} 延迟获取：MCP 能力可能未启用，直接构造器注入会把整条依赖链提前实例化。
   */
  private final org.springframework.beans.factory.ObjectProvider<
          com.yangyun.llmai.ai.mcp.McpClientManager>
      mcpClientManagerProvider;

  private final com.yangyun.llmai.ai.agent.IntentRouter intentRouter;
  private final com.yangyun.llmai.ai.bootstrap.FinanceAgentBootstrap financeAgentBootstrap;
  private final PathGuard pathGuard;
  private final TextDetector textDetector;
  private final ChatHistoryService chatHistoryService;

  /** 主文件存储（local / minio 按配置切换）：附件统一走这里，图生图读参考图也走这里 */
  private final FileStorage fileStorage;

  /** 上传审计记录：每次附件入库都落一条 file_records */
  private final FileRecordService fileRecordService;

  private static final String AI_CHAT_FILES_DIR = "ai_chat_files";
  private static final int TEXT_ATTACHMENT_CHARS = 20_000;
  private static final long IMAGE_INLINE_LIMIT_BYTES = 2L * 1024 * 1024;

  // ==================== 核心链路 ====================

  @PostMapping(value = "/api/ai/chat", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @Operation(
      summary = "智能对话（统一入口：文本 / 文件）",
      description =
          "用户提问 → 意图识别Agent → 目标Agent调用 → functionCall工具调用 → 最终回答；"
              + "文本和文件上传统一使用 POST /ai/chat，请求体为 multipart/form-data。"
              + "纯文本只传 description 或旧字段 query；文件上传再附带 file。"
              + "响应包含本轮实际命中的 model 与累计 token 用量（输入/输出/缓存）。"
              + "语义记忆按 sessionId 归档：不传则使用默认会话，传回上一轮响应的 memorySessionId "
              + "即可延续纯文本或文件上传对话的语义记忆。"
              + "可选 agent 参数用于跳过意图识别直连指定 Agent（如博客编辑器传 blogAgent）。"
              + "文件会本地保存到 ai_chat_files，文本附件/图片附件会和本轮描述一起提交给模型。"
              + "登录用户的会话会自动绑定到本人账号并把一轮问答写入数据库（ai_chat_session / ai_chat_message），"
              + "未登录不落库；响应中的 model 统一为「YYL 模型」，不会返回真实模型名称。")
  public Result<AiConversationService.ConversationAnswer> chat(
      @Parameter(description = "用户描述或问题（推荐字段）", required = false)
          @RequestParam(value = "description", required = false)
          String description,
      @Parameter(description = "用户问题（兼容旧字段）", required = false)
          @RequestParam(value = "query", required = false)
          String query,
      @Parameter(
              description = "上传的文件（可选；Swagger UI 中显示为二进制文件选择框）",
              required = false,
              schema = @Schema(type = "string", format = "binary"))
          @RequestPart(value = "file", required = false)
          MultipartFile file,
      @Parameter(description = "会话 ID（可选）。不传：登录用户落到自己的默认会话，未登录用户不保存历史", required = false)
          @RequestParam(value = "sessionId", required = false)
          String sessionId,
      @Parameter(
              description = "指定执行这次提问的 Agent 名（可选）。" + "传 blogAgent 就直接走博客写作，跳过意图识别；不传 = 由意图识别自动选",
              required = false)
          @RequestParam(value = "agent", required = false)
          String agent)
      throws IOException {
    String text = firstNonBlank(description, query);
    boolean hasText = text != null && !text.isBlank();
    boolean hasFile = file != null && !file.isEmpty();
    if (!hasText && !hasFile) {
      throw BusinessException.badRequest("description/query/file 不能同时为空");
    }
    // 需求1+2：登录就把本轮会话绑到当前用户并落库；未登录照常回答但不落库
    ChatHistoryService.ChatUser user = chatHistoryService.currentUser();
    String conversationId = chatHistoryService.resolveSessionId(user, sessionId);
    chatHistoryService.checkOwnership(user, conversationId);
    String forcedAgent = agent == null || agent.isBlank() ? null : agent.trim();
    if (forcedAgent != null && agentRegistry.get(forcedAgent).isEmpty()) {
      // 业务错误走统一响应体（HTTP 200 + code=400），别让上层抛 500
      List<String> available = agentRegistry.list().stream().map(Agent::getName).sorted().toList();
      return Resp.err(400, "Agent 不存在: " + forcedAgent + "，可用: " + available);
    }
    ChatUploadResult chat = buildChatUploadResult(hasText ? text : "", file);
    AiConversationService.ConversationAnswer answer =
        conversationService.ask(chat.userQuery(), conversationId, chat.attachments(), forcedAgent);
    if (answer != null) {
      chatHistoryService.saveTurn(
          user,
          ChatHistoryService.Turn.of(
              answer.memorySessionId(), chat.historyText(), chat.attachmentNames(), answer));
    }
    return Resp.ok(answer);
  }

  /**
   * 将上传文件写入主存储（local / minio），并落一条 file_records 审计记录， 返回「存储对象键」（如 {@code
   * ai_chat_files/uuid_name.png}，与旧版本地相对路径同形态，工具可读回）。
   */
  private String storeFile(MultipartFile file) throws IOException {
    String simpleName = safeFileName(file.getOriginalFilename());
    String key = AI_CHAT_FILES_DIR + "/" + UUID.randomUUID() + "_" + simpleName;
    byte[] bytes = file.getBytes();
    fileStorage.put(key, bytes, file.getContentType() == null ? "" : file.getContentType());
    ChatHistoryService.ChatUser user = chatHistoryService.currentUser();
    fileRecordService.recordUpload(
        key,
        simpleName,
        bytes.length,
        file.getContentType(),
        fileStorage.type(),
        FileRecordService.SOURCE_AI_CHAT,
        user == null ? null : user.userId(),
        user == null ? null : user.username(),
        null);
    return key;
  }

  /**
   * 构造提交给会话服务的「文字查询 + 多模态附件」。
   *
   * <p>textQuery 会进入意图识别和语义记忆；图片 base64 等大体积内容只作为本轮附件提交给模型， 不会被长期写进历史，避免上下文记忆被二进制内容撑爆。
   */
  private ChatUploadResult buildChatUploadResult(String description, MultipartFile file)
      throws IOException {
    String desc = description == null ? "" : description;
    if (file == null || file.isEmpty()) {
      return new ChatUploadResult(desc, List.of(), desc, null);
    }
    byte[] bytes = file.getBytes();
    String storedKey = storeFile(file);
    String originalName = safeFileName(file.getOriginalFilename());
    long size = bytes.length;
    List<ContentPart> attachments = new ArrayList<>();
    StringBuilder text = new StringBuilder();
    if (description != null && !description.isBlank()) {
      text.append(description).append("\n\n");
    }
    text.append("[文件上传]\n")
        .append("文件名: ")
        .append(originalName)
        .append("\n")
        .append("存储位置: ")
        .append(fileStorage.type())
        .append("\n")
        .append("存储对象键: ")
        .append(storedKey)
        .append("\n")
        .append("大小: ")
        .append(size)
        .append(" bytes");

    if (isImage(originalName)) {
      if (size <= IMAGE_INLINE_LIMIT_BYTES) {
        attachments.add(
            new ContentPart(
                "image_url",
                null,
                new ContentPart.ImageUrl(dataUrlOf(bytes, imageMime(originalName)), "auto"),
                null));
        text.append("\n类型: image\n处理结果: 图片已转成 image_url 多模态附件提交给模型");
      } else {
        text.append("\n类型: image\n处理结果: 图片过大，只保留存储对象键（未提交二进制内容）")
            .append("\n大小限制: ")
            .append(IMAGE_INLINE_LIMIT_BYTES)
            .append(" bytes");
      }
    } else if (textDetector.isText(bytes)) {
      String fullText = readTextFromBytes(bytes, TEXT_ATTACHMENT_CHARS);
      if (!fullText.isBlank()) {
        attachments.add(new ContentPart("text", fullText, null, null));
      }
      text.append("\n类型: text\n处理结果: 文本已作为 text 附件提交给模型");
    } else if (isPdf(originalName)) {
      text.append("\n类型: pdf\n处理结果: 已保存存储对象键；当前服务未内置 PDF 解析库，未提取正文");
    } else if (isVideo(originalName)) {
      text.append("\n类型: video\n处理结果: 已保存存储对象键；当前服务未内置视频解析库，未提取内容");
    } else {
      text.append("\n类型: binary\n处理结果: 已保存存储对象键；二进制文件未提交给模型");
    }
    text.append("\n[文件上传结束]");
    // 入库用的人话版本：只记用户原话 + 文件名，不记服务器存储细节
    String historyText = (desc.isBlank() ? "" : desc + "\n") + "[附件: " + originalName + "]";
    return new ChatUploadResult(text.toString(), attachments, historyText.trim(), originalName);
  }

  private static String safeFileName(String originalFilename) {
    String name =
        originalFilename == null || originalFilename.isBlank() ? "upload.bin" : originalFilename;
    return Paths.get(name).getFileName().toString();
  }

  private static boolean isImage(String filename) {
    String lower = filename.toLowerCase(Locale.ROOT);
    return lower.endsWith(".png")
        || lower.endsWith(".jpg")
        || lower.endsWith(".jpeg")
        || lower.endsWith(".gif")
        || lower.endsWith(".bmp")
        || lower.endsWith(".webp");
  }

  private static boolean isPdf(String filename) {
    return filename.toLowerCase(Locale.ROOT).endsWith(".pdf");
  }

  private static boolean isVideo(String filename) {
    String lower = filename.toLowerCase(Locale.ROOT);
    return lower.endsWith(".mp4")
        || lower.endsWith(".mov")
        || lower.endsWith(".avi")
        || lower.endsWith(".mkv")
        || lower.endsWith(".webm");
  }

  private static String imageMime(String filename) {
    String lower = filename.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
    if (lower.endsWith(".gif")) return "image/gif";
    if (lower.endsWith(".bmp")) return "image/bmp";
    if (lower.endsWith(".webp")) return "image/webp";
    return "image/png";
  }

  private static String dataUrlOf(byte[] bytes, String mime) {
    return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
  }

  /** 从内存字节截出可读文本（UTF-8，含替换符视为二进制返回空串）。 */
  private static String readTextFromBytes(byte[] bytes, int maxChars) {
    int maxBytes = Math.max(maxChars * 4, 4096);
    String text = new String(bytes, 0, Math.min(bytes.length, maxBytes), StandardCharsets.UTF_8);
    if (text.contains("\uFFFD")) {
      return "";
    }
    return text.length() <= maxChars ? text : text.substring(0, maxChars);
  }

  /**
   * 文件上传后提交给会话服务的文本摘要和多模态附件。
   *
   * @param userQuery 送给模型的正文（含「[文件上传] … 存储对象键」，供工具按存储读回文件）
   * @param attachments 多模态附件
   * @param historyText 写入会话历史的正文（用户原话 + 文件名，不含存储细节）
   * @param attachmentNames 附件文件名（入库 attachments 列）
   */
  private record ChatUploadResult(
      String userQuery,
      List<ContentPart> attachments,
      String historyText,
      String attachmentNames) {}

  private static String firstNonBlank(String first, String second) {
    return first != null && !first.isBlank() ? first : second;
  }

  /** 前端 FRONTEND 工具执行结果回喂：恢复 LLM 推理。 */
  public record ToolCallbackRequest(
      String sessionId,
      String toolCallId,
      /** 前端在浏览器侧执行 FRONTEND 工具后的结果（任意字符串，会作为 tool 角色消息体回传） */
      String result) {}

  @PostMapping("/api/ai/chat/tools/callback")
  @Operation(
      summary = "前端工具执行结果回喂",
      description =
          "当 /ai/chat 响应里出现 sessionId + pendingToolCalls 时，"
              + "前端需要在浏览器侧逐个执行 name(args)，拿到结果后逐个调用本接口。"
              + "后端从 Redis 恢复会话中间态，把 tool 结果回喂 LLM 继续推理，"
              + "直到拿到最终回答（清空 sessionId）或再次遇到 FRONTEND 工具（返回新的 sessionId）。")
  public Result<AiConversationService.ConversationAnswer> toolCallback(
      @RequestBody ToolCallbackRequest req) {
    if (req.sessionId() == null || req.sessionId().isBlank()) {
      throw new IllegalArgumentException("sessionId 不能为空");
    }
    if (req.toolCallId() == null || req.toolCallId().isBlank()) {
      throw new IllegalArgumentException("toolCallId 不能为空");
    }
    String result = req.result() == null ? "" : req.result();
    AiConversationService.ConversationAnswer answer =
        conversationService.resume(req.sessionId(), req.toolCallId(), result);
    // 回喂这一轮用户没有新提问，只补一条助手消息（同样只对登录用户落库）
    if (answer != null) {
      chatHistoryService.saveResume(
          chatHistoryService.currentUser(), answer.memorySessionId(), answer);
    }
    return Resp.ok(answer);
  }

  /** 主动放弃一个会话（取消 / 重置 / 错误后不重试）。 */
  @DeleteMapping("/api/ai/chat/session/{sessionId}")
  @Operation(
      summary = "主动放弃会话",
      description =
          "当不再需要某个 sessionId 时可以调用本接口主动删除，避免 Redis 资源堆积。" + "Redis 也会在 TTL（默认 5 分钟）后自动过期。")
  public Result<Map<String, Object>> discardSession(@PathVariable String sessionId) {
    conversationService.discardSession(sessionId);
    return Resp.ok(Map.of("discarded", sessionId));
  }

  // ==================== HTTP 动态新建 Agent（建造者模式） ====================

  public record CreateAgentRequest(
      String name,
      String description,
      String systemPrompt,
      List<String> tools,
      String routeExample,
      Map<String, Object> ragMetadata,
      Map<String, Object> mcpMetadata,
      Boolean memoryEnabled) {}

  @PostMapping("/api/agents")
  @Operation(summary = "动态新建 Agent", description = "通过建造者模式创建并注册新 Agent，立即生效")
  public Result<Map<String, Object>> createAgent(@RequestBody CreateAgentRequest req) {
    if (req.name() == null || req.name().isBlank()) {
      throw new IllegalArgumentException("name 不能为空");
    }
    AgentBuilder b =
        Agent.builder(req.name())
            .description(req.description())
            .systemPrompt(req.systemPrompt())
            .tools(req.tools())
            .routeExample(req.routeExample())
            .ragMetadata(req.ragMetadata())
            .mcpMetadata(req.mcpMetadata());
    if (req.memoryEnabled() != null) {
      b.memoryEnabled(req.memoryEnabled());
    }
    agentRegistry.registerOrReplace(b.build());
    return Resp.ok(Map.of("registered", req.name()));
  }

  @GetMapping("/api/agents")
  @Operation(summary = "查看全部已注册 Agent")
  public Result<List<Map<String, Object>>> listAgents() {
    List<Map<String, Object>> data =
        agentRegistry.list().stream()
            .map(
                a -> {
                  Map<String, Object> m = new java.util.LinkedHashMap<>();
                  m.put("name", a.getName());
                  m.put("description", a.getDescription());
                  m.put("systemPrompt", a.getSystemPrompt());
                  m.put("tools", a.getTools());
                  m.put("ragMetadata", a.getRagMetadata());
                  m.put("mcpMetadata", a.getMcpMetadata());
                  return m;
                })
            .toList();
    return Resp.ok(data);
  }

  @DeleteMapping("/api/agents/{name}")
  @Operation(summary = "注销 Agent")
  public Result<Map<String, Object>> removeAgent(@PathVariable String name) {
    boolean removed = agentRegistry.remove(name);
    if (!removed) {
      return Resp.err(404, "Agent 不存在: " + name);
    }
    return Resp.ok(Map.of("removed", true));
  }

  // ==================== financeAgent 重建 ====================

  /**
   * financeAgent 热重建：适用于 MCP server reload 后重新聚合工具。 调用流程：MCP admin reload → financeAgent rebuild →
   * AgentRegistry 更新。
   */
  @PostMapping("/api/admin/agents/financeAgent/rebuild")
  @Operation(
      summary = "重建 financeAgent",
      description =
          "重新聚合 fuyao MCP server 已注册的工具、读取 yml 配置，"
              + "覆盖更新 AgentRegistry 中的 financeAgent。"
              + "适合在调过 /api/admin/mcp/servers/*/reload 后调用。")
  public Result<Map<String, Object>> rebuildFinanceAgent() {
    boolean ok = financeAgentBootstrap.rebuild();
    if (!ok) {
      return Resp.err(503, "financeAgent 重建失败：未发现 fuyao MCP server 工具");
    }
    var agent =
        agentRegistry.require(com.yangyun.llmai.ai.bootstrap.FinanceAgentBootstrap.AGENT_NAME);
    Map<String, Object> data = new java.util.LinkedHashMap<>();
    data.put("name", agent.getName());
    data.put("toolCount", agent.getTools().size());
    data.put("tools", agent.getTools());
    data.put("rebuilt", true);
    return Resp.ok(data);
  }

  // ==================== HTTP 动态新建 Function（函数工厂） ====================

  public record CreateToolRequest(
      String name,
      String description,
      String schemaJson,
      List<String> allowedAgents,
      Boolean sync,
      /** 执行位置：{@code BACKEND}（默认，后端 Java 反射/lambda 调用） / {@code FRONTEND}（前端执行） */
      String executor,
      /** 固定返回值：仅 BACKEND 生效；FRONTEND 工具永远不会被后端调用 handler */
      String fixedResult) {}

  @PostMapping("/api/tools")
  @Operation(summary = "动态注册工具函数", description = "与 @AgentTool 注解扫描的工具一起收进函数工厂")
  @io.swagger.v3.oas.annotations.parameters.RequestBody(
      description = "创建工具请求体",
      content =
          @Content(
              mediaType = "application/json",
              examples =
                  @ExampleObject(
                      name = "演示样例",
                      summary = "创建演示工具实例",
                      value =
                          "{\"name\":\"demo_tool\",\"description\":\"演示用自定义工具\",\"schemaJson\":\"{\\\"type\\\":\\\"object\\\",\\\"properties\\\":{\\\"input\\\":{\\\"type\\\":\\\"string\\\"}}}\",\"allowedAgents\":[\"agent_01\"],\"sync\":true,\"executor\":\"BACKEND\",\"fixedResult\":\"{\\\"result\\\":\\\"hello demo\\\"}\"}")))
  public Result<Map<String, Object>> createTool(@RequestBody CreateToolRequest req) {
    if (req.name() == null || req.name().isBlank()) {
      throw new IllegalArgumentException("name 不能为空");
    }
    ToolExecutor exec = ToolExecutor.from(req.executor());
    toolFactory.registerDynamic(
        req.name(),
        req.description() == null ? "" : req.description(),
        req.schemaJson() == null ? "{}" : req.schemaJson(),
        req.allowedAgents(),
        Boolean.TRUE.equals(req.sync()),
        exec,
        args -> req.fixedResult() == null ? "执行成功" : req.fixedResult());
    return Resp.ok(Map.of("registered", req.name(), "executor", exec.name()));
  }

  /**
   * 查看函数工厂中的全部工具。
   *
   * <p>已剔除 MCP 远端工具：它们已在「MCP 管理」页（{@code /admin/mcp}）独立管理与调试， 不应再出现在本列表里重复展示。
   */
  @GetMapping("/api/tools")
  @Operation(summary = "查看函数工厂中的全部工具（不含 MCP 远端工具）")
  public Result<List<String>> listTools() {
    Set<String> mcpToolNames = mcpToolNames();
    List<String> data =
        toolFactory.all().stream()
            .filter(def -> !mcpToolNames.contains(def.name()))
            .map(def -> def.name() + ": " + def.meta().description())
            .sorted()
            .toList();
    return Resp.ok(data);
  }

  /** 当前已注册的 MCP 工具全名集合；MCP 客户端不可用时为空集合（此时也不存在 MCP 工具）。 */
  private Set<String> mcpToolNames() {
    com.yangyun.llmai.ai.mcp.McpClientManager manager = mcpClientManagerProvider.getIfAvailable();
    return manager == null ? Set.of() : manager.allRegisteredToolNames();
  }

  // ==================== 记忆管理 ====================

  // 记忆（历史 / 语义 / 异常）相关接口已拆到 {@link MemoryController}（Swagger 分组「AI 记忆」）

  @DeleteMapping("/api/ai/intent/history")
  @Operation(
      summary = "清除意图识别的路由上下文",
      description = "清空 IntentRouter 内部记录的 (用户问题, 命中 Agent) 上下文；" + "通常用于调试或用户希望重置多轮路由状态。")
  public Result<Map<String, Object>> clearIntentHistory() {
    intentRouter.clearRouteHistory();
    return Resp.ok(Map.of("cleared", "intentHistory"));
  }
}
