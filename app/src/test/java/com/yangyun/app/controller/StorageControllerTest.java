package com.yangyun.app.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.file.storage.FileRecordService;
import com.yangyun.llmai.file.storage.FileStorage;
import com.yangyun.llmai.file.storage.StorageProperties;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

/**
 * 对象存储管理接口的边界测试（存储与审计记录都换桩）。
 *
 * <p>验证：连通性探测、上传（空文件 400、路径穿越前缀 400、成功落审计）、列表上限、 删除（不存在 404、成功落逻辑删除）。
 */
@DisplayName("对象存储管理接口：边界与审计")
class StorageControllerTest {

  private FileStorage storage;
  private FileRecordService recordService;
  private StorageController controller;

  @BeforeEach
  void setUp() {
    storage = mock(FileStorage.class);
    recordService = mock(FileRecordService.class);
    when(storage.type()).thenReturn("minio");
    StorageProperties props = new StorageProperties();
    props.setType("minio");
    props.getMinio().setEndpoint("http://x:9000");
    props.getMinio().setBucket("llmai-files");
    controller = new StorageController(storage, recordService, props);
  }

  @Test
  @DisplayName("连通性探测：list 成功 → reachable=true")
  void infoReachableWhenListOk() {
    when(storage.list(anyString(), anyInt())).thenReturn(List.of());
    Result<Map<String, Object>> res = controller.info();
    assertThat(res.getCode()).isEqualTo(200);
    assertThat(res.getData().get("reachable")).isEqualTo(true);
    assertThat(res.getData().get("type")).isEqualTo("minio");
    assertThat(res.getData().get("bucket")).isEqualTo("llmai-files");
  }

  @Test
  @DisplayName("连通性探测：list 抛错 → reachable=false（接口不炸）")
  void infoUnreachableWhenListFails() {
    when(storage.list(anyString(), anyInt())).thenThrow(new RuntimeException("conn refused"));
    Result<Map<String, Object>> res = controller.info();
    assertThat(res.getCode()).isEqualTo(200);
    assertThat(res.getData().get("reachable")).isEqualTo(false);
  }

  @Test
  @DisplayName("上传：空文件返回 400，不写存储")
  void uploadEmptyRejected() throws Exception {
    MultipartFile empty = mock(MultipartFile.class);
    when(empty.isEmpty()).thenReturn(true);

    Result<Map<String, Object>> res = controller.upload(empty, "uploads");

    assertThat(res.getCode()).isEqualTo(400);
    verify(storage, never()).put(anyString(), any(), anyString());
  }

  @Test
  @DisplayName("上传：目录前缀越界（../）返回 400")
  void uploadTraversalPrefixRejected() throws Exception {
    MultipartFile file = mock(MultipartFile.class);
    when(file.isEmpty()).thenReturn(false);
    when(file.getOriginalFilename()).thenReturn("a.png");
    when(file.getBytes()).thenReturn("x".getBytes());
    when(file.getContentType()).thenReturn("image/png");

    Result<Map<String, Object>> res = controller.upload(file, "../../etc");

    assertThat(res.getCode()).isEqualTo(400);
    verify(storage, never()).put(anyString(), any(), anyString());
  }

  @Test
  @DisplayName("上传成功：返回对象键 + 落一条 api_upload 审计")
  void uploadSuccessRecordsAudit() throws Exception {
    MultipartFile file = mock(MultipartFile.class);
    when(file.isEmpty()).thenReturn(false);
    when(file.getOriginalFilename()).thenReturn("a.png");
    when(file.getBytes()).thenReturn("xx".getBytes());
    when(file.getContentType()).thenReturn("image/png");
    when(storage.put(anyString(), any(), anyString())).thenReturn(2L);

    Result<Map<String, Object>> res = controller.upload(file, "uploads");

    assertThat(res.getCode()).isEqualTo(200);
    assertThat((String) res.getData().get("key")).startsWith("uploads/");
    verify(recordService)
        .recordUpload(
            eq((String) res.getData().get("key")),
            eq("a.png"),
            eq(2L),
            eq("image/png"),
            eq("llmai-files"),
            eq(FileRecordService.SOURCE_API_UPLOAD),
            any(),
            any(),
            any());
  }

  @Test
  @DisplayName("上传：存储写入抛错 → 500 人话")
  void uploadStorageErrorReturns500() throws Exception {
    MultipartFile file = mock(MultipartFile.class);
    when(file.isEmpty()).thenReturn(false);
    when(file.getOriginalFilename()).thenReturn("a.png");
    when(file.getBytes()).thenReturn("x".getBytes());
    when(file.getContentType()).thenReturn("image/png");
    when(storage.put(anyString(), any(), anyString()))
        .thenThrow(new RuntimeException("minio down"));

    Result<Map<String, Object>> res = controller.upload(file, "uploads");

    assertThat(res.getCode()).isEqualTo(500);
    assertThat(res.getMessage()).contains("上传到存储失败");
  }

  @Test
  @DisplayName("列表：limit 超上限被压到 500")
  void listClampsLimit() {
    when(storage.list(anyString(), anyInt())).thenReturn(List.of());
    Result<Map<String, Object>> res = controller.list("", 99999);
    assertThat(res.getCode()).isEqualTo(200);
    verify(storage).list(eq(""), eq(500));
  }

  @Test
  @DisplayName("删除：对象不存在返回 404，不落审计")
  void deleteMissingReturns404() {
    when(storage.exists("uploads/a.png")).thenReturn(false);

    Result<Void> res = controller.delete("uploads/a.png");

    assertThat(res.getCode()).isEqualTo(404);
    verify(recordService, never()).recordDeleted(anyString(), any(), any());
  }

  @Test
  @DisplayName("删除成功：删对象 + 落逻辑删除审计")
  void deleteSuccessRecordsAudit() {
    when(storage.exists("uploads/a.png")).thenReturn(true);

    Result<Void> res = controller.delete("uploads/a.png");

    assertThat(res.getCode()).isEqualTo(200);
    verify(storage).delete("uploads/a.png");
    verify(recordService).recordDeleted(eq("uploads/a.png"), any(), any());
  }

  @Test
  @DisplayName("下载：对象不存在返回 404")
  void downloadMissingReturns404() {
    when(storage.metadata("uploads/a.png")).thenReturn(null);

    ResponseEntity<?> res = controller.download("uploads/a.png");

    assertThat(res.getStatusCode().value()).isEqualTo(404);
  }

  @Test
  @DisplayName("下载成功：返回字节流 + attachment 头")
  void downloadSuccessReturnsBytes() {
    when(storage.metadata("uploads/a.png"))
        .thenReturn(new FileStorage.ObjectMeta("uploads/a.png", 2L, "image/png", Instant.now()));
    when(storage.get("uploads/a.png")).thenReturn("xx".getBytes());

    ResponseEntity<org.springframework.core.io.Resource> res = controller.download("uploads/a.png");

    assertThat(res.getStatusCode().value()).isEqualTo(200);
    assertThat(res.getHeaders().getFirst("Content-Disposition")).contains("attachment");
  }
}
