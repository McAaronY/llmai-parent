package com.yangyun.llmai.ai.memory;

/**
 * 语义记忆是谁写进来的（方便排查"这条记忆是模型当轮给的，还是异步补写的"）。
 */
public enum SemanticMemorySource {

    /** 系统兜底创建：用户第一次提问时写入的「开始」状态 */
    SYSTEM("系统创建"),
    /** 大模型在本轮回复里按协议回带的语义记忆（需求3） */
    MODEL_IN_REPLY("模型当轮回带"),
    /** 大模型当轮没总结，异步再发一次请求整理出来的语义记忆（需求4） */
    MODEL_ASYNC("模型异步补写");

    private final String label;

    SemanticMemorySource(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
