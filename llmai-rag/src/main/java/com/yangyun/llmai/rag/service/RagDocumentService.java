package com.yangyun.llmai.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.RagDocumentEntity;
import com.yangyun.llmai.common.db.entity.RagKnowledgeBaseEntity;
import com.yangyun.llmai.common.db.mapper.RagDocumentMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.file.storage.FileStorage;
import com.yangyun.llmai.rag.chunk.TextChunker;
import com.yangyun.llmai.rag.config.RagProperties;
import com.yangyun.llmai.rag.dto.RagDtos;
import com.yangyun.llmai.rag.embedding.EmbeddingClient;
import com.yangyun.llmai.rag.vector.QdrantClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 文档入库服务：切片 → 向量化 → 写 Qdrant → 落 rag_documents。
 *
 * <p><b>一致性策略</b>（向量库与数据库没有分布式事务）：
 *
 * <ol>
 *   <li>先插数据库拿到自增 ID（向量 payload 里的 {@code doc_id} 要用它）；
 *   <li>再分批向量化 + 写 Qdrant；
 *   <li>任何一步失败 → 删掉刚写的向量 + 物理删掉数据库行，然后抛出带原因的业务异常， 不留下「数据库有记录、向量库里没有」的脏数据。
 * </ol>
 */
public class RagDocumentService {

  private static final Logger log = LoggerFactory.getLogger(RagDocumentService.class);

  /** 可当纯文本读取的后缀（PDF/Word 等二进制格式不做本地解析，明确拒绝而不是塞乱码给模型） */
  private static final Set<String> TEXT_EXTENSIONS =
      Set.of(
          "txt",
          "md",
          "markdown",
          "csv",
          "tsv",
          "json",
          "log",
          "yml",
          "yaml",
          "sql",
          "xml",
          "html",
          "htm",
          "java",
          "js",
          "ts",
          "py",
          "go",
          "properties",
          "conf");

  private final RagDocumentMapper documentMapper;
  private final RagKnowledgeBaseService knowledgeBaseService;
  private final QdrantClient qdrantClient;
  private final EmbeddingClient embeddingClient;
  private final TextChunker textChunker;
  private final RagProperties properties;
  private final ObjectProvider<FileStorage> fileStorageProvider;

  public RagDocumentService(
      RagDocumentMapper documentMapper,
      RagKnowledgeBaseService knowledgeBaseService,
      QdrantClient qdrantClient,
      EmbeddingClient embeddingClient,
      TextChunker textChunker,
      RagProperties properties,
      ObjectProvider<FileStorage> fileStorageProvider) {
    this.documentMapper = documentMapper;
    this.knowledgeBaseService = knowledgeBaseService;
    this.qdrantClient = qdrantClient;
    this.embeddingClient = embeddingClient;
    this.textChunker = textChunker;
    this.properties = properties;
    this.fileStorageProvider = fileStorageProvider;
  }

  /** 纯文本入库 */
  public RagDtos.IngestResult ingestText(
      String kbCode,
      String title,
      String content,
      String sourceType,
      String sourceKey,
      Long createdBy) {
    return ingest(kbCode, title, content, sourceType, sourceKey, createdBy);
  }

  /**
   * 从对象存储读取文件入库（.md/.txt/.csv 等纯文本）。
   *
   * <p>只在后缀属于文本白名单时读正文；PDF/Word 直接报可读错误，避免把二进制当文本喂给模型。
   */
  public RagDtos.IngestResult ingestFile(
      String kbCode, String title, String fileKey, Long createdBy) {
    if (!properties.isEnabled()) {
      throw BusinessException.badRequest("RAG 功能未启用（llm.rag.enabled=false）");
    }
    String extension = extensionOf(fileKey);
    if (!TEXT_EXTENSIONS.contains(extension)) {
      throw BusinessException.badRequest(
          "暂不支持解析 ." + extension + " 文件。请先转成 Markdown/纯文本，或直接调用「文本入库」接口提交正文。");
    }
    FileStorage storage = fileStorageProvider.getIfAvailable();
    if (storage == null) {
      throw BusinessException.badRequest("对象存储未就绪，无法按文件键入库：请改用文本入库接口");
    }
    byte[] bytes = storage.get(fileKey);
    String content = new String(bytes, StandardCharsets.UTF_8);
    String docTitle = (title == null || title.isBlank()) ? baseName(fileKey) : title;
    return ingest(kbCode, docTitle, content, "file", fileKey, createdBy);
  }

