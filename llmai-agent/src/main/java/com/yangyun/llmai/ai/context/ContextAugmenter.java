package com.yangyun.llmai.ai.context;

import com.yangyun.llmai.ai.agent.Agent;

/**
 * 上下文增强扩展点（SPI）：在把 system 消息提交给大模型之前，允许外部模块往人设后面追加一段临时上下文。
 *
 * <p>典型实现是 RAG（{@code llmai-rag} 模块）：按 Agent 的 {@code rag-metadata.knowledge-bases}
 * 去向量库检索，把命中的知识片段拼进 prompt。放在 llmai-agent 里是为了避免 Agent 运行时反向依赖具体检索实现：
 *
 * <pre>
 *   llmai-agent（本接口 + LlmChatClient 调用点）
 *        ↑ 实现
 *   llmai-rag（RagContextAugmenter）
 * </pre>
 *
 * <p><b>约定</b>：
 *
 * <ul>
 *   <li>返回空串 / {@code null} 表示本轮不追加任何内容；
 *   <li>实现方必须自己吞掉异常（检索/向量库不可用不能把整轮对话搞失败），只记日志；
 *   <li>返回值会整段拼进 system 消息，长度由实现方按配置截断，避免把 prompt 撑爆。
 * </ul>
 */
public interface ContextAugmenter {

  /**
   * 生成本轮的上下文片段。
   *
   * @param agent Agent 实例（可读 name / ragMetadata）
   * @param userQuery 用户本轮提问
   * @param sessionId 会话ID（可空）
   * @return 追加到 system 消息末尾的文本；空串表示不追加
   */
  String augment(Agent agent, String userQuery, String sessionId);

  /** 执行顺序，数值小的先执行；默认 100（给 RAG 留出前置位） */
  default int order() {
    return 100;
  }
}
