package com.yangyun.app.controller.admin;

import com.yangyun.app.security.SecurityUtils;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.embedding.EmbeddingClient;
import com.yangyun.llmai.rag.service.RagDocumentService;
import com.yangyun.llmai.rag.service.RagKnowledgeBaseService;
import com.yangyun.llmai.rag.vector.QdrantClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 知识库管理后台接口（ADMIN）。
 *
 * <p>能力：知识库增删查改、文档入库（纯文本 / 上传纯文本文件 / 对象存储文件键）、文档分页与删除、Qdrant 连通性检查。
 *
 * <p>所有响应统一 {@link Result} 三段式；入库接口返回 {@link RagDtos.IngestResult}（文档ID + 切片数）。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/rag")
@Tag(name = "AI 知识库管理", description = "Qdrant 向量知识库：知识库管理、文档入库、文档列表与删除、连通性检查（需 ADMIN）")
public class RagAdminController {

  /** 允许直接当文本入库的上传后缀 */
  private static final Set<String> TEXT_EXTENSIONS =
      Set.of("txt", "md", "markdown", "csv", "tsv", "json", "log", "yml", "yaml", "sql", "xml");

  /** 图片后缀 → MIME（用于拼 base64 data URI 喂多模态嵌入模型） */
  private static final Map<String, String> IMAGE_MIME =
      Map.of(
          "png", "image/png",
          "jpg", "image/jpeg",
          "jpeg", "image/jpeg",
          "webp", "image/webp",
          "gif", "image/gif",
          "bmp", "image/bmp");

  /** 上传文件大小上限：10MB（正文另有字符数上限兜底） */
  private static final long MAX_UPLOAD_BYTES = 10L * 1024 * 1024;

  private final RagKnowledgeBaseService knowledgeBaseService;
  private final RagDocumentService documentService;
  private final QdrantClient qdrantClient;
  private final EmbeddingClient embeddingClient;
  private final RagProperties ragProperties;

  // ==================== 知识库 ====================

  @PostMapping("/knowledge-bases")
  @Operation(summary = "新建知识库", description = "code 为业务唯一编码（Agent 的 rag-metadata 写它），创建后不可修改")
  public Result<RagDtos.KnowledgeBaseResponse> create(
      @Valid @RequestBody RagDtos.CreateKnowledgeBaseRequest request) {
    return Resp.ok(knowledgeBaseService.create(request));
  }

  @GetMapping("/knowledge-bases")
  @Operation(summary = "知识库列表", description = "含文档数与向量数；Qdrant 不可用时向量数记 0")
  public Result<List<RagDtos.KnowledgeBaseResponse>> list() {
    return Resp.ok(knowledgeBaseService.list());
  }

  @GetMapping("/knowledge-bases/{code}")
  @Operation(summary = "知识库详情")
  public Result<RagDtos.KnowledgeBaseResponse> detail(@PathVariable String code) {
    return Resp.ok(knowledgeBaseService.detail(code));
  }

  @PutMapping("/knowledge-bases/{code}")
  @Operation(summary = "更新知识库", description = "可改名称/说明/状态（active/disabled），编码与集合名不可改")
  public Result<RagDtos.KnowledgeBaseResponse> update(
      @PathVariable String code, @Valid @RequestBody RagDtos.UpdateKnowledgeBaseRequest request) {
    return Resp.ok(knowledgeBaseService.update(code, request));
  }

  @DeleteMapping("/knowledge-bases/{code}")
  @Operation(summary = "删除知识库", description = "同时删除 Qdrant 集合与全部文档（逻辑删除，保留审计）")
  public Result<Void> delete(@PathVariable String code) {
    knowledgeBaseService.delete(code);
    return Resp.okMsg("ok");
  }

  // ==================== 文档 ====================

  @PostMapping("/knowledge-bases/{code}/documents")
  @Operation(
      summary = "文本入库",
      description = "正文自动切片 + 向量化写入 Qdrant；单文档上限见 llm.rag.chunk.max-doc-chars")
  public Result<RagDtos.IngestResult> ingestText(
      @PathVariable String code, @Valid @RequestBody RagDtos.IngestTextRequest request) {
    RagDtos.IngestResult result =
        documentService.ingestText(
            code, request.title(), request.content(), "text", "", currentUserId());
    return Resp.ok(result);
  }

