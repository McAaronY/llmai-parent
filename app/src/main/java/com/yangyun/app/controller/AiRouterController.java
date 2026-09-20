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
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * AI 对话与 Agent 管理入口。
 *
 * <p>核心链路：POST /ai/chat —— 用户提问题（可附加文件） → 意图识别 → Agent调用 → 工具调用 → 输出用户。</p>
 *
 * <p><b>响应统一：</b>所有方法返回 {@link Result}，业务数据放在 {@code data} 下。
 * {@code /ai/chat} 响应里的 {@link AiConversationService.ConversationAnswer} 视为
 * 一等业务对象直接透传，整体仍包在 {@link Result} 内。</p>
 */
@RestController
@Tag(name = "AI Agent", description = "AI Agent 对话 / Agent 与工具动态管理")
@SecurityRequirement(name = "bearerAuth")
public class AiRouterController {

    private final AiConversationService conversationService;
    private final AgentRegistry agentRegistry;
    private final ToolFactory toolFactory;
    private final com.yangyun.llmai.ai.agent.IntentRouter intentRouter;
    private final com.yangyun.llmai.ai.agent.bootstrap.FinanceAgentBootstrap financeAgentBootstrap;
    private final PathGuard pathGuard;
    private final TextDetector textDetector;
    private final ChatHistoryService chatHistoryService;

    private static final String AI_CHAT_FILES_DIR = "ai_chat_files";
    private static final int TEXT_ATTACHMENT_CHARS = 20_000;
    private static final long IMAGE_INLINE_LIMIT_BYTES = 2L * 1024 * 1024;
    
    public AiRouterController(AiConversationService conversationService,
                              AgentRegistry agentRegistry,
                              ToolFactory toolFactory,
                              com.yangyun.llmai.ai.agent.IntentRouter intentRouter,
                              com.yangyun.llmai.ai.agent.bootstrap.FinanceAgentBootstrap financeAgentBootstrap,
                              PathGuard pathGuard,
                              TextDetector textDetector,
                              ChatHistoryService chatHistoryService) {
        this.conversationService = conversationService;
        this.agentRegistry = agentRegistry;
        this.toolFactory = toolFactory;
        this.intentRouter = intentRouter;
        this.financeAgentBootstrap = financeAgentBootstrap;
        this.pathGuard = pathGuard;
        this.textDetector = textDetector;
        this.chatHistoryService = chatHistoryService;
    }

    // ==================== 核心链路 ====================