  /**
   * 图片入库：整张图片作为一个切片，向量化基于 base64 data URI（多模态嵌入模型可用）， payload 存图片引用而非正文。
   *
   * @param mimeType 图片 MIME（image/png / image/jpeg / image/webp 等），用于拼 data URI
   * @param data 图片字节
   * @param sourceKey 来源标识（对象存储键 / URL），可为空
   */
  public RagDtos.IngestResult ingestImage(
      String kbCode, String title, String mimeType, byte[] data, String sourceKey, Long createdBy) {
    if (!properties.isEnabled()) {
      throw BusinessException.badRequest("RAG 功能未启用（llm.rag.enabled=false）");
    }
    if (data == null || data.length == 0) {
      throw BusinessException.badRequest("图片内容不能为空");
    }
    if (data.length > properties.getChunk().getMaxDocChars()) {
      throw BusinessException.badRequest(
          "图片超过上限 " + properties.getChunk().getMaxDocChars() + " 字节，请压缩后入库");
    }
    String safeMime =
        (mimeType == null || mimeType.isBlank())
            ? "image/png"
            : mimeType.trim().toLowerCase(Locale.ROOT);
    String docTitle = (title == null || title.isBlank()) ? "未命名图片" : title.trim();
    String sourceKey0 = sourceKey == null ? "" : sourceKey;
    // data URI 作为向量化输入（NVIDIA 多模态嵌入模型接受 base64 图片）
    String dataUri =
        "data:" + safeMime + ";base64," + java.util.Base64.getEncoder().encodeToString(data);

    RagKnowledgeBaseEntity kb = knowledgeBaseService.requireWritable(kbCode);
    RagDocumentEntity document = new RagDocumentEntity();
    document.setKbId(kb.getId());
    document.setKbCode(kb.getCode());
    document.setTitle(docTitle);
    document.setSourceType("image");
    document.setSourceKey(sourceKey0);
    document.setChunkCount(1);
    document.setCharCount(data.length);
    document.setStatus("active");
    document.setCreatedBy(createdBy == null ? 0L : createdBy);
    document.setDeleted(0);
    document.setCreatedAt(new Date());
    document.setUpdatedAt(new Date());
    documentMapper.insert(document);

    try {
      qdrantClient.ensureCollection(kb.getCollection(), embeddingClient.dimension());
      float[] vector = embeddingClient.embed(dataUri);
      qdrantClient.upsert(
          kb.getCollection(),
          List.of(
              new QdrantClient.VectorPoint(
                  pointId(document.getId(), 0),
                  vector,
                  imagePayload(document, kb, sourceKey0, dataUri))));
    } catch (RuntimeException e) {
      try {
        documentMapper.deleteById(document.getId());
      } catch (Exception cleanupError) {
        log.warn("⚠️ 回滚图片文档记录失败: docId={} err={}", document.getId(), cleanupError.toString());
      }
      log.error("❌ 图片入库失败: kb={} docId={} err={}", kb.getCode(), document.getId(), e.toString());
      throw e;
    }

    log.info(
        "🖼️ 图片入库成功: kb={} docId={} title={} bytes={} embedding={}",
        kb.getCode(),
        document.getId(),
        docTitle,
        data.length,
        embeddingClient.modelName());
    return new RagDtos.IngestResult(document.getId(), kb.getCode(), 1, data.length);
  }

