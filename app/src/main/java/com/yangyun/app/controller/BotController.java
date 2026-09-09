package com.yangyun.app.controller;

import com.yangyun.llmai.bot.BotService;
import com.yangyun.llmai.bot.SendMarkdownRequest;
import com.yangyun.llmai.common.db.entity.TUserEntity;
import com.yangyun.llmai.common.db.entity.UserMessageEntity;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * Bot 管理接口（对应 Go bot.go 的 /api/bot/**）。
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。
 * HTTP 状态保持 200，业务错误由 {@code body.code} 表达。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/bot")
@RequiredArgsConstructor
@Tag(name = "Telegram Bot", description = "多 Bot 接入与消息推送")
public class BotController {

    private final BotService botService;

    public record AddBotRequest(@NotBlank(message = "token 必填") String token) {
    }

    public record ToggleRequest(@NotBlank(message = "token 必填") String token, Boolean active) {
    }

    public record DeleteBotRequest(@NotBlank(message = "token 必填") String token) {
    }

    public record SendMessageRequest(@NotBlank(message = "token 必填") String token,
                                     Long userId,
                                     @NotBlank(message = "text 必填") String text) {
    }

    public record SendTemplateRequest(@NotBlank(message = "token 必填") String token,
                                      String template,
                                      String date) {
    }

    @PostMapping("/add")
    @Operation(summary = "添加 Bot")
    public Result<Void> add(@Valid @RequestBody AddBotRequest req) {
        return botService.addBot(req.token());
    }

    @GetMapping("/bots")
    @Operation(summary = "Bot 列表")
    public Result<List<Map<String, Object>>> bots() {
        return botService.listBots();
    }

    @PostMapping("/toggle")
    @Operation(summary = "启用/停用 Bot")
    public Result<Void> toggle(@Valid @RequestBody ToggleRequest req) {
        return botService.toggle(req.token(), Boolean.TRUE.equals(req.active()));
    }

    @PostMapping("/delete")
    @Operation(summary = "删除 Bot")
    public Result<Void> delete(@Valid @RequestBody DeleteBotRequest req) {
        return botService.delete(req.token());
    }

    @GetMapping("/userId")
    @Operation(summary = "查询某 Bot 的用户")
    public Result<List<TUserEntity>> userId(@RequestParam("token") String token) {
        return botService.listUsersByToken(token);
    }

    @PostMapping("/sendMessage")
    @Operation(summary = "发送文本消息")
    public Result<Void> sendMessage(@Valid @RequestBody SendMessageRequest req) {
        return botService.sendMessage(req.token(), req.userId(), req.text());
    }

    @PostMapping("/upload")
    @Operation(summary = "通过 Bot 发送文件")
    public Result<Map<String, Object>> upload(@RequestParam("token") String token,
                                              @RequestParam("chat_id") String chatId,
                                              @RequestParam("file") MultipartFile file) throws Exception {
        if (file == null || file.isEmpty()) {
            return Resp.err(400, "file is required");
        }
        return botService.upload(token, chatId, file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/getAllMessage")
    @Operation(summary = "全部消息流水")
    public Result<List<UserMessageEntity>> allMessages() {
        return botService.getAllMessage();
    }

    @PostMapping("/sendTemplate")
    @Operation(summary = "模板公告群发")
    public Result<Void> sendTemplate(@Valid @RequestBody SendTemplateRequest req) {
        return botService.sendTemplate(req.token(), req.template(), req.date());
    }

    @PostMapping("/sendMarkdown")
    @Operation(summary = "富媒体卡片消息")
    public Result<Void> sendMarkdown(@RequestBody SendMarkdownRequest req) {
        return botService.sendMarkdown(req);
    }
}
