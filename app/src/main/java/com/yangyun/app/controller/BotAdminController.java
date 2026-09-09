package com.yangyun.app.controller;

import com.yangyun.llmai.bot.admin.BotAdminService;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Bot 后台管理接口（迁移点 5）：/api/bot/admin/**，需 ADMIN 角色（见 SecurityConfig）。
 *
 * <p>所有响应统一为 {@link Result}（{@code code}/{@code message}/{@code data}），
 * 透传 {@link BotAdminService} 的返回值，不做二次包装。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/bot/admin")
@RequiredArgsConstructor
@Tag(name = "Bot 后台管理", description = "运行状态 / 禁言 / 配置 / 排行榜 / 最近消息 / 用户档案（需 ADMIN）")
public class BotAdminController {

    private final BotAdminService adminService;

    public record MuteRequest(@NotBlank(message = "token 必填") String token,
                              Long userId,
                              Integer minutes,
                              String reason,
                              Boolean nativeRestrict) {
    }

    public record UnmuteRequest(@NotBlank(message = "token 必填") String token,
                                Long userId,
                                Boolean nativeUnrestrict) {
    }

    public record ConfigRequest(@NotBlank(message = "token 必填") String token,
                                Map<String, String> config) {
    }

    @GetMapping("/status")
    @Operation(summary = "运行状态总览")
    public Result<Map<String, Object>> status() {
        return adminService.status();
    }

    @GetMapping("/online")
    @Operation(summary = "在线 Bot 列表（token 尾号脱敏）")
    public Result<List<Map<String, Object>>> online() {
        return adminService.onlineBots();
    }

    @PostMapping("/mute")
    @Operation(summary = "禁言用户（nativeRestrict=true 叠加 Telegram 原生群禁言）")
    public Result<Map<String, Object>> mute(@Valid @RequestBody MuteRequest req) {
        if (req.userId() == null || req.minutes() == null) {
            return Resp.err(400, "userId 与 minutes 必填");
        }
        return adminService.muteUser(req.token(), req.userId(), req.minutes(),
                req.reason(), Boolean.TRUE.equals(req.nativeRestrict()));
    }

    @PostMapping("/unmute")
    @Operation(summary = "解除禁言")
    public Result<Map<String, Object>> unmute(@Valid @RequestBody UnmuteRequest req) {
        if (req.userId() == null) {
            return Resp.err(400, "userId 必填");
        }
        return adminService.unmuteUser(req.token(), req.userId(),
                Boolean.TRUE.equals(req.nativeUnrestrict()));
    }

    @GetMapping("/mutes")
    @Operation(summary = "当前禁言名单")
    public Result<List<Map<String, Object>>> mutes(@RequestParam("token") String token) {
        return adminService.listMutes(token);
    }

    @GetMapping("/config")
    @Operation(summary = "读取运行配置（aiReplyEnabled/welcomeMessage 等）")
    public Result<Map<String, String>> getConfig(@RequestParam("token") String token) {
        return adminService.getConfig(token);
    }

    @PostMapping("/config")
    @Operation(summary = "写入运行配置")
    public Result<Void> putConfig(@Valid @RequestBody ConfigRequest req) {
        return adminService.putConfig(req.token(), req.config());
    }

    @GetMapping("/rank")
    @Operation(summary = "游戏胜场排行榜")
    public Result<List<Map<String, Object>>> rank(@RequestParam("token") String token,
                                                  @RequestParam(value = "topN", defaultValue = "10") int topN) {
        return adminService.rank(token, topN);
    }

    @GetMapping("/messages/recent")
    @Operation(summary = "最近消息流水（Redis 环形队列，最多 200 条）")
    public Result<List<Object>> recentMessages(@RequestParam("token") String token,
                                              @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return adminService.recentMessages(token, Math.max(1, Math.min(limit, 200)));
    }

    @GetMapping("/user")
    @Operation(summary = "用户档案（DB + Redis 缓存合并）")
    public Result<Map<String, Object>> user(@RequestParam("token") String token,
                                            @RequestParam("userId") long userId) {
        return adminService.userProfile(token, userId);
    }

    @DeleteMapping("/user/cache")
    @Operation(summary = "清除用户 Redis 缓存")
    public Result<Void> evictUserCache(@RequestParam("token") String token,
                                       @RequestParam("userId") long userId) {
        return adminService.deleteUserCache(token, userId);
    }
}