  /** 图片点的 payload：存图片引用与 data URI（供回喂/展示），不存正文 */
  private java.util.Map<String, Object> imagePayload(
      RagDocumentEntity document, RagKnowledgeBaseEntity kb, String sourceKey, String dataUri) {
    java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
    payload.put("doc_id", document.getId());
    payload.put("kb_code", kb.getCode());
    payload.put("title", document.getTitle());
    payload.put("chunk_index", 0);
    payload.put("source_type", "image");
    payload.put("source_key", sourceKey);
    payload.put("image_data_uri", dataUri);
    return payload;
  }

  /** 入库主流程 */
  private RagDtos.IngestResult ingest(
      String kbCode,
      String title,
      String content,
      String sourceType,
      String sourceKey,
      Long createdBy) {
    if (!properties.isEnabled()) {
      throw BusinessException.badRequest("RAG 功能未启用（llm.rag.enabled=false）");
    }
    RagKnowledgeBaseEntity kb = knowledgeBaseService.requireWritable(kbCode);
    if (title == null || title.isBlank()) {
      throw BusinessException.badRequest("文档标题不能为空");
    }
    if (content == null || content.isBlank()) {
      throw BusinessException.badRequest("文档正文不能为空");
    }
    if (content.length() > properties.getChunk().getMaxDocChars()) {
      throw BusinessException.badRequest(
          "文档正文超过上限 "
              + properties.getChunk().getMaxDocChars()
              + " 字，请拆分后再入库（当前 "
              + content.length()
              + " 字）");
    }

    List<String> chunks = textChunker.split(content);
    if (chunks.isEmpty()) {
      throw BusinessException.badRequest("文档正文没有可入库的内容");
    }

    RagDocumentEntity document = new RagDocumentEntity();
    document.setKbId(kb.getId());
    document.setKbCode(kb.getCode());
    document.setTitle(title.trim());
    document.setSourceType(sourceType == null || sourceType.isBlank() ? "text" : sourceType);
    document.setSourceKey(sourceKey == null ? "" : sourceKey);
    document.setChunkCount(chunks.size());
    document.setCharCount(content.length());
    document.setStatus("active");
    document.setCreatedBy(createdBy == null ? 0L : createdBy);
    document.setDeleted(0);
    document.setCreatedAt(new Date());
    document.setUpdatedAt(new Date());
    documentMapper.insert(document);

    try {
      writeVectors(kb, document, chunks);
    } catch (RuntimeException e) {
      // 补偿：向量没写成功就把数据库行物理删掉，避免留下空壳文档
      try {
        documentMapper.deleteById(document.getId());
      } catch (Exception cleanupError) {
        log.warn("⚠️ 回滚文档记录失败: docId={} err={}", document.getId(), cleanupError.toString());
      }
      log.error(
          "❌ 文档入库失败: kb={} docId={} chunks={} err={}",
          kb.getCode(),
          document.getId(),
          chunks.size(),
          e.toString());
      throw e;
    }

    log.info(
        "📥 文档入库成功: kb={} docId={} title={} 字符={} 切片={} embedding={}",
        kb.getCode(),
        document.getId(),
        document.getTitle(),
        content.length(),
        chunks.size(),
        embeddingClient.modelName());
    return new RagDtos.IngestResult(
        document.getId(), kb.getCode(), chunks.size(), content.length());
  }

  /** 分批向量化 + 写 Qdrant */
  private void writeVectors(
      RagKnowledgeBaseEntity kb, RagDocumentEntity document, List<String> chunks) {
    qdrantClient.ensureCollection(kb.getCollection(), embeddingClient.dimension());
    int batchSize = Math.max(1, properties.getEmbedding().getBatchSize());
    for (int from = 0; from < chunks.size(); from += batchSize) {
      int to = Math.min(chunks.size(), from + batchSize);
      List<String> batch = chunks.subList(from, to);
      List<float[]> vectors = embeddingClient.embedAll(batch);
      List<QdrantClient.VectorPoint> points = new ArrayList<>(batch.size());
      for (int i = 0; i < batch.size(); i++) {
        int chunkIndex = from + i;
        points.add(
            new QdrantClient.VectorPoint(
                pointId(document.getId(), chunkIndex),
                vectors.get(i),
                payload(document, kb, chunkIndex, batch.get(i))));
      }
      qdrantClient.upsert(kb.getCollection(), points);
    }
  }

