package com.yangyun.app.controller;

import com.yangyun.app.module.chat.ChatAttachmentAssembler;
import com.yangyun.app.module.chat.ChatHistoryService;
import com.yangyun.app.module.chat.ChatTaskService;
import com.yangyun.app.module.chat.ChatTaskView;
import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.agent.AgentRegistry;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 异步长任务接口：提交即返回 taskId，前端轮询取结果。
 *
 * <h3>三个接口</h3>
 *
 * <ul>
 *   <li>{@code POST /api/ai/chat/async} — 提交任务，立即返回 {@code {taskId}}
 *   <li>{@code GET /api/ai/chat/tasks/{taskId}} — 查状态与结果（终态后 data 结构与同步接口一致）
 *   <li>{@code DELETE /api/ai/chat/tasks/{taskId}} — 取消任务
 * </ul>
 *
 * <h3>为什么要有它（SSE 不够吗）</h3>
 *
 * SSE 连接终究有上限，且链路上每层代理的超时都不受后端控制。批量出图、多轮改写这类 可能跑十几分钟的任务走「提交 + 轮询」更稳：提交瞬间返回，之后每次轮询都是毫秒级短请求。
 *
 * <h3>权限</h3>
 *
 * 任务记录里存了提交者 userId，查询与取消都会校验归属，查别人的任务返回 403。
 */
@RestController
@RequestMapping("/api/ai/chat")
@Tag(name = "AI 异步长任务", description = "长耗时 AI 任务的异步出口：提交后轮询取结果")
@SecurityRequirement(name = "bearerAuth")
public class AiAsyncChatController {

  private static final Logger log = LoggerFactory.getLogger(AiAsyncChatController.class);

  private final ChatTaskService taskService;
  private final ChatHistoryService chatHistoryService;
  private final ChatAttachmentAssembler attachmentAssembler;
  private final AgentRegistry agentRegistry;

  public AiAsyncChatController(
      ChatTaskService taskService,
      ChatHistoryService chatHistoryService,
      ChatAttachmentAssembler attachmentAssembler,
      AgentRegistry agentRegistry) {
    this.taskService = taskService;
    this.chatHistoryService = chatHistoryService;
    this.attachmentAssembler = attachmentAssembler;
    this.agentRegistry = agentRegistry;
  }

  /** 提交任务成功后的返回体 */
  public record SubmitTaskResponse(String taskId) {}

  /**
   * 提交一个异步长任务。
   *
   * @param description 用户问题（推荐字段）
   * @param query 用户问题（兼容旧字段）
   * @param file 上传附件，可空
   * @param sessionId 会话 ID，可空
   * @param agent 指定 Agent，可空
   * @return taskId
   */
  @PostMapping(value = "/async", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @Operation(
      summary = "提交异步长任务",
      description =
          "立即返回 taskId（不等执行结果）。之后用 GET /api/ai/chat/tasks/{taskId} 轮询："
              + "status 为 SUCCESS 时 data 就是完整回答（结构同 POST /ai/chat）；"
              + "FAILED / CANCELLED 时看 errorMessage。"
              + "适合批量出图、多轮改写这类可能跑十几分钟的任务。")
  public Result<SubmitTaskResponse> submit(
      @Parameter(description = "用户描述或问题（推荐字段）", required = false)
          @RequestParam(value = "description", required = false)
          String description,
      @Parameter(description = "用户问题（兼容旧字段）", required = false)
          @RequestParam(value = "query", required = false)
          String query,
      @Parameter(description = "上传的文件（可选）", schema = @Schema(type = "string", format = "binary"))
          @RequestPart(value = "file", required = false)
          MultipartFile file,
      @Parameter(description = "会话 ID（可选）", required = false)
          @RequestParam(value = "sessionId", required = false)
          String sessionId,
      @Parameter(description = "指定执行这次提问的 Agent 名（可选）", required = false)
          @RequestParam(value = "agent", required = false)
          String agent) {

    String text = firstNonBlank(description, query);
    validate(text, file, agent);

    ChatHistoryService.ChatUser user = chatHistoryService.currentUser();
    String conversationId = chatHistoryService.resolveSessionId(user, sessionId);
    chatHistoryService.checkOwnership(user, conversationId);
    String forcedAgent = normalizeAgent(agent);

    ChatAttachmentAssembler.Assembled upload;
    try {
      upload = attachmentAssembler.assemble(text, file, user);
      upload.requireText();
    } catch (IOException e) {
      log.error("异步任务读取附件失败", e);
      throw new BusinessException(400, "附件读取失败: " + e.getMessage());
    }

    String taskId = taskService.submit(upload, conversationId, forcedAgent, user);
    return Resp.ok(new SubmitTaskResponse(taskId));
  }

  /**
   * 查询任务状态与结果。
   *
   * @param taskId 任务 ID
   * @return 任务快照（status / progress / data / errorMessage）
   */
  @GetMapping("/tasks/{taskId}")
  @Operation(
      summary = "查询异步任务状态",
      description =
          "status: PENDING（排队中）/ RUNNING（执行中）/ SUCCESS / FAILED / CANCELLED；"
              + "SUCCESS 时 data 为完整回答（结构同 POST /ai/chat 的 data）；"
              + "只能查自己提交的任务，查别人的返回 403。")
  public Result<ChatTaskView> task(@Parameter(description = "任务 ID") @PathVariable String taskId) {
    return Resp.ok(taskService.find(taskId, currentUserId()));
  }

  /**
   * 取消任务。
   *
   * @param taskId 任务 ID
   * @return 取消后的任务快照
   */
  @DeleteMapping("/tasks/{taskId}")
  @Operation(
      summary = "取消异步任务",
      description =
          "把任务置为 CANCELLED。正在执行的 Agent 会跑完但结果被丢弃（已在等模型响应的请求无法中途打断）。" + "已结束的任务再调本接口会直接返回当前状态。")
  public Result<ChatTaskView> cancel(
      @Parameter(description = "任务 ID") @PathVariable String taskId) {
    return Resp.ok(taskService.cancel(taskId, currentUserId()));
  }

  /** 当前登录用户 ID；未登录返回 null */
  private Long currentUserId() {
    ChatHistoryService.ChatUser user = chatHistoryService.currentUser();
    return user == null ? null : user.userId();
  }

  /** 入参校验：与同步接口同口径 */
  private void validate(String text, MultipartFile file, String agent) {
    boolean hasText = text != null && !text.isBlank();
    boolean hasFile = file != null && !file.isEmpty();
    if (!hasText && !hasFile) {
      throw BusinessException.badRequest("description/query/file 不能同时为空");
    }
    if (agent != null && !agent.isBlank() && agentRegistry.get(agent.trim()).isEmpty()) {
      List<String> available = agentRegistry.list().stream().map(Agent::getName).sorted().toList();
      throw BusinessException.badRequest("Agent 不存在: " + agent + "，可用: " + available);
    }
  }

  /** 指定 Agent 归一化：空白串按未指定处理 */
  private static String normalizeAgent(String agent) {
    return agent == null || agent.isBlank() ? null : agent.trim();
  }

  private static String firstNonBlank(String first, String second) {
    return first != null && !first.isBlank() ? first : second;
  }
}
