package com.yangyun.app.controller;

import com.yangyun.app.module.chat.ChatHistoryService;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 大模型会话历史（登录用户）。
 *
 * <p>需求1：会话与用户绑定、历史入库 —— 写入发生在 {@code POST /ai/chat}（见
 * {@link AiRouterController#chat}），这里负责「回看与管理」：列出我的会话、拉某个会话的历史、删除会话。</p>
 *
 * <p>需求3：这里所有响应里的 {@code modelName} 恒为「YYL 模型」，真实模型名（库里的
 * {@code model_real} 列）没有任何接口会把它吐出去。</p>
 *
 * <p>路径挂在 {@code /api/**} 下，{@code SecurityConfig} 已要求携带 JWT，未登录直接 401。</p>
 */
@RestController
@RequestMapping("/api/chat")
@Tag(name = "AI 会话历史", description = "登录用户的大模型会话列表 / 历史消息 / 新建与删除（模型名统一显示 YYL 模型）")
@SecurityRequirement(name = "bearerAuth")
public class ChatHistoryController {

    private final ChatHistoryService chatHistoryService;

    public ChatHistoryController(ChatHistoryService chatHistoryService) {
        this.chatHistoryService = chatHistoryService;
    }

    /** 新建会话请求体（字段都可省略）。 */
    public record CreateSessionRequest(String title) {}

    /** 新建会话返回：前端后续调 /ai/chat 时把它作为 sessionId 传上来。 */
    public record CreateSessionResponse(String sessionId) {}

    @GetMapping("/sessions")
    @Operation(summary = "我的会话列表",
               description = "按最近活跃倒序返回当前登录用户的大模型会话（一条 = 一个可回看的历史会话）。"
                           + "会话由 POST /ai/chat 首次提问时自动建立，也可用 POST /api/chat/sessions 先建再聊。")
    public Result<List<ChatHistoryService.SessionView>> listSessions(
            @Parameter(description = "返回条数（默认 20，上限 100）")
            @RequestParam(value = "limit", required = false, defaultValue = "20") int limit) {
        return Resp.ok(chatHistoryService.listSessions(chatHistoryService.currentUser(), limit));
    }

    @PostMapping("/sessions")
    @Operation(summary = "新建空会话",
               description = "为当前登录用户生成一个新的 sessionId（前端「新建对话」按钮用）。"
                           + "之后带着它调 POST /ai/chat 即可，标题会在首轮提问时自动取用户问题前 60 字。")
    public Result<CreateSessionResponse> createSession(
            @RequestBody(required = false) CreateSessionRequest request) {
        String sessionId = chatHistoryService.createSession(chatHistoryService.currentUser(),
                request == null ? null : request.title());
        return Resp.ok(new CreateSessionResponse(sessionId));
    }

    @GetMapping("/sessions/{sessionId}/messages")
    @Operation(summary = "会话历史消息",
               description = "按时间正序返回某个会话的问答流水（role=user / assistant）。"
                           + "只能查自己的会话；modelName 固定为「YYL 模型」。")
    public Result<List<ChatHistoryService.MessageView>> listMessages(
            @PathVariable String sessionId,
            @Parameter(description = "返回条数（默认 50，上限 100）")
            @RequestParam(value = "limit", required = false, defaultValue = "50") int limit,
            @Parameter(description = "增量加载：只返回 id 大于该值的消息；0 = 全部")
            @RequestParam(value = "afterId", required = false, defaultValue = "0") long afterId) {
        return Resp.ok(chatHistoryService.listMessages(
                chatHistoryService.currentUser(), sessionId, limit, afterId));
    }

    @DeleteMapping("/sessions/{sessionId}")
    @Operation(summary = "删除会话",
               description = "删除当前登录用户的某个会话及其全部消息（Redis 里的工具暂停中间态会自行按 TTL 过期，无需同步清理）。")
    public Result<Map<String, Object>> deleteSession(@PathVariable String sessionId) {
        ChatHistoryService.ChatUser user = chatHistoryService.currentUser();
        chatHistoryService.deleteSession(user, sessionId);
        return Resp.ok(Map.of("deleted", sessionId));
    }
}
