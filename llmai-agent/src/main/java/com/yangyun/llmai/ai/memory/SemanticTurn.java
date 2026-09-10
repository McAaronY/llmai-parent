package com.yangyun.llmai.ai.memory;

/**
 * 语义记忆里「一轮问答」的提炼要点 —— 用户问了什么 + 助手答了什么。
 *
 * <p>一个会话有几次问答，语义记忆里就有几条 {@code SemanticTurn}
 * （见 {@link SemanticMemory#getTurns()}）。它是「整场对话都被总结下来」的载体，
 * 提交给大模型时会被渲染成一条 assistant 消息（见
 * {@link SemanticMemoryCodec#renderHistoryMessage}）。</p>
 *
 * @param round     第几轮提问（与 {@link SemanticMemory#getRound()} 对应，同一轮只保留一条）
 * @param user      用户语义：这一轮用户想达到的目的（提炼后的话，不是原话）
 * @param assistant 助手语义：这一轮大模型回复的要点
 * @param status    这一轮结束时任务的状态标签（开始/处理中/异常/已完成/未完成）
 */
public record SemanticTurn(int round, String user, String assistant, String status) {

    /** 内容是否为空（空轮次不进累计列表） */
    public boolean isEmpty() {
        return (user == null || user.isBlank()) && (assistant == null || assistant.isBlank());
    }

    /** 是不是同一轮 */
    public boolean sameRound(int otherRound) {
        return round == otherRound;
    }

    /** 渲染成一行「用户问 / 助手答」文本 */
    public String render() {
        StringBuilder sb = new StringBuilder();
        sb.append(round).append(". 用户：").append(user == null ? "" : user.trim());
        sb.append("\n   助手：").append(assistant == null ? "" : assistant.trim());
        if (status != null && !status.isBlank()) {
            sb.append("（状态：").append(status.trim()).append("）");
        }
        return sb.toString();
    }
}
