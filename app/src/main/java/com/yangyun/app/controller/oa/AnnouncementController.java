package com.yangyun.app.controller.oa;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.yangyun.app.security.SecurityUtils;
import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.oa.dto.AnnouncementDtos;
import com.yangyun.llmai.oa.service.AnnouncementService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 办公自动化 - 公告管理接口。
 *
 * <p>
 * 所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。
 * HTTP 状态保持 200，业务错误由 {@code body.code} 表达。
 * </p>
 */
@Slf4j
@RestController
@RequestMapping("/api/oa/announcements")
@RequiredArgsConstructor
@Tag(name = "OA 公告管理", description = "办公自动化系统公告发布、查询、更新等功能")
public class AnnouncementController {

    private final AnnouncementService announcementService;

    @PostMapping
    @Operation(summary = "创建公告")
    public Result<IdResponse> create(@Valid @RequestBody AnnouncementDtos.CreateAnnouncementRequest req) {
        Long currentUserId = Long.valueOf(SecurityUtils.getCurrentUserId());
        req.setPublisherId(currentUserId);
        Long id = announcementService.createAnnouncement(req);
        return Resp.ok(IdResponse.of(id));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新公告")
    public Result<Void> update(@PathVariable Long id,
            @Valid @RequestBody AnnouncementDtos.UpdateAnnouncementRequest req) {
        announcementService.updateAnnouncement(id, req);
        return Resp.okMsg("ok");
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除公告")
    public Result<Void> delete(@PathVariable Long id) {
        announcementService.deleteAnnouncement(id);
        return Resp.okMsg("ok");
    }

    @GetMapping("/{id}")
    @Operation(summary = "获取公告详情")
    public Result<AnnouncementDtos.AnnouncementResponse> getById(@PathVariable Long id) {
        return Resp.ok(announcementService.getAnnouncementById(id));
    }

    @GetMapping
    @Operation(summary = "查询公告列表")
    public Result<PageResult<AnnouncementDtos.AnnouncementResponse>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Integer isTop,
            @RequestParam(required = false) java.util.Date startTimeFrom,
            @RequestParam(required = false) java.util.Date startTimeTo) {
        return Resp.ok(announcementService.listAnnouncements(page, pageSize, type, isTop, startTimeFrom, startTimeTo));
    }

    @PostMapping("/{id}/view")
    @Operation(summary = "增加公告查看次数")
    public Result<Void> increaseViewCount(@PathVariable Long id) {
        announcementService.increaseViewCount(id);
        return Resp.okMsg("ok");
    }
}