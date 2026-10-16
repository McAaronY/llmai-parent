package com.yangyun.llmai.oa.service;

import java.util.Date;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.oa.AnnouncementEntity;
import com.yangyun.llmai.common.db.mapper.oa.AnnouncementMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.oa.dto.AnnouncementDtos;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 公告业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnouncementService {

    private final AnnouncementMapper announcementMapper;

    /**
     * 创建公告。
     *
     * @return 新建公告 ID
     */
    @Transactional
    public Long createAnnouncement(AnnouncementDtos.CreateAnnouncementRequest req) {

        AnnouncementEntity announcement = new AnnouncementEntity();
        announcement.setTitle(req.getTitle());
        announcement.setContent(req.getContent());
        announcement.setType(req.getType());
        announcement.setPublisherId(req.getPublisherId());
        announcement.setIsTop(req.getIsTop());
        announcement.setStartTime(req.getStartTime());
        announcement.setEndTime(req.getEndTime());
        announcement.setViewCount(0);
        announcement.setCreatedAt(new Date());
        announcement.setUpdatedAt(new Date());
        announcementMapper.insert(announcement);
        log.info("[OA Announcement] 创建公告 id={}", announcement.getId());
        return announcement.getId();
    }

    /**
     * 更新公告。
     */
    @Transactional
    public void updateAnnouncement(Long id, AnnouncementDtos.UpdateAnnouncementRequest req) {
        AnnouncementEntity announcement = announcementMapper.selectById(id);
        if (announcement == null) {
            throw BusinessException.notFound("公告不存在");
        }

        if (req.getTitle() != null) {
            announcement.setTitle(req.getTitle());
        }
        if (req.getContent() != null) {
            announcement.setContent(req.getContent());
        }
        if (req.getType() != null) {
            announcement.setType(req.getType());
        }
        if (req.getIsTop() != null) {
            announcement.setIsTop(req.getIsTop());
        }
        if (req.getStartTime() != null) {
            announcement.setStartTime(req.getStartTime());
        }
        if (req.getEndTime() != null) {
            announcement.setEndTime(req.getEndTime());
        }
        announcement.setUpdatedAt(new Date());
        announcementMapper.updateById(announcement);
        log.info("[OA Announcement] 更新公告 id={}", id);
    }

    /**
     * 删除公告。
     */
    @Transactional
    public void deleteAnnouncement(Long id) {
        AnnouncementEntity announcement = announcementMapper.selectById(id);
        if (announcement == null) {
            throw BusinessException.notFound("公告不存在");
        }
        announcementMapper.deleteById(id);
        log.info("[OA Announcement] 删除公告 id={}", id);
    }

    /**
     * 获取公告详情。
     */
    public AnnouncementDtos.AnnouncementResponse getAnnouncementById(Long id) {
        AnnouncementEntity announcement = announcementMapper.selectById(id);
        if (announcement == null) {
            throw BusinessException.notFound("公告不存在");
        }
        return toResponse(announcement);
    }

    /**
     * 分页查询公告列表（可过滤）。
     */
    public AnnouncementDtos.PageResult<AnnouncementDtos.AnnouncementResponse> listAnnouncements(
            int page, int pageSize,
            String type,
            Integer isTop,
            Date startTimeFrom,
            Date startTimeTo) {

        int p = Math.max(page, 1);
        int s = Math.min(Math.max(pageSize, 1), 100); // 最大100条/页

        LambdaQueryWrapper<AnnouncementEntity> wrapper = new LambdaQueryWrapper<>();
        if (type != null) {
            wrapper.eq(AnnouncementEntity::getType, type);
        }
        if (isTop != null) {
            wrapper.eq(AnnouncementEntity::getIsTop, isTop);
        }
        if (startTimeFrom != null) {
            wrapper.ge(AnnouncementEntity::getStartTime, startTimeFrom);
        }
        if (startTimeTo != null) {
            wrapper.le(AnnouncementEntity::getStartTime, startTimeTo);
        }
        wrapper.orderByDesc(AnnouncementEntity::getCreatedAt);

        Page<AnnouncementEntity> pageResult = announcementMapper.selectPage(new Page<>(p, s), wrapper);

        AnnouncementDtos.PageResult<AnnouncementDtos.AnnouncementResponse> response = new AnnouncementDtos.PageResult<>();
        response.setRecords(pageResult.getRecords().stream()
                .map(this::toResponse)
                .toList());
        response.setTotal(pageResult.getTotal());
        response.setCurrent(pageResult.getCurrent());
        response.setSize(pageResult.getSize());
        response.setPages(pageResult.getPages());

        return response;
    }

    /**
     * 将实体转换为响应DTO。
     */
    private AnnouncementDtos.AnnouncementResponse toResponse(AnnouncementEntity entity) {
        AnnouncementDtos.AnnouncementResponse resp = new AnnouncementDtos.AnnouncementResponse();
        resp.setId(entity.getId());
        resp.setTitle(entity.getTitle());
        resp.setContent(entity.getContent());
        resp.setType(entity.getType());
        resp.setPublisherId(entity.getPublisherId());
        resp.setIsTop(entity.getIsTop());
        resp.setStartTime(entity.getStartTime());
        resp.setEndTime(entity.getEndTime());
        resp.setViewCount(entity.getViewCount());
        resp.setCreatedAt(entity.getCreatedAt());
        resp.setUpdatedAt(entity.getUpdatedAt());
        return resp;
    }

    /**
     * 增加公告查看次数。
     */
    @Transactional
    public void increaseViewCount(Long id) {
        AnnouncementEntity announcement = announcementMapper.selectById(id);
        if (announcement != null) {
            announcement.setViewCount(announcement.getViewCount() + 1);
            announcement.setUpdatedAt(new Date());
            announcementMapper.updateById(announcement);
        }
    }
}