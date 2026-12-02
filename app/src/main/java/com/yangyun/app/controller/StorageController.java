package com.yangyun.app.controller;

import com.yangyun.app.security.SecurityUtils;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.file.storage.FileRecordService;
import com.yangyun.llmai.file.storage.FileStorage;
import com.yangyun.llmai.file.storage.StorageProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 对象存储管理接口（MinIO / 本地磁盘，按 {@code storage.type} 切换）。
 *
 * <p>写操作（上传/删除）成功后都会向 {@code file_records} 表落一条审计记录。
 *
 * <p>下载接口返回二进制流，按规范不套 {@code Result} 三段式（文件下载例外）。
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/storage")
@Tag(name = "对象存储", description = "文件上传/下载/列表/删除与存储连通性检测（MinIO 或本地磁盘）")
public class StorageController {

  /** 列表单次上限：与 PageQuery 同口径，防一次拉爆内存 */
  private static final int MAX_LIST_SIZE = 500;

  /** 列表默认条数 */
  private static final int DEFAULT_LIST_SIZE = 100;

  /** 下载接口允许的最小 MIME（无后缀对象兜底） */
  private static final String FALLBACK_MEDIA_TYPE = "application/octet-stream";

  private final FileStorage fileStorage;
  private final FileRecordService fileRecordService;
  private final StorageProperties storageProps;

  // ==================== GET /api/storage/info ====================

  @GetMapping("/info")
  @Operation(summary = "存储状态与连通性检测", description = "返回当前存储类型、桶/根目录，并做一次真实读取探测验证连通性")
  public Result<Map<String, Object>> info() {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("type", fileStorage.type());
    if (isMinio()) {
      data.put("bucket", storageProps.getMinio().getBucket());
      data.put("endpoint", storageProps.getMinio().getEndpoint());
    } else {
      data.put("root", storageProps.getRoot());
    }
    boolean reachable = probeReachable();
    data.put("reachable", reachable);
    data.put("checked_at", Instant.now().toString());
    if (!reachable) {
      log.warn("📦 存储连通性探测失败: type={}", fileStorage.type());
    }
    return Resp.ok(data);
  }

  /** 当前是否 MinIO（S3 协议）存储：按 type 判断，与具体实现类解耦 */
  private boolean isMinio() {
    return "minio".equals(fileStorage.type());
  }

  /** 用一次真实的 list（空结果也算成功）探测存储可达性 */
  private boolean probeReachable() {
    try {
      fileStorage.list("", 1);
      return true;
    } catch (Exception e) {
      log.warn("📦 存储连通性探测异常: {}", e.toString());
      return false;
    }
  }

  // ==================== POST /api/storage/upload ====================

  @PostMapping("/upload")
  @Operation(
      summary = "上传文件",
      description = "multipart 上传；dir 为对象前缀目录（默认 uploads），file 为文件。同名对象覆盖写并更新审计记录")
  public Result<Map<String, Object>> upload(
      @Parameter(description = "文件（multipart file 字段）") MultipartFile file,
      @Parameter(description = "对象前缀目录（默认 uploads）")
          @RequestParam(value = "dir", defaultValue = "uploads")
          String dir)
      throws IOException {
    if (file == null || file.isEmpty()) {
      return Resp.err(400, "file 不能为空");
    }
    String fileName =
        file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
            ? "upload.bin"
            : safeBaseName(file.getOriginalFilename());
    // 前缀目录也做 key 归一（防 .. 逃逸）；目录内对象键 = 前缀 + 时间戳 + 原文件名（避免并发撞名）
    String prefix;
    try {
      prefix = StorageProperties.normalizeKey(dir.isBlank() ? "uploads" : dir);
    } catch (IllegalArgumentException e) {
      return Resp.err(400, e.getMessage());
    }
    String key = prefix + "/" + System.currentTimeMillis() + "_" + fileName;
    try {
      long size =
          fileStorage.put(
              key, file.getBytes(), file.getContentType() == null ? "" : file.getContentType());
      recordUpload(key, fileName, size, file.getContentType());
      return Resp.ok(
          Map.of("key", key, "fileName", fileName, "size", size, "storage", fileStorage.type()));
    } catch (RuntimeException e) {
      log.error("上传到存储失败: {} {}", key, e.toString());
      return Resp.err(500, "上传到存储失败（" + safeReason(e) + "）");
    }
  }

  // ==================== GET /api/storage/download?key=xxx ====================

