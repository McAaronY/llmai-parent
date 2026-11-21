package com.yangyun.app.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.yangyun.llmai.bot.update.BotUpdateDispatcher;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Telegram Webhook 回调（公开接口，路径参数 token 为明文 botToken）。
 *
 * <p>处理逻辑已下沉到 {@link BotUpdateDispatcher}（llmai-bot 模块），
 * 本控制器仅做 HTTP 协议适配；成功时固定返回
 * {@code {"code":200,"message":"ok","data":{"status":"ok"}}}。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/public/hook")
@RequiredArgsConstructor
@Tag(name = "Telegram Webhook", description = "Telegram Update 回调接收")
public class WebhookController {

    private final BotUpdateDispatcher dispatcher;

    @PostMapping("/{token}")
    @Operation(summary = "接收 Telegram Update")
    public Result<Map<String, String>> hook(@PathVariable("token") String token,
                                            @RequestBody JsonNode update) {
        return dispatcher.handle(token, update);
    }
}
