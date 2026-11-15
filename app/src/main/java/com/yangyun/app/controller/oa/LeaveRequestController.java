package com.yangyun.app.controller.oa;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.oa.dto.LeaveRequestDtos;
import com.yangyun.llmai.oa.service.LeaveRequestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;


/**
 * 办公自动化 - 请假申请管理接口。
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。
 * HTTP 状态保持 200，业务错误由 {@code body.code} 表达。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/oa/leave-requests")
@RequiredArgsConstructor
@Tag(name = "OA 请假管理", description = "办公自动化系统请假申请创建、审批、查询等功能")
public class LeaveRequestController {

    private final LeaveRequestService leaveRequestService;

    @PostMapping
    @Operation(summary = "创建请假申请")
    public Result<IdResponse> create(@Valid @RequestBody LeaveRequestDtos.CreateLeaveRequestRequest req) {
        Long id = leaveRequestService.createLeaveRequest(req);
        return Resp.ok(IdResponse.of(id));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新请假申请")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody LeaveRequestDtos.UpdateLeaveRequestRequest req) {
        leaveRequestService.updateLeaveRequest(id, req);
        return Resp.okMsg("ok");
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除请假申请")
    public Result<Void> delete(@PathVariable Long id) {
        leaveRequestService.deleteLeaveRequest(id);
        return Resp.okMsg("ok");
    }

    @GetMapping("/{id}")
    @Operation(summary = "获取请假申请详情")
    public Result<LeaveRequestDtos.LeaveRequestResponse> getById(@PathVariable Long id) {
        return Resp.ok(leaveRequestService.getLeaveRequestById(id));
    }

    @GetMapping
    @Operation(summary = "查询请假申请列表")
    public Result<PageResult<LeaveRequestDtos.LeaveRequestResponse>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) Long applicantId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) java.util.Date startTimeFrom,
            @RequestParam(required = false) java.util.Date startTimeTo) {
        return Resp.ok(leaveRequestService.listLeaveRequests(page, pageSize, applicantId, status, startTimeFrom, startTimeTo));
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "批准请假申请")
    public Result<Void> approve(@PathVariable Long id,
                                @RequestParam Long approverId,
                                @RequestParam(required = false) String comment) {
        leaveRequestService.approveLeaveRequest(id, approverId, comment);
        return Resp.okMsg("ok");
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "拒绝请假申请")
    public Result<Void> reject(@PathVariable Long id,
                               @RequestParam Long approverId,
                               @RequestParam(required = false) String comment) {
        leaveRequestService.rejectLeaveRequest(id, approverId, comment);
        return Resp.okMsg("ok");
    }
}