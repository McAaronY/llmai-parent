package com.yangyun.llmai.bot.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.yangyun.llmai.bot.redis.BotRedisRepository;
import com.yangyun.llmai.bot.telegram.TelegramClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * Bot 内置小游戏（迁移点 3）：猜数字 / 石头剪刀布 / 掷骰子 + Redis 胜场排行榜。
 *
 * <p>设计约定：本服务只产出回复文本，不直接发送消息（掷骰子除外，
 * 因为必须先调 Telegram API 取结果），由调用方（命令路由 / Webhook 分发器）统一发送。</p>
 */
@Slf4j
@Service
public class GameService {

    public static final int GUESS_MIN = 1;
    public static final int GUESS_MAX = 100;
    public static final Duration GAME_TTL = Duration.ofMinutes(15);

    private final BotRedisRepository redis;
    private final TelegramClient telegram;
    private final Random random;

    public GameService(BotRedisRepository redis, TelegramClient telegram, Random random) {
        this.redis = redis;
        this.telegram = telegram;
        this.random = random;
    }

    // ==================== 猜数字 ====================

    /**
     * 处理 /guess 命令：带参数表示直接猜一次；不带参数表示开局。
     */
    public String guessCommand(String h, long userId, String username, String arg) {
        if (arg != null && !arg.isBlank()) {
            try {
                return doGuess(h, userId, Integer.parseInt(arg.trim()));
            } catch (NumberFormatException e) {
                return "参数必须是数字哦，例如：/guess 50";
            }
        }
        if (redis.findGame(h, userId).isPresent()) {
            return "你已有一局进行中啦，直接回复数字即可；发送 /stop 可放弃本局。";
        }
        int target = random.nextInt(GUESS_MAX - GUESS_MIN + 1) + GUESS_MIN;
        redis.saveGame(h, userId, GameSession.newGuess(target, username), GAME_TTL);
        log.info("[游戏-猜数字] 开局 user={} 目标={}({}~{})", userId, target, GUESS_MIN, GUESS_MAX);
        return """
                🎯 猜数字开局！我心里想了一个 %d~%d 的整数。

                直接回复数字即可作答，我会提示大了还是小了；
                发送 /stop 放弃本局，会话 15 分钟后自动过期。""".formatted(GUESS_MIN, GUESS_MAX);
    }

