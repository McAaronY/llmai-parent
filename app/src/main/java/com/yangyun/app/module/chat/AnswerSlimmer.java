package com.yangyun.app.module.chat;

import com.yangyun.llmai.ai.dto.LlmResult;
import com.yangyun.llmai.ai.runtime.AiConversationService;
import java.util.List;

/**
 * 对外回答瘦身：去掉每轮 LLM 的完整消息列表。
 *
 * <p>为什么要裁：{@code calls[].result.finalMessages} 里存着发给模型的完整 system prompt （包含全部 Agent
 * 清单、工具定义、语义记忆协议），单轮就能到几十 KB。它只给服务内部排查用， 回给前端既白耗带宽，又把内部提示词泄露了出去。
 *
 * <p>流式接口（SSE 的 answer 事件）与异步任务接口（查询结果）都要过这一道， 所以抽成独立类而不是各写一遍。落库仍存完整对象，不受影响。
 */
public final class AnswerSlimmer {

  private AnswerSlimmer() {}

  /**
   * 裁掉 finalMessages。
   *
   * @param answer 完整回答；可为 null
   * @return 瘦身后的副本；answer 为 null 或本来就没有 calls 时原样返回
   */
  public static AiConversationService.ConversationAnswer slim(
      AiConversationService.ConversationAnswer answer) {
    if (answer == null || answer.calls() == null || answer.calls().isEmpty()) {
      return answer;
    }
    List<AiConversationService.LlmCall> slimmer =
        answer.calls().stream().map(AnswerSlimmer::slimCall).toList();
    return new AiConversationService.ConversationAnswer(
        answer.subAgent(),
        answer.answer(),
        answer.model(),
        answer.usage(),
        slimmer,
        answer.pendingToolCalls(),
        answer.sessionId(),
        answer.memorySessionId(),
        answer.realModel());
  }

  /** 单次调用瘦身：保留文本、模型名、用量，只丢 finalMessages */
  private static AiConversationService.LlmCall slimCall(AiConversationService.LlmCall call) {
    LlmResult result = call.result();
    if (result == null) {
      return new AiConversationService.LlmCall(call.targetAgent(), null);
    }
    return new AiConversationService.LlmCall(
        call.targetAgent(),
        new LlmResult(
            result.text(),
            result.model(),
            result.usage(),
            result.pendingToolCalls(),
            result.pauseState(),
            result.sessionId(),
            // 关键：完整提示词不出服务端
            null));
  }
}