  @GetMapping("/download")
  @Operation(
      summary = "下载文件",
      description = "按对象键（query 参数 key）返回二进制流（不套三段式）；不存在返回 404。" + "对象键含 / 时走 query 比路径变量稳，避免匹配问题")
  public ResponseEntity<Resource> download(
      @Parameter(description = "对象键（如 api_test/xxx.txt）") @RequestParam("key") String key) {
    FileStorage.ObjectMeta meta;
    byte[] data;
    try {
      meta = fileStorage.metadata(key);
      if (meta == null) {
        return ResponseEntity.notFound().build();
      }
      data = fileStorage.get(key);
      if (data == null) {
        return ResponseEntity.notFound().build();
      }
    } catch (RuntimeException e) {
      log.error("从存储读取失败: {} {}", key, e.toString());
      return ResponseEntity.internalServerError().build();
    }
    String fileName = key.substring(key.lastIndexOf('/') + 1);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(safeMediaType(meta.contentType())))
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
        .contentLength(data.length)
        .cacheControl(CacheControl.noStore())
        .body(new ByteArrayResource(data));
  }

  // ==================== GET /api/storage/list ====================

  @GetMapping("/list")
  @Operation(summary = "列出对象", description = "按前缀递归列出对象元信息；limit 默认 100，上限 500")
  public Result<Map<String, Object>> list(
      @Parameter(description = "对象前缀（默认全部）") @RequestParam(value = "prefix", defaultValue = "")
          String prefix,
      @Parameter(description = "条数上限")
          @RequestParam(value = "limit", defaultValue = "" + DEFAULT_LIST_SIZE)
          int limit) {
    String cleanPrefix;
    try {
      cleanPrefix = prefix.isBlank() ? "" : StorageProperties.normalizeKey(prefix);
    } catch (IllegalArgumentException e) {
      return Resp.err(400, e.getMessage());
    }
    int size = Math.min(Math.max(limit, 1), MAX_LIST_SIZE);
    List<FileStorage.ObjectMeta> items;
    try {
      items = fileStorage.list(cleanPrefix, size);
    } catch (RuntimeException e) {
      log.error("列举对象失败: {} {}", cleanPrefix, e.toString());
      return Resp.err(500, "列举对象失败（" + safeReason(e) + "）");
    }
    return Resp.ok(
        Map.of(
            "items",
            items.stream()
                .map(
                    m ->
                        Map.of(
                            "key", m.key(),
                            "size", m.size(),
                            "contentType", m.contentType() == null ? "" : m.contentType(),
                            "lastModified", m.lastModified().toString()))
                .toList(),
            "count",
            items.size()));
  }

  // ==================== DELETE /api/storage/{key} ====================

  @GetMapping("/delete")
  @Operation(summary = "删除对象", description = "删除存储中的对象，审计记录逻辑删除（status=deleted）；不存在返回 404")
  public Result<Void> delete(@Parameter(description = "对象键") @RequestParam("key") String key) {
    String cleanKey;
    try {
      cleanKey = StorageProperties.normalizeKey(key);
    } catch (IllegalArgumentException e) {
      return Resp.err(400, e.getMessage());
    }
    if (!fileStorage.exists(cleanKey)) {
      return Resp.err(404, "对象不存在: " + cleanKey);
    }
    try {
      fileStorage.delete(cleanKey);
    } catch (RuntimeException e) {
      log.error("删除对象失败: {} {}", cleanKey, e.toString());
      return Resp.err(500, "删除对象失败（" + safeReason(e) + "）");
    }
    fileRecordService.recordDeleted(cleanKey, currentUserId(), SecurityUtils.getCurrentUsername());
    return Resp.okMsg("删除成功");
  }

  // ==================== 小工具 ====================

  private void recordUpload(String key, String fileName, long size, String contentType) {
    fileRecordService.recordUpload(
        key,
        fileName,
        size,
        contentType,
        bucketName(),
        FileRecordService.SOURCE_API_UPLOAD,
        currentUserId(),
        SecurityUtils.getCurrentUsername(),
        null);
  }

  private String bucketName() {
    return isMinio() ? storageProps.getMinio().getBucket() : "local";
  }

  /** 当前用户ID（未登录/匿名称为 0，与 file_records.uploader_id 口径一致）。 */
  private Long currentUserId() {
    String raw = SecurityUtils.getCurrentUserId();
    if (raw == null || raw.isBlank() || raw.equals("anonymous")) {
      return 0L;
    }
    try {
      return Long.parseLong(raw);
    } catch (NumberFormatException e) {
      return 0L;
    }
  }

  /** 文件名取 basename（防路径穿越进对象键）。 */
  private static String safeBaseName(String original) {
    String clean = original.replace('\\', '/');
    int slash = clean.lastIndexOf('/');
    return slash >= 0 ? clean.substring(slash + 1) : clean;
  }

  private static String safeReason(Exception e) {
    String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    String oneLine = message.replaceAll("\\s+", " ").trim();
    return oneLine.length() <= 120 ? oneLine : oneLine.substring(0, 120) + "…";
  }

  private static String safeMediaType(String raw) {
    try {
      return MediaType.parseMediaType(raw).toString();
    } catch (Exception e) {
      return FALLBACK_MEDIA_TYPE;
    }
  }
}