    @PostMapping(value = "/ai/chat", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "智能对话（统一入口：文本 / 文件）",
               description = "用户提问 → 意图识别Agent → 目标Agent调用 → functionCall工具调用 → 最终回答；"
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
            @RequestParam(value = "description", required = false) String description,
            @Parameter(description = "用户问题（兼容旧字段）", required = false)
            @RequestParam(value = "query", required = false) String query,
            @Parameter(
                    description = "上传的文件（可选；Swagger UI 中显示为二进制文件选择框）",
                    required = false,
                    schema = @Schema(type = "string", format = "binary"))
            @RequestPart(value = "file", required = false) MultipartFile file,
            @Parameter(description = "会话 ID（可选）。不传：登录用户落到自己的默认会话，未登录用户不保存历史", required = false)
            @RequestParam(value = "sessionId", required = false) String sessionId,
            @Parameter(description = "指定执行这次提问的 Agent 名（可选）。"
                    + "传 blogAgent 就直接走博客写作，跳过意图识别；不传 = 由意图识别自动选",
                    required = false)
            @RequestParam(value = "agent", required = false) String agent) throws IOException {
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
            List<String> available = agentRegistry.list().stream()
                    .map(Agent::getName).sorted().toList();
            return Resp.err(400, "Agent 不存在: " + forcedAgent + "，可用: " + available);
        }
        ChatUploadResult chat = buildChatUploadResult(hasText ? text : "", file);
        AiConversationService.ConversationAnswer answer =
                conversationService.ask(chat.userQuery(), conversationId, chat.attachments(), forcedAgent);
        if (answer != null) {
            chatHistoryService.saveTurn(user, ChatHistoryService.Turn.of(
                    answer.memorySessionId(), chat.historyText(), chat.attachmentNames(), answer));
        }
        return Resp.ok(answer);
    }

    /**
     * 将上传文件安全保存到 AI 聊天目录，并返回可被后续 Agent/工具读取的本地路径。
     */
    private Path storeFile(MultipartFile file) throws IOException {
        Path targetDir = pathGuard.safeFilePath(AI_CHAT_FILES_DIR);
        Files.createDirectories(targetDir);
        String simpleName = safeFileName(file.getOriginalFilename());
        Path targetPath = targetDir.resolve(UUID.randomUUID() + "_" + simpleName);
        file.transferTo(targetPath.toAbsolutePath());
        return targetPath;
    }

    /**
     * 构造提交给会话服务的「文字查询 + 多模态附件」。
     *
     * <p>textQuery 会进入意图识别和语义记忆；图片 base64 等大体积内容只作为本轮附件提交给模型，
     * 不会被长期写进历史，避免上下文记忆被二进制内容撑爆。</p>
     */
    private ChatUploadResult buildChatUploadResult(String description, MultipartFile file) throws IOException {
        String desc = description == null ? "" : description;
        if (file == null || file.isEmpty()) {
            return new ChatUploadResult(desc, List.of(), desc, null);
        }
        Path stored = storeFile(file);
        String originalName = safeFileName(file.getOriginalFilename());
        long size = file.getSize();
        List<ContentPart> attachments = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        if (description != null && !description.isBlank()) {
            text.append(description).append("\n\n");
        }
        text.append("[文件上传]\n")
                .append("文件名: ").append(originalName).append("\n")
                .append("本地路径: ").append(stored.toAbsolutePath()).append("\n")
                .append("大小: ").append(size).append(" bytes");

        if (isImage(originalName)) {
            if (size <= IMAGE_INLINE_LIMIT_BYTES) {
                attachments.add(imageContentPart(stored, imageMime(originalName)));
                text.append("\n类型: image\n处理结果: 图片已转成 image_url 多模态附件提交给模型");
            } else {
                text.append("\n类型: image\n处理结果: 图片过大，只保留文件路径（未提交二进制内容）")
                        .append("\n大小限制: ").append(IMAGE_INLINE_LIMIT_BYTES).append(" bytes");
            }
        } else if (textDetector.isTextFile(stored)) {
            String fullText = readTextLimited(stored, TEXT_ATTACHMENT_CHARS);
            if (!fullText.isBlank()) {
                attachments.add(new ContentPart("text", fullText, null, null));
            }
            text.append("\n类型: text\n处理结果: 文本已作为 text 附件提交给模型");
        } else if (isPdf(originalName)) {
            text.append("\n类型: pdf\n处理结果: 已保存本地路径；当前服务未内置 PDF 解析库，未提取正文");
        } else if (isVideo(originalName)) {
            text.append("\n类型: video\n处理结果: 已保存本地路径；当前服务未内置视频解析库，未提取内容");
        } else {
            text.append("\n类型: binary\n处理结果: 已保存本地路径；二进制文件未提交给模型");
        }
        text.append("\n[文件上传结束]");
        // 入库用的人话版本：只记用户原话 + 文件名，不记服务器本地绝对路径
        String historyText = (desc.isBlank() ? "" : desc + "\n") + "[附件: " + originalName + "]";
        return new ChatUploadResult(text.toString(), attachments, historyText.trim(), originalName);
    }

    private static String safeFileName(String originalFilename) {
        String name = originalFilename == null || originalFilename.isBlank() ? "upload.bin" : originalFilename;
        return Paths.get(name).getFileName().toString();
    }

    private static boolean isImage(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".gif") || lower.endsWith(".bmp") || lower.endsWith(".webp");
    }

    private static boolean isPdf(String filename) {
        return filename.toLowerCase(Locale.ROOT).endsWith(".pdf");
    }

    private static boolean isVideo(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".avi")
                || lower.endsWith(".mkv") || lower.endsWith(".webm");
    }

    private static String imageMime(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".bmp")) return "image/bmp";
        if (lower.endsWith(".webp")) return "image/webp";
        return "image/png";
    }

    private static ContentPart imageContentPart(Path stored, String mime) throws IOException {
        byte[] bytes = Files.readAllBytes(stored);
        String dataUrl = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
        return new ContentPart("image_url", null, new ContentPart.ImageUrl(dataUrl, "auto"), null);
    }

    private static String readTextLimited(Path path, int maxChars) throws IOException {
        int maxBytes = Math.max(maxChars * 4, 4096);
        byte[] bytes;
        try (var in = Files.newInputStream(path)) {
            bytes = in.readNBytes(maxBytes);
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.contains("\uFFFD")) {
            return "";
        }
        return text.length() <= maxChars ? text : text.substring(0, maxChars);
    }

    /**
     * 文件上传后提交给会话服务的文本摘要和多模态附件。
     *
     * @param userQuery       送给模型的正文（含「[文件上传] … 本地路径」，供工具读文件）
     * @param attachments     多模态附件
     * @param historyText     写入会话历史的正文（用户原话 + 文件名，不含服务器路径）
     * @param attachmentNames 附件文件名（入库 attachments 列）
     */
    private record ChatUploadResult(String userQuery,
                                    List<ContentPart> attachments,
                                    String historyText,
                                    String attachmentNames) {}

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first : second;
    }

    /**
     * 前端 FRONTEND 工具执行结果回喂：恢复 LLM 推理。
     */
    public record ToolCallbackRequest(
            String sessionId,
            String toolCallId,
            /** 前端在浏览器侧执行 FRONTEND 工具后的结果（任意字符串，会作为 tool 角色消息体回传） */
            String result) {}

    @PostMapping("/ai/chat/tools/callback")
    @Operation(summary = "前端工具执行结果回喂",
               description = "当 /ai/chat 响应里出现 sessionId + pendingToolCalls 时，" +
                             "前端需要在浏览器侧逐个执行 name(args)，拿到结果后逐个调用本接口。" +
                             "后端从 Redis 恢复会话中间态，把 tool 结果回喂 LLM 继续推理，" +
                             "直到拿到最终回答（清空 sessionId）或再次遇到 FRONTEND 工具（返回新的 sessionId）。")
    public Result<AiConversationService.ConversationAnswer> toolCallback(@RequestBody ToolCallbackRequest req) {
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
            chatHistoryService.saveResume(chatHistoryService.currentUser(),
                    answer.memorySessionId(), answer);
        }
        return Resp.ok(answer);
    }

    /**
     * 主动放弃一个会话（取消 / 重置 / 错误后不重试）。
     */
    @DeleteMapping("/ai/chat/session/{sessionId}")
    @Operation(summary = "主动放弃会话",
               description = "当不再需要某个 sessionId 时可以调用本接口主动删除，避免 Redis 资源堆积。" +
                             "Redis 也会在 TTL（默认 5 分钟）后自动过期。")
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
        AgentBuilder b = Agent.builder(req.name())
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
        List<Map<String, Object>> data = agentRegistry.list().stream()
                .map(a -> {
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
     * financeAgent 热重建：适用于 MCP server reload 后重新聚合工具。
     * 调用流程：MCP admin reload → financeAgent rebuild → AgentRegistry 更新。
     */
    @PostMapping("/api/admin/agents/financeAgent/rebuild")
    @Operation(summary = "重建 financeAgent",
               description = "重新聚合 fuyao MCP server 已注册的工具、读取 yml 配置，" +
                             "覆盖更新 AgentRegistry 中的 financeAgent。" +
                             "适合在调过 /api/admin/mcp/servers/*/reload 后调用。")
    public Result<Map<String, Object>> rebuildFinanceAgent() {
        boolean ok = financeAgentBootstrap.rebuild();
        if (!ok) {
            return Resp.err(503, "financeAgent 重建失败：未发现 fuyao MCP server 工具");
        }
        var agent = agentRegistry.require(
                com.yangyun.llmai.ai.agent.bootstrap.FinanceAgentBootstrap.AGENT_NAME);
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
            content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(
                            name = "演示样例",
                            summary = "创建演示工具实例",
                            value = "{\"name\":\"demo_tool\",\"description\":\"演示用自定义工具\",\"schemaJson\":\"{\\\"type\\\":\\\"object\\\",\\\"properties\\\":{\\\"input\\\":{\\\"type\\\":\\\"string\\\"}}}\",\"allowedAgents\":[\"agent_01\"],\"sync\":true,\"executor\":\"BACKEND\",\"fixedResult\":\"{\\\"result\\\":\\\"hello demo\\\"}\"}"
                    )
            )
    )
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
        return Resp.ok(Map.of(
                "registered", req.name(),
                "executor", exec.name()));
    }

    @GetMapping("/api/tools")
    @Operation(summary = "查看函数工厂中的全部工具")
    public Result<List<String>> listTools() {
        List<String> data = toolFactory.all().stream()
                .map(def -> def.name() + ": " + def.meta().description())
                .sorted()
                .toList();
        return Resp.ok(data);
    }

    // ==================== 记忆管理 ====================

    // 记忆（历史 / 语义 / 异常）相关接口已拆到 {@link MemoryController}（Swagger 分组「AI 记忆」）

    @DeleteMapping("/ai/intent/history")
    @Operation(summary = "清除意图识别的路由上下文",
               description = "清空 IntentRouter 内部记录的 (用户问题, 命中 Agent) 上下文；" +
                             "通常用于调试或用户希望重置多轮路由状态。")
    public Result<Map<String, Object>> clearIntentHistory() {
        intentRouter.clearRouteHistory();
        return Resp.ok(Map.of("cleared", "intentHistory"));
    }
}
