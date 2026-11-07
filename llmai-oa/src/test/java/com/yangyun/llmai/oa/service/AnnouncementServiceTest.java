package com.yangyun.llmai.oa.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.oa.AnnouncementEntity;
import com.yangyun.llmai.common.db.mapper.oa.AnnouncementMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.oa.dto.AnnouncementDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 公告业务服务单元测试。 */
@ExtendWith(MockitoExtension.class)
class AnnouncementServiceTest {

    @Mock
    private AnnouncementMapper announcementMapper;

    @InjectMocks
    private AnnouncementService announcementService;

    /** 构造一条公告实体。 */
    private static AnnouncementEntity entity(Long id, int viewCount) {
        AnnouncementEntity entity = new AnnouncementEntity();
        entity.setId(id);
        entity.setTitle("标题");
        entity.setContent("内容");
        entity.setViewCount(viewCount);
        return entity;
    }

    @Test
    @DisplayName("创建公告：浏览量初始化为 0")
    void createInitializesViewCount() {
        AnnouncementDtos.CreateAnnouncementRequest req = new AnnouncementDtos.CreateAnnouncementRequest();
        req.setTitle("通知");
        req.setContent("正文");

        announcementService.createAnnouncement(req);

        ArgumentCaptor<AnnouncementEntity> captor = ArgumentCaptor.forClass(AnnouncementEntity.class);
        verify(announcementMapper).insert(captor.capture());
        assertThat(captor.getValue().getViewCount()).isZero();
        assertThat(captor.getValue().getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("浏览量自增：在原有基础上 +1")
    void increaseViewCountAddsOne() {
        AnnouncementEntity existing = entity(1L, 7);
        when(announcementMapper.selectById(1L)).thenReturn(existing);

        announcementService.increaseViewCount(1L);

        ArgumentCaptor<AnnouncementEntity> captor = ArgumentCaptor.forClass(AnnouncementEntity.class);
        verify(announcementMapper).updateById(captor.capture());
        assertThat(captor.getValue().getViewCount()).isEqualTo(8);
    }

    @Test
    @DisplayName("浏览量自增：公告不存在时静默忽略，不抛异常也不更新")
    void increaseViewCountIgnoresMissing() {
        when(announcementMapper.selectById(1L)).thenReturn(null);

        announcementService.increaseViewCount(1L);

        verify(announcementMapper, never()).updateById(any(AnnouncementEntity.class));
    }

    @Test
    @DisplayName("详情：不存在抛 404")
    void getByIdMissingThrowsNotFound() {
        when(announcementMapper.selectById(1L)).thenReturn(null);

        assertThatThrownBy(() -> announcementService.getAnnouncementById(1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不存在");
    }

    @Test
    @DisplayName("列表：返回结构与分页字段一致")
    void listReturnsPageResult() {
        Page<AnnouncementEntity> page = new Page<>(1, 20);
        page.setRecords(List.of(entity(1L, 0), entity(2L, 3)));
        page.setTotal(2L);
        when(announcementMapper.selectPage(any(), any())).thenReturn(page);

        PageResult<AnnouncementDtos.AnnouncementResponse> result =
                announcementService.listAnnouncements(1, 20, null, null, null, null);

        assertThat(result.getRecords()).hasSize(2);
        assertThat(result.getTotal()).isEqualTo(2L);
        assertThat(result.getCurrent()).isEqualTo(1L);
        assertThat(result.getSize()).isEqualTo(20L);
    }
}