  @PostMapping("/knowledge-bases/{code}/documents/upload")
  @Operation(
      summary = "上传文档入库",
      description = "支持 .md/.txt/.csv/.json/.yml/.yaml/.xml 等纯文本文件，大小上限 10MB；PDF/Word 请先转文本")
  public Result<RagDtos.IngestResult> upload(
      @PathVariable String code,
      @RequestParam(required = false) String title,
      @RequestPart("file") MultipartFile file)
      throws IOException {
    if (file == null || file.isEmpty()) {
      throw com.yangyun.llmai.common.web.BusinessException.badRequest("上传文件不能为空");
    }
    if (file.getSize() > MAX_UPLOAD_BYTES) {
      throw com.yangyun.llmai.common.web.BusinessException.badRequest("上传文件超过 10MB 上限");
    }
    String fileName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
    String extension = extensionOf(fileName);
    if (!TEXT_EXTENSIONS.contains(extension)) {
      throw com.yangyun.llmai.common.web.BusinessException.badRequest(
          "暂不支持 ."
              + extension
              + " 文件入库，请上传 Markdown/纯文本（"
              + String.join("/", TEXT_EXTENSIONS.stream().sorted().toList())
              + "）");
    }
    String content = new String(file.getBytes(), StandardCharsets.UTF_8);
    String docTitle = (title == null || title.isBlank()) ? fileName : title.trim();
    return Resp.ok(
        documentService.ingestText(code, docTitle, content, "file", fileName, currentUserId()));
  }

  @PostMapping("/knowledge-bases/{code}/documents/from-storage")
  @Operation(summary = "按对象存储键入库", description = "读取 /api/storage 上传的文件（纯文本）并入库")
  public Result<RagDtos.IngestResult> ingestFromStorage(
      @PathVariable String code,
      @RequestParam String fileKey,
      @RequestParam(required = false) String title) {
    return Resp.ok(documentService.ingestFile(code, title, fileKey, currentUserId()));
  }

  @PostMapping("/knowledge-bases/{code}/documents/images")
  @Operation(
      summary = "上传图片入库",
      description = "支持 png/jpeg/webp/gif 等图片，单张按 1 个切片入库；需多模态嵌入模型（如 NVIDIA nemotron/nvclip）")
  public Result<RagDtos.IngestResult> ingestImage(
      @PathVariable String code,
      @RequestParam(required = false) String title,
      @RequestPart("file") MultipartFile file)
      throws IOException {
    if (file == null || file.isEmpty()) {
      throw com.yangyun.llmai.common.web.BusinessException.badRequest("上传图片不能为空");
    }
    if (file.getSize() > MAX_UPLOAD_BYTES) {
      throw com.yangyun.llmai.common.web.BusinessException.badRequest("上传图片超过 10MB 上限");
    }
    String fileName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
    String mime = mimeOf(extensionOf(fileName));
    if (mime == null) {
      throw com.yangyun.llmai.common.web.BusinessException.badRequest(
          "暂不支持 " + extensionOf(fileName) + " 图片，请上传 png/jpeg/webp/gif");
    }
    String docTitle = (title == null || title.isBlank()) ? fileName : title.trim();
    return Resp.ok(
        documentService.ingestImage(
            code, docTitle, mime, file.getBytes(), fileName, currentUserId()));
  }

  @GetMapping("/knowledge-bases/{code}/documents")
  @Operation(summary = "文档分页列表")
  public Result<com.yangyun.llmai.common.web.PageResult<RagDtos.DocumentResponse>> documents(
      @PathVariable String code,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "20") int pageSize) {
    return Resp.ok(documentService.list(code, page, pageSize));
  }

  @DeleteMapping("/documents/{id}")
  @Operation(summary = "删除文档", description = "先删向量再逻辑删记录")
  public Result<Void> deleteDocument(@PathVariable Long id) {
    documentService.delete(id);
    return Resp.okMsg("ok");
  }

  // ==================== 健康检查 ====================

  @GetMapping("/health")
  @Operation(summary = "RAG 连通性检查", description = "探测 Qdrant 是否可达，并返回当前 embedding 实现与维度")
  public Result<RagDtos.HealthResponse> health() {
    boolean enabled = ragProperties.isEnabled();
    boolean reachable = enabled && qdrantClient.healthy();
    int dimension = 0;
    String message = "ok";
    try {
      dimension = embeddingClient.dimension();
    } catch (Exception e) {
      message = "embedding 不可用：" + e.getMessage();
    }
    if (!enabled) {
      message = "RAG 未启用（llm.rag.enabled=false）";
    } else if (!reachable) {
      message = "Qdrant 不可达：" + ragProperties.getQdrant().getBaseUrl();
    }
    return Resp.ok(
        new RagDtos.HealthResponse(
            enabled,
            reachable,
            ragProperties.getQdrant().getBaseUrl(),
            embeddingClient.type(),
            embeddingClient.modelName(),
            dimension,
            enabled ? knowledgeBaseService.listActive().size() : 0,
            message));
  }

  /** 当前登录用户ID（入库审计用）；未登录/非数字一律记 0 */
  private static Long currentUserId() {
    try {
      return Long.valueOf(SecurityUtils.getCurrentUserId());
    } catch (Exception e) {
      return 0L;
    }
  }

  private static String extensionOf(String fileName) {
    int dot = fileName.lastIndexOf('.');
    return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  /** 图片后缀 → MIME；不支持的后缀返回 null */
  private static String mimeOf(String extension) {
    return extension.isBlank() ? null : IMAGE_MIME.get(extension);
  }
}
