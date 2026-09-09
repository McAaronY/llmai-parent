package com.yangyun.llmai.bot.game;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 游戏会话状态（JSON 序列化后存 Redis，TTL 15 分钟）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GameSession {

    /** 游戏类型，当前仅 guess（猜数字） */
    private String type;

    /** 猜数字目标值 */
    private int target;

    /** 已尝试次数 */
    private int attempts;

    /** 开始时间戳 ms */
    private long startedAt;

    /** 开局用户名 */
    private String username;

    public static GameSession newGuess(int target, String username) {
        return new GameSession("guess", target, 0, System.currentTimeMillis(), username);
    }
}