    /**
     * 拦截普通数字消息：若该用户有进行中的猜数字会话则视为一次作答。
     * 返回 Optional.of(回复) 表示消息已被游戏消费；empty 表示与游戏无关。
     */
    public Optional<String> onText(String h, long userId, String text) {
        if (text == null) {
            return Optional.empty();
        }
        String t = text.trim();
        if (!t.matches("\\d{1,4}")) {
            return Optional.empty();
        }
        if (redis.findGame(h, userId).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(doGuess(h, userId, Integer.parseInt(t)));
    }

    /** 执行一次猜测并返回回复文本。 */
    private String doGuess(String h, long userId, int n) {
        Optional<GameSession> opt = redis.findGame(h, userId);
        if (opt.isEmpty()) {
            return "当前没有进行中的猜数字，发送 /guess 开一局吧！";
        }
        GameSession g = opt.get();
        g.setAttempts(g.getAttempts() + 1);
        log.debug("[游戏-猜数字] user={} 第{}次猜测={}", userId, g.getAttempts(), n);

        if (n == g.getTarget()) {
            redis.deleteGame(h, userId);
            double wins = redis.addWin(h, userId, g.getUsername());
            log.info("[游戏-猜数字] user={} 猜中！目标={} 用时{}次", userId, g.getTarget(), g.getAttempts());
            return """
                    🎉 猜对了！答案就是 %d！
                    你一共用了 %d 次，胜场数已达 %.0f。发送 /rank 查看排行榜～
                    再来一局？发送 /guess""".formatted(g.getTarget(), g.getAttempts(), wins);
        }

        boolean tooHigh = n > g.getTarget();
        redis.saveGame(h, userId, g, GAME_TTL); // 刷新 TTL 并保存尝试次数
        String hint = (tooHigh ? "📉 %d 太大了" : "📈 %d 太小了").formatted(n);
        return hint + "，已经猜了 " + g.getAttempts() + " 次。";
    }

    // ==================== 石头剪刀布 ====================

    private static final String[] RPS = {"rock", "scissors", "paper"};

    /** 处理 /rps <石头|剪刀|布>。 */
    public String rps(String h, long userId, String username, String pick) {
        Integer userPick = normalizeRps(pick);
        if (userPick == null) {
            return "用法：/rps 石头（或 剪刀 / 布）";
        }
        int botPick = random.nextInt(3);
        java.util.function.IntFunction<String> emoji = r -> switch (r) {
            case 0 -> "✊ 石头";
            case 1 -> "✌️ 剪刀";
            default -> "✋ 布";
        };
        log.debug("[游戏-RPS] user={} 出{} bot出{}", userId, userPick, botPick);

        StringBuilder sb = new StringBuilder("你出 ").append(emoji.apply(userPick))
                .append("，我出 ").append(emoji.apply(botPick)).append(" —— ");
        // 平局
        if (userPick == botPick) {
            sb.append("平局🤝 不计分。");
            return sb.toString();
        }
        boolean userWin = (userPick + 1) % 3 == botPick;
        if (userWin) {
            double wins = redis.addWin(h, userId, username);
            sb.append("你赢了🎉（胜场 ").append(String.format("%.0f", wins)).append("）");
        } else {
            sb.append("我赢了😎 再来？");
        }
        log.info("[游戏-RPS] user={} 结果={}", userId, userWin ? "win" : "lose");
        return sb.toString();
    }

    private Integer normalizeRps(String s) {
        if (s == null) {
            return null;
        }
        return switch (s.trim().toLowerCase()) {
            case "石头", "rock", "r", "1", "✊" -> 0;
            case "剪刀", "scissors", "s", "2", "✌" -> 1;
            case "布", "paper", "p", "包", "3", "✋" -> 2;
            default -> null;
        };
    }

    // ==================== 掷骰子 ====================

    /** 发送 Telegram 原生骰子动画并解读点数（需要真实调用 API）。 */
    public String dice(String plainToken, long chatId) {
        JsonNode result = telegram.sendDice(plainToken, chatId);
        int value = result.path("dice").path("value").asInt(0);
        log.info("[游戏-骰子] chat={} 点数={}", chatId, value);
        String flavor = switch (value) {
            case 6 -> "六六大顺，运气爆棚！🍀";
            case 5 -> "五福临门，就差一点点！";
            case 4 -> "四平八稳，稳中向好。";
            case 3 -> "三阳开泰，继续加油～";
            case 2 -> "好事成双，但骰子不算😏";
            default -> "一帆风顺……就一点😅";
        };
        return "🎲 你掷出了 " + value + " 点！" + flavor;
    }

    // ==================== 排行榜 / 结束游戏 ====================

    /** /rank：胜场 Top10。 */
    public String rank(String h) {
        List<ZSetOperations.TypedTuple<String>> top = redis.topPlayers(h, 10);
        if (top.isEmpty()) {
            return "暂无排行数据，先赢一局再来吧（玩 /guess 或 /rps 即可上榜）。";
        }
        StringBuilder sb = new StringBuilder("🏆 胜场排行榜 TOP ").append(top.size()).append("\n");
        int i = 1;
        for (ZSetOperations.TypedTuple<String> t : top) {
            long uid = Long.parseLong(String.valueOf(t.getValue()));
            String name = redis.playerName(h, uid);
            String display = (name == null || name.isBlank()) ? "#" + uid : name;
            sb.append("  ").append(switch (i) {
                case 1 -> "🥇";
                case 2 -> "🥈";
                case 3 -> "🥉";
                default -> i + ".";
            }).append(" ").append(display).append(" — ").append(t.getScore() == null ? 0 : t.getScore().intValue()).append(" 胜\n");
            i++;
        }
        return sb.toString().stripTrailing();
    }

    /** /stop：放弃当前游戏会话。 */
    public String stop(String h, long userId) {
        boolean existed = redis.findGame(h, userId).isPresent();
        redis.deleteGame(h, userId);
        return existed ? "已结束本局游戏。" : "你本来就没有进行中的游戏～";
    }
}
