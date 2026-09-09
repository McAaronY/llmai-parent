package com.yangyun.llmai.bot.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Token 相关工具：哈希（Redis key 脱敏）与尾号展示。
 *
 * <p>安全约定：明文 botToken 不允许直接写入 Redis / 日志，
 * Redis key 一律使用 SHA-256 哈希，日志只输出尾号 6 位。</p>
 */
public final class Tokens {

    private Tokens() {
    }

    /** SHA-256 hex（小写）。入参为 null/空时返回空串。 */
    public static String sha256(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            // JVM 必带 SHA-256，理论上不会走到这里
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 尾号掩码展示：只保留最后 6 位，前面以 *** 代替。 */
    public static String mask(String secret) {
        if (secret == null || secret.isBlank()) {
            return "(empty)";
        }
        int keep = Math.min(6, secret.length());
        return "***" + secret.substring(secret.length() - keep);
    }

    /** 文本截断（日志用），超长追加 …。 */
    public static String tail(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }
}
