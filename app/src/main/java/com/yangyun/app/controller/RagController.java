package com.yangyun.app.controller;

import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.service.RagKnowledgeBaseService;
import com.yangyun.llmai.rag.service.RagRetriever;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 知识库检索接口（已登录用户可用）。
 *
 * <p>面向业务/前端：按关键词在指定知识库做向量检索，返回带出处与相似度的片段。 知识库的增删改与文档入库在后台接口 {@code /api/admin/rag/**}。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/rag")
@Tag(name = "AI 知识库检索", description = "向量检索（Qdrant）：按关键词查知识库片段，返回出处与相似度")
public class RagController {

  private final RagRetriever ragRetriever;
  private final RagKnowledgeBaseService knowledgeBaseService;

  /** 向量检索 */
  @PostMapping("/search")
  @Operation(summary = "知识库检索", description = "knowledgeBases 为空表示检索全部已启用知识库；topK 默认取服务端配置，最大 20")
  public Result<RagDtos.SearchResponse> search(@Valid @RequestBody RagDtos.SearchRequest request) {
    long started = System.currentTimeMillis();
    List<RagDtos.SearchHit> hits =
        ragRetriever.search(
            request.knowledgeBases(), request.query(), request.topK(), request.scoreThreshold());
    List<String> used =
        request.knowledgeBases() == null || request.knowledgeBases().isEmpty()
            ? knowledgeBaseService.listActive().stream().map(kb -> kb.getCode()).toList()
            : request.knowledgeBases();
    return Resp.ok(
        new RagDtos.SearchResponse(
            request.query(), used, hits.size(), System.currentTimeMillis() - started, hits));
  }

  /** 可检索的知识库清单（前端下拉框用） */
  @GetMapping("/knowledge-bases")
  @Operation(summary = "可检索知识库清单", description = "只返回 active 状态的知识库编码与名称")
  public Result<List<Map<String, Object>>> knowledgeBases() {
    return Resp.ok(
        knowledgeBaseService.listActive().stream()
            .map(
                kb ->
                    Map.<String, Object>of(
                        "code", kb.getCode(),
                        "name", kb.getName(),
                        "description", kb.getDescription() == null ? "" : kb.getDescription()))
            .toList());
  }
}
