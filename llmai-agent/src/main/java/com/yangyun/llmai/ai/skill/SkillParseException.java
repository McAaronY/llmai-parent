package com.yangyun.llmai.ai.skill;

/**
 * 技能解析/加载失败（SKILL.md 不符合官方 Agent Skills 协议）。
 *
 * <p>由 {@code SkillBootstrap} 捕获后只记 WARN 并跳过该技能，不阻塞应用启动；
 * 管理接口 {@code /api/admin/skills/**} 会把它转成 400/404 响应。</p>
 */
public class SkillParseException extends RuntimeException {

    public SkillParseException(String message) {
        super(message);
    }

    public SkillParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
