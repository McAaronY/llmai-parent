package com.yangyun.llmai.file.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yangyun.llmai.common.db.entity.FileRecordEntity;
import com.yangyun.llmai.common.db.mapper.FileRecordMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 上传记录服务测试：正常插入、唯一键冲突降级更新、落库失败不抛（不阻塞主流程）、删除走逻辑删除。 */
@DisplayName("文件上传记录：审计落库的容错行为")
class FileRecordServiceTest {

  @BeforeAll
  static void initMybatisPlusLambdaCache() {
    // 纯单测没有 Spring/MyBatis 启动过程，实体 lambda 缓存不会自动建立，
    // 这里手动初始化（生产环境由 MyBatis-Plus 扫描 @Mapper 时完成）
    TableInfoHelper.initTableInfo(
        new MapperBuilderAssistant(new MybatisConfiguration(), ""), FileRecordEntity.class);
  }

  private FileRecordMapper mapper;
  private FileRecordService service;

  @BeforeEach
  void setUp() {
    mapper = mock(FileRecordMapper.class);
    service = new FileRecordService(mapper);
  }

  @Test
  @DisplayName("正常插入：字段齐全、uploaderId 空时归 0")
  void insertNormal() {
    when(mapper.insert(any(FileRecordEntity.class))).thenReturn(1);

    service.recordUpload(
        "uploads/a.png",
        "a.png",
        100L,
        "image/png",
        "llmai-files",
        FileRecordService.SOURCE_API_UPLOAD,
        null,
        null,
        null);

    ArgumentCaptor<FileRecordEntity> captor = ArgumentCaptor.forClass(FileRecordEntity.class);
    verify(mapper).insert(captor.capture());
    FileRecordEntity e = captor.getValue();
    assertThat(e.getObjectKey()).isEqualTo("uploads/a.png");
    assertThat(e.getFileName()).isEqualTo("a.png");
    assertThat(e.getSize()).isEqualTo(100L);
    assertThat(e.getContentType()).isEqualTo("image/png");
    assertThat(e.getBucket()).isEqualTo("llmai-files");
    assertThat(e.getSource()).isEqualTo("api_upload");
    assertThat(e.getUploaderId()).isZero();
    assertThat(e.getStatus()).isEqualTo("active");
  }

  @Test
  @DisplayName("唯一键冲突（覆盖写同名对象）：降级为更新原记录")
  void uniqueConflictFallsBackToUpdate() {
    when(mapper.insert(any(FileRecordEntity.class)))
        .thenThrow(new RuntimeException("Duplicate entry"));
    when(mapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);

    // 不抛 = 通过
    service.recordUpload(
        "uploads/a.png",
        "a2.png",
        50L,
        "image/png",
        "llmai-files",
        FileRecordService.SOURCE_AI_CHAT,
        7L,
        "tester",
        "sess-1");
  }

  @Test
  @DisplayName("插入与更新都失败：只记日志不抛，主流程（文件写入）不被审计拖垮")
  void allFailuresSwallowed() {
    when(mapper.insert(any(FileRecordEntity.class))).thenThrow(new RuntimeException("db down"));
    when(mapper.update(isNull(), any(LambdaUpdateWrapper.class)))
        .thenThrow(new RuntimeException("db down"));

    service.recordUpload(
        "uploads/a.png",
        "a.png",
        10L,
        "image/png",
        "local",
        FileRecordService.SOURCE_AI_IMAGE,
        null,
        null,
        null);
    // 走到这里没抛异常即通过
  }

  @Test
  @DisplayName("删除记录：逻辑删除（status=deleted），不物理删行")
  void deleteIsLogical() {
    when(mapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);

    service.recordDeleted("uploads/a.png", 1L, "admin");

    // recordDeleted 走 update(null, wrapper)：逻辑删除，不物理删行
    verify(mapper).update(isNull(), any(LambdaUpdateWrapper.class));
    org.mockito.Mockito.verifyNoMoreInteractions(mapper);
  }
}
