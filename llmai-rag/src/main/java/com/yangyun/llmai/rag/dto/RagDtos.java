package com.yangyun.llmai.rag.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Date;
import java.util.List;

/**
 * RAG 知识库相关请求/响应载荷。
 *
 * <p>字段校验全部在入口完成（{@code @Valid}）：编码必须是小写字母/数字/中划线， 正文与标题都有长度上限，检索 topK 有上限，防止一次请求把向量库/额度打爆。
 */
public final class RagDtos {

  private RagDtos() {}

  /** 知识库编码规则：小写字母/数字/中划线，2~64 位（Agent 的 rag-metadata 里写的就是它） */
  public static final String CODE_PATTERN = "^[a-z0-9][a-z0-9-]{1,63}$";

  /** 新建知识库 */
  public record CreateKnowledgeBaseRequest(
      @NotBlank(message = "知识库编码不能为空")
          @Pattern(regexp = CODE_PATTERN, message = "知识库编码只能是小写字母/数字/中划线，2~64 位")
          String code,
      @NotBlank(message = "知识库名称不能为空") @Size(max = 128, message = "知识库名称最长 128 字") String name,
      @Size(max = 500, message = "知识库说明最长 500 字") String description) {}

  /** 更新知识库（编码与集合名不可改） */
  public record UpdateKnowledgeBaseRequest(
      @Size(max = 128, message = "知识库名称最长 128 字") String name,
      @Size(max = 500, message = "知识库说明最长 500 字") String description,
      @Pattern(regexp = "^(active|disabled)$", message = "状态只能是 active 或 disabled")
          String status) {}

  /** 知识库响应 */
  public record KnowledgeBaseResponse(
      Long id,
      String code,
      String name,
      String description,
      String collection,
      String embeddingModel,
      Integer vectorSize,
      String status,
      long documentCount,
      long vectorCount,
      Date createdAt,
      Date updatedAt) {}

  /** 可检索知识库下拉项（前端下拉框用，只暴露必要字段） */
  public record KnowledgeBaseOption(Long id, String code, String name, String description) {}

  /** 纯文本入库 */
  public record IngestTextRequest(
      @NotBlank(message = "文档标题不能为空") @Size(max = 255, message = "文档标题最长 255 字") String title,
      @NotBlank(message = "文档正文不能为空") String content) {}

  /** 文档响应 */
  public record DocumentResponse(
      Long id,
      String kbCode,
      String title,
      String sourceType,
      String sourceKey,
      Integer chunkCount,
      Integer charCount,
      String status,
      Long createdBy,
      Date createdAt) {}

  /** 入库结果 */
  public record IngestResult(Long documentId, String kbCode, int chunkCount, int charCount) {}

  /** 检索请求（前台/其它业务模块用） */
  public record SearchRequest(
      @NotBlank(message = "检索关键词不能为空") @Size(max = 2000, message = "检索关键词最长 2000 字") String query,
      @Size(max = 5, message = "一次最多查 5 个知识库") List<String> knowledgeBases,
      @Min(value = 1, message = "topK 最小 1") @Max(value = 20, message = "topK 最大 20") Integer topK,
      @Min(value = 0, message = "相似度阈值不能为负") @Max(value = 1, message = "相似度阈值不能大于 1")
          Double scoreThreshold) {}

  /** 一条检索命中 */
  public record SearchHit(
      String id,
      String knowledgeBase,
      Long documentId,
      String title,
      Integer chunkIndex,
      double score,
      String content) {}

  /** 检索响应 */
  public record SearchResponse(
      String query, List<String> knowledgeBases, int total, long elapsedMs, List<SearchHit> hits) {}

  /** 健康检查响应 */
  public record HealthResponse(
      boolean enabled,
      boolean qdrantReachable,
      String qdrantBaseUrl,
      String embeddingType,
      String embeddingModel,
      int embeddingDimension,
      int knowledgeBases,
      String message) {}
}
