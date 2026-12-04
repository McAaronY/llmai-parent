package com.yangyun.llmai.rag.service;

import com.yangyun.llmai.common.db.entity.RagKnowledgeBaseEntity;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.embedding.EmbeddingClient;
import com.yangyun.llmai.rag.vector.QdrantClient;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 检索服务：把用户问题向量化，在指定知识库的 Qdrant 集合里找最相似的切片。
 *
 * <p>职责边界：
 *
 * <ul>
 *   <li>{@link #search} —— 纯检索，返回结构化命中（给接口 / 工具 / 调试用）；
 *   <li>{@link #contextBlock} —— 把命中拼成可以追加到 system 消息的文本（给 Agent 自动注入用）；
 *   <li>{@link #knowledgeBasesOf} —— 从 Agent 的 {@code rag-metadata} 里解析知识库编码。
 * </ul>
 *
 * <p>设计取向：<b>失败不阻断对话</b>。向量库/embedding 不可用时按配置返回空结果（{@code failFast=false}，默认）， 只记一行 WARN；只有显式把
 * {@code llm.rag.retrieval.fail-fast=true} 才抛业务异常。
 */
public class RagRetriever {

  private static final Logger log = LoggerFactory.getLogger(RagRetriever.class);

  /** Agent rag-metadata 里可识别的知识库字段名（兼容多种写法） */
  private static final List<String> KB_KEYS =
      List.of("knowledge-bases", "knowledgeBases", "knowledge_bases", "kb-codes", "kbCodes", "kbs");

  /** rag-metadata 里显式关闭自动注入的开关名 */
  private static final String AUTO_INJECT_KEY = "auto-inject";

  /** YAML 索引键（0/1/2…）按数值升序排，非数字键排在后面并按字面量排，保证解析结果顺序稳定 */
  private static final Comparator<Object> KB_INDEX_ORDER =
      Comparator.comparingInt(RagRetriever::indexOfKey).thenComparing(String::valueOf);

  private final RagKnowledgeBaseService knowledgeBaseService;
  private final QdrantClient qdrantClient;
  private final EmbeddingClient embeddingClient;
  private final RagProperties properties;

  public RagRetriever(
      RagKnowledgeBaseService knowledgeBaseService,
      QdrantClient qdrantClient,
      EmbeddingClient embeddingClient,
      RagProperties properties) {
    this.knowledgeBaseService = knowledgeBaseService;
    this.qdrantClient = qdrantClient;
    this.embeddingClient = embeddingClient;
    this.properties = properties;
  }

  /**
   * 结构化检索。
   *
   * @param knowledgeBases 知识库编码列表；空 = 全部启用的知识库（最多 {@code retrieval.max-knowledge-bases} 个）
   * @param query 用户问题
   * @param topK 返回条数（null 用配置默认值）
   * @param scoreThreshold 相似度下限（null 用配置默认值）
   */
  public List<RagDtos.SearchHit> search(
      List<String> knowledgeBases, String query, Integer topK, Double scoreThreshold) {
    if (!properties.isEnabled() || query == null || query.isBlank()) {
      return List.of();
    }
    List<RagKnowledgeBaseEntity> bases = resolveBases(knowledgeBases);
    if (bases.isEmpty()) {
      return List.of();
    }
    int limit = topK == null || topK <= 0 ? properties.getRetrieval().getTopK() : topK;
    double threshold =
        scoreThreshold == null ? properties.getRetrieval().getScoreThreshold() : scoreThreshold;

    try {
      float[] vector = embeddingClient.embed(query);
      List<RagDtos.SearchHit> hits = new ArrayList<>();
      for (RagKnowledgeBaseEntity kb : bases) {
        try {
          if (!qdrantClient.collectionExists(kb.getCollection())) {
            log.debug("⏭️ 知识库 {} 集合不存在（尚未入库），跳过检索", kb.getCode());
            continue;
          }
          for (QdrantClient.ScoredPoint point :
              qdrantClient.search(kb.getCollection(), vector, limit, threshold)) {
            hits.add(toHit(kb, point));
          }
        } catch (Exception e) {
          if (properties.getRetrieval().isFailFast()) {
            throw e;
          }
          log.warn("⚠️ 知识库 {} 检索失败，已跳过: {}", kb.getCode(), e.toString());
        }
      }
      hits.sort(Comparator.comparingDouble(RagDtos.SearchHit::score).reversed());
      if (hits.size() > limit) {
        return List.copyOf(hits.subList(0, limit));
      }
      log.info(
          "🔍 RAG 检索: query={} 知识库={} topK={} 命中={}",
          shorten(query, 60),
          bases.stream().map(RagKnowledgeBaseEntity::getCode).toList(),
          limit,
          hits.size());
      return hits;
    } catch (BusinessException e) {
      if (properties.getRetrieval().isFailFast()) {
        throw e;
      }
      log.warn("⚠️ RAG 检索失败（不影响对话）: {}", e.getMessage());
      return List.of();
    } catch (Exception e) {
      if (properties.getRetrieval().isFailFast()) {
        throw BusinessException.serverError("RAG 检索失败：" + e.getMessage());
      }
      log.warn("⚠️ RAG 检索异常（不影响对话）: {}", e.toString());
      return List.of();
    }
  }

  /**
   * 把检索结果拼成可追加到 system 消息的文本块。
   *
   * @return 没有命中返回空串
   */
  public String contextBlock(List<String> knowledgeBases, String query) {
    if (!properties.isEnabled() || !properties.isAutoInject()) {
      return "";
    }
    List<RagDtos.SearchHit> hits = search(knowledgeBases, query, null, null);
    if (hits.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    sb.append("【知识库资料 · 向量检索结果】\n");
    sb.append("下面是从企业知识库检索到的资料片段，请优先依据它们回答；");
    sb.append("资料没有覆盖的内容要明确说「知识库里没有」，不要编造；引用时标注出处（知识库/文档标题）。\n");
    int index = 1;
    int budget = Math.max(200, properties.getMaxInjectChars());
    for (RagDtos.SearchHit hit : hits) {
      String header =
          "%d. [%s｜%s] 相似度 %.3f\n".formatted(index, hit.knowledgeBase(), hit.title(), hit.score());
      String body = hit.content() == null ? "" : hit.content().trim();
      int remain = budget - sb.length() - header.length();
      if (remain <= 80) {
        sb.append("（其余检索片段已按长度上限省略）\n");
        break;
      }
      sb.append(header).append(truncate(body, remain)).append("\n\n");
      index++;
    }
    String block = sb.toString().trim();
    log.info("📎 RAG 上下文注入: 片段={} 字符={}", hits.size(), block.length());
    return block;
  }

  /** 从 Agent 的 rag-metadata 里解析知识库编码（无则空列表 = 该 Agent 不启用 RAG） */
  public static List<String> knowledgeBasesOf(Map<String, Object> ragMetadata) {
    if (ragMetadata == null || ragMetadata.isEmpty()) {
      return List.of();
    }
    Set<String> codes = new LinkedHashSet<>();
    for (String key : KB_KEYS) {
      Object value = ragMetadata.get(key);
      if (value == null) {
        continue;
      }
      if (value instanceof Collection<?> collection) {
        collection.stream()
            .map(String::valueOf)
            .map(s -> s.trim().toLowerCase(Locale.ROOT))
            .filter(s -> !s.isBlank())
            .forEach(codes::add);
      } else if (value instanceof Map<?, ?> map) {
        // YAML 的 list 绑定到 Map<String,Object> 字段时会变成 {0=xxx, 1=yyy}（Spring 的索引键形式），
        // 这里必须按 value 取，否则 knowledge-bases 永远解析不出来。
        // 同时必须按索引键排序：HashMap 迭代顺序不确定，不排序会让知识库顺序随机（检索注入顺序随之漂移）。
        map.entrySet().stream()
            .sorted(Map.Entry.comparingByKey(KB_INDEX_ORDER))
            .map(Map.Entry::getValue)
            .filter(java.util.Objects::nonNull)
            .map(String::valueOf)
            .map(s -> s.trim().toLowerCase(Locale.ROOT))
            .filter(s -> !s.isBlank())
            .forEach(codes::add);
      } else {
        for (String part : String.valueOf(value).split("[,，;；\\s]+")) {
          String code = part.trim().toLowerCase(Locale.ROOT);
          if (!code.isBlank()) {
            codes.add(code);
          }
        }
      }
    }
    return List.copyOf(codes);
  }

  /** 把 YAML 索引键转成整数用于排序；非数字键统一排到最后 */
  private static int indexOfKey(Object key) {
    try {
      return Integer.parseInt(String.valueOf(key).trim());
    } catch (NumberFormatException ignored) {
      return Integer.MAX_VALUE;
    }
  }

  /** rag-metadata 是否显式关闭了自动注入 */
  public static boolean autoInjectDisabled(Map<String, Object> ragMetadata) {
    if (ragMetadata == null) {
      return false;
    }
    Object value = ragMetadata.get(AUTO_INJECT_KEY);
    if (value == null) {
      value = ragMetadata.get("autoInject");
    }
    return value != null && "false".equalsIgnoreCase(String.valueOf(value).trim());
  }

  /** 当前可检索的知识库编码（工具描述/提示词里用） */
  public List<String> availableKnowledgeBaseCodes() {
    return knowledgeBaseService.listActive().stream().map(RagKnowledgeBaseEntity::getCode).toList();
  }

  /** 编码 → 知识库（空列表 = 全部启用，超出上限截断） */
  private List<RagKnowledgeBaseEntity> resolveBases(List<String> knowledgeBases) {
    int max = Math.max(1, properties.getRetrieval().getMaxKnowledgeBases());
    if (knowledgeBases == null || knowledgeBases.isEmpty()) {
      List<RagKnowledgeBaseEntity> all = knowledgeBaseService.listActive();
      return all.size() > max ? all.subList(0, max) : all;
    }
    List<RagKnowledgeBaseEntity> bases = new ArrayList<>();
    for (String code : knowledgeBases) {
      if (bases.size() >= max) {
        break;
      }
      RagKnowledgeBaseEntity kb = knowledgeBaseService.findByCode(code);
      if (kb == null) {
        log.debug("⏭️ 知识库不存在，跳过: {}", code);
        continue;
      }
      if (!"active".equals(kb.getStatus())) {
        log.debug("⏭️ 知识库已禁用，跳过: {}", code);
        continue;
      }
      bases.add(kb);
    }
    return bases;
  }

  private RagDtos.SearchHit toHit(RagKnowledgeBaseEntity kb, QdrantClient.ScoredPoint point) {
    Map<String, Object> payload = point.payload();
    return new RagDtos.SearchHit(
        point.id(),
        kb.getCode(),
        asLong(payload.get("doc_id")),
        asString(payload.get("title")),
        asInt(payload.get("chunk_index")),
        point.score(),
        asString(payload.get("content")));
  }

  private static Long asLong(Object value) {
    if (value instanceof Number number) {
      return number.longValue();
    }
    try {
      return value == null ? null : Long.valueOf(String.valueOf(value));
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static Integer asInt(Object value) {
    if (value instanceof Number number) {
      return number.intValue();
    }
    try {
      return value == null ? null : Integer.valueOf(String.valueOf(value));
    } catch (NumberFormatException e) {
      return null;
    }
  }

  private static String asString(Object value) {
    return value == null ? "" : String.valueOf(value);
  }

  private static String truncate(String text, int max) {
    if (text == null) {
      return "";
    }
    return text.length() <= max ? text : text.substring(0, Math.max(0, max)) + "…";
  }

  private static String shorten(String text, int max) {
    if (text == null) {
      return "";
    }
    String oneLine = text.replace('\r', ' ').replace('\n', ' ').trim();
    return oneLine.length() <= max ? oneLine : oneLine.substring(0, max) + "…";
  }
}
