package com.yangyun.llmai.rag.agent;

import com.yangyun.llmai.annotation.AgentTool;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.service.RagRetriever;
import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 知识库检索工具（functionCall）：让大模型自己决定「什么时候去查企业知识库」。
 *
 * <p>与 {@link RagContextAugmenter} 的分工：
 *
 * <ul>
 *   <li>自动注入是「每轮都先搜一次」，适合明确绑定了知识库的专业 Agent（金融、制度问答）；
 *   <li>本工具是「模型按需调用」，适合问题不一定会用到内部资料的通用 Agent，省 token。
 * </ul>
 *
 * <p>回喂给模型的文案约定：
 *
 * <ul>
 *   <li>命中：{@code 【知识库检索结果】} + 逐条「出处 + 相似度 + 正文」；
 *   <li>无命中：{@code 【知识库无结果】} + 下一步指令（换关键词 / 直接基于通用知识回答并说明）；
 *   <li>失败：{@code 【知识库检索失败】}（该前缀已登记进 {@code llm.tool-cache.exclude-result-prefixes}， 不会被缓存成 5
 *       分钟的「失败结论」）。
 * </ul>
 */
public class RagTools {

  private static final Logger log = LoggerFactory.getLogger(RagTools.class);

  private final RagRetriever retriever;
  private final RagProperties properties;

  public RagTools(RagRetriever retriever, RagProperties properties) {
    this.retriever = retriever;
    this.properties = properties;
  }

  @AgentTool(
      name = RagAgentToolBinder.TOOL_NAME,
      description =
          "从企业知识库（向量库）检索资料。当问题涉及公司制度、产品文档、金融术语、行业资料等内部/专业知识时，"
              + "先用它检索到原文再回答；用户明确说「查一下知识库/文档」时必须调用。"
              + "返回结果带出处与相似度，回答时优先依据检索内容并标注出处，检索不到就直说没有，不要编造。",
      schema =
          """
          {
            "type": "object",
            "properties": {
              "query": {
                "type": "string",
                "description": "检索关键词或一句完整问题（用用户的原词效果最好）"
              },
              "knowledgeBase": {
                "type": "string",
                "description": "知识库编码，多个用英文逗号分隔；留空表示检索全部已启用知识库"
              }
            },
            "required": ["query"]
          }
          """,
      sync = true,
      cacheable = true)
  public String knowledgeSearch(String query, String knowledgeBase) {
    if (!properties.isEnabled()) {
      return "【知识库检索失败】RAG 功能未启用（llm.rag.enabled=false）。请直接基于通用知识回答，并说明没有检索到内部资料。";
    }
    if (query == null || query.isBlank()) {
      return "【知识库检索失败】缺少检索关键词。请把用户的问题浓缩成一句检索词后重新调用。";
    }
    List<String> codes =
        knowledgeBase == null || knowledgeBase.isBlank()
            ? List.of()
            : Arrays.stream(knowledgeBase.split("[,，;；\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();
    try {
      List<RagDtos.SearchHit> hits = retriever.search(codes, query, null, null);
      if (hits.isEmpty()) {
        return "【知识库无结果】知识库里没有搜到与该问题相关的资料（关键词："
            + query
            + "）。下一步：换一个更短/更通用的关键词再试一次；仍无结果就直接基于通用知识回答，并明确告诉用户「知识库里没有这部分内容」。";
      }
      StringBuilder sb =
          new StringBuilder("【知识库检索结果】共 ").append(hits.size()).append(" 条，按相似度排序：\n");
      int index = 1;
      for (RagDtos.SearchHit hit : hits) {
        sb.append("\n")
            .append(index++)
            .append(". [")
            .append(hit.knowledgeBase())
            .append("｜")
            .append(hit.title())
            .append("] 相似度 ")
            .append(String.format("%.3f", hit.score()))
            .append("\n")
            .append(hit.content() == null ? "" : hit.content().trim())
            .append("\n");
      }
      sb.append("\n请只依据以上资料回答，并标注出处；资料没覆盖的部分要说明「知识库里没有」。");
      return sb.toString();
    } catch (Exception e) {
      log.warn("⚠️ knowledgeSearch 执行失败: query={} kb={} err={}", query, codes, e.toString());
      return "【知识库检索失败】"
          + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage())
          + "。下一步：可以换关键词再试一次，或直接基于通用知识回答并说明当前查不到内部资料。";
    }
  }
}
