package com.yangyun.llmai.ai.skill;

/**
 * 读取技能文件失败（文件不存在、越权路径、后缀不在白名单等）。
 */
public class SkillReadException extends RuntimeException {

    public SkillReadException(String message) {
        super(message);
    }
}