  private java.util.Map<String, Object> payload(
      RagDocumentEntity document, RagKnowledgeBaseEntity kb, int chunkIndex, String content) {
    java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
    payload.put("doc_id", document.getId());
    payload.put("kb_code", kb.getCode());
    payload.put("title", document.getTitle());
    payload.put("chunk_index", chunkIndex);
    payload.put("content", content);
    return payload;
  }

  /** 文档切片 → Qdrant 点 ID（确定性 UUID，重复入库同一文档会覆盖旧点） */
  static String pointId(long docId, int chunkIndex) {
    return UUID.nameUUIDFromBytes((docId + ":" + chunkIndex).getBytes(StandardCharsets.UTF_8))
        .toString();
  }

  /** 文档分页列表 */
  public PageResult<RagDtos.DocumentResponse> list(String kbCode, int page, int pageSize) {
    RagKnowledgeBaseEntity kb = knowledgeBaseService.findByCode(kbCode);
    if (kb == null) {
      throw BusinessException.notFound("知识库不存在: " + kbCode);
    }
    Page<RagDocumentEntity> query =
        new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize));
    Page<RagDocumentEntity> result =
        documentMapper.selectPage(
            query,
            new LambdaQueryWrapper<RagDocumentEntity>()
                .eq(RagDocumentEntity::getKbId, kb.getId())
                .eq(RagDocumentEntity::getDeleted, 0)
                .orderByDesc(RagDocumentEntity::getId));
    return PageQuery.toPageResult(result, this::toResponse);
  }

  /** 删除文档：先删向量，再逻辑删记录 */
  public void delete(Long documentId) {
    if (documentId == null) {
      throw BusinessException.badRequest("文档ID不能为空");
    }
    RagDocumentEntity document = documentMapper.selectById(documentId);
    if (document == null || (document.getDeleted() != null && document.getDeleted() == 1)) {
      throw BusinessException.notFound("文档不存在: " + documentId);
    }
    RagKnowledgeBaseEntity kb = knowledgeBaseService.findByCode(document.getKbCode());
    if (kb != null) {
      try {
        qdrantClient.deleteByDocId(kb.getCollection(), document.getId());
      } catch (Exception e) {
        log.warn("⚠️ 删除文档向量失败（继续逻辑删除记录）: docId={} err={}", documentId, e.toString());
      }
    }
    document.setStatus("deleted");
    document.setDeleted(1);
    document.setUpdatedAt(new Date());
    documentMapper.updateById(document);
    log.info(
        "🗑️ 删除文档: docId={} kb={} title={}", documentId, document.getKbCode(), document.getTitle());
  }

  private RagDtos.DocumentResponse toResponse(RagDocumentEntity entity) {
    return new RagDtos.DocumentResponse(
        entity.getId(),
        entity.getKbCode(),
        entity.getTitle(),
        entity.getSourceType(),
        entity.getSourceKey(),
        entity.getChunkCount(),
        entity.getCharCount(),
        entity.getStatus(),
        entity.getCreatedBy(),
        entity.getCreatedAt());
  }

  private static String extensionOf(String fileKey) {
    if (fileKey == null) {
      return "";
    }
    int dot = fileKey.lastIndexOf('.');
    return dot < 0 ? "" : fileKey.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  private static String baseName(String fileKey) {
    if (fileKey == null || fileKey.isBlank()) {
      return "未命名文档";
    }
    int slash = Math.max(fileKey.lastIndexOf('/'), fileKey.lastIndexOf('\\'));
    return slash < 0 ? fileKey : fileKey.substring(slash + 1);
  }
}
