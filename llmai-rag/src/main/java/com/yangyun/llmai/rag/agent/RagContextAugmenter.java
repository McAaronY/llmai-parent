package com.yangyun.llmai.rag.agent;

import com.yangyun.llmai.ai.agent.Agent;
import com.yangyun.llmai.ai.context.ContextAugmenter;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.service.RagRetriever;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RAG 上下文增强器：把知识库检索结果自动拼进 Agent 的 system 消息（对接 Agent 的入口之一）。
 *
 * <p>触发条件（全部满足才检索）：
 *
 * <ol>
 *   <li>{@code llm.rag.enabled=true} 且 {@code llm.rag.auto-inject=true}；
 *   <li>Agent 的 {@code rag-metadata} 里声明了 {@code knowledge-bases}（未声明 = 该 Agent 不用 RAG）；
 *   <li>rag-metadata 里没有显式写 {@code auto-inject: false}。
 * </ol>
 *
 * <p>检不到内容就返回空串，不往 prompt 里塞「没有资料」这类噪声。
 */
public class RagContextAugmenter implements ContextAugmenter {

  private static final Logger log = LoggerFactory.getLogger(RagContextAugmenter.class);

  private final RagRetriever retriever;
  private final RagProperties properties;

  public RagContextAugmenter(RagRetriever retriever, RagProperties properties) {
    this.retriever = retriever;
    this.properties = properties;
  }

  @Override
  public String augment(Agent agent, String userQuery, String sessionId) {
    if (!properties.isEnabled() || !properties.isAutoInject()) {
      return "";
    }
    List<String> knowledgeBases = RagRetriever.knowledgeBasesOf(agent.getRagMetadata());
    if (knowledgeBases.isEmpty() || RagRetriever.autoInjectDisabled(agent.getRagMetadata())) {
      return "";
    }
    try {
      String block = retriever.contextBlock(knowledgeBases, userQuery);
      if (!block.isBlank()) {
        log.info(
            "📎 Agent[{}] 注入 RAG 上下文: 知识库={} 字符={}",
            agent.getName(),
            knowledgeBases,
            block.length());
      }
      return block;
    } catch (Exception e) {
      // 检索失败绝不影响对话：只记日志
      log.warn("⚠️ Agent[{}] RAG 检索失败（不影响本轮对话）: {}", agent.getName(), e.toString());
      return "";
    }
  }

  @Override
  public int order() {
    return 100;
  }
}
