package com.yangyun.llmai.bot.update;

import com.yangyun.llmai.bot.ai.AiButlerService;
import com.yangyun.llmai.bot.game.GameService;
import com.yangyun.llmai.bot.mute.MuteService;
import com.yangyun.llmai.bot.support.Tokens;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Bot 命令路由：处理 "/" 开头的指令，返回 true 表示消息已被消费。
 *
 * <pre>
 * /start /help      帮助
 * /status           查询自己的禁言状态
 * /guess [n]        猜数字：开局或直接猜
 * /rps <石头|剪刀|布> 石头剪刀布
 * /dice             掷骰子
 * /rank             胜场排行榜
 * /stop             结束当前游戏
 * /ai <问题>         AI 管家问答
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BotCommandRouter {

    private final TelegramClient telegram;
    private final GameService game;
    private final MuteService mute;
    private final AiButlerService ai;

    /**
     * @return true = 已按命令消费；false = 非命令消息，交回调用方
     */
    public boolean handle(String plainToken, String h, long userId, String username, long chatId, String text) {
        if (text == null || !text.startsWith("/")) {
            return false;
        }
        String[] parts = text.trim().split("\\s+", 2);
        String cmd = parts[0].toLowerCase();
        String arg = parts.length > 1 ? parts[1].trim() : "";
        log.info("[Bot命令] cmd={} user={}({}) chat={}", cmd, username, userId, chatId);

        switch (cmd) {
            case "/start", "/help" -> send(plainToken, chatId, helpText(username));
            case "/status", "/mystatus" -> send(plainToken, chatId, muteStatus(h, userId));
            case "/guess" -> send(plainToken, chatId, game.guessCommand(h, userId, username, arg));
            case "/rps" -> send(plainToken, chatId,
                    arg.isBlank() ? "用法：/rps 石头（或 剪刀 / 布）" : game.rps(h, userId, username, arg));
            case "/dice" -> send(plainToken, chatId, game.dice(plainToken, chatId));
            case "/rank" -> send(plainToken, chatId, game.rank(h));
            case "/stop" -> send(plainToken, chatId, game.stop(h, userId));
            case "/ai" -> {
                if (arg.isBlank()) {
                    send(plainToken, chatId, "用法：/ai 你的问题，例如 /ai 帮我查一下北京今天的天气");
                } else if (!ai.available()) {
                    log.warn("[Bot命令] /ai 被调用但 AI 管家不可用 user={}", userId);
                    send(plainToken, chatId, "🤖 AI 管家尚未接入，请联系管理员。");
                } else {
                    send(plainToken, chatId, "🤖 正在思考，请稍候…");
                    ai.askAsync(plainToken, chatId, h, userId, username, arg);
                }
            }
            default -> send(plainToken, chatId,
                    "未知指令 " + cmd + "，发送 /help 查看全部可用指令。");
        }
        return true;
    }

    private void send(String plainToken, long chatId, String text) {
        try {
            telegram.sendMessage(plainToken, chatId, text);
        } catch (Exception e) {
            log.error("[Bot命令] 回复发送失败 chat={}: {}", chatId, e.getMessage());
        }
    }

    private String helpText(String username) {
        return """
                👋 你好 %s！我是你的 Telegram 管家 Bot。

                📌 基础指令
                /help — 查看帮助
                /status — 查询自己的禁言状态

                🎮 游戏
                /guess [数字] — 猜数字（1~100）
                /rps 石头|剪刀|布 — 石头剪刀布
                /dice — 掷骰子
                /rank — 胜场排行榜
                /stop — 结束当前游戏

                🤖 AI 管家
                /ai 你的问题 — 有问必答
                私聊时直接发消息也可以唤起 AI 哦～"""
                .formatted(username == null || username.isBlank() ? "朋友" : "@" + username);
    }

    private String muteStatus(String h, long userId) {
        if (!mute.isMuted(h, userId)) {
            return "✅ 你当前未被禁言。";
        }
        long remain = Math.max(1, mute.remainSeconds(h, userId) / 60);
        return "🚫 你已被禁言，剩余约 " + remain + " 分钟。";
    }
}
