package com.yangyun.app.controller.oa;

import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.oa.dto.AttendanceDtos;
import com.yangyun.llmai.oa.service.AttendanceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.Date;
import java.util.Map;

/**
 * 办公自动化 - 考勤记录管理接口。
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。
 * HTTP 状态保持 200，业务错误由 {@code body.code} 表达。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/oa/attendance")
@RequiredArgsConstructor
@Tag(name = "OA 考勤管理", description = "办公自动化系统考勤打卡、查询、统计等功能")
public class AttendanceController {

    private final AttendanceService attendanceService;

    @PostMapping
    @Operation(summary = "创建考勤记录")
    public Result<Map<String, Object>> create(@Valid @RequestBody AttendanceDtos.CreateAttendanceRequest req) {
        Long id = attendanceService.createAttendance(req);
        return Resp.ok(Map.of("id", id));
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新考勤记录")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody AttendanceDtos.UpdateAttendanceRequest req) {
        attendanceService.updateAttendance(id, req);
        return Resp.okMsg("ok");
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除考勤记录")
    public Result<Void> delete(@PathVariable Long id) {
        attendanceService.deleteAttendance(id);
        return Resp.okMsg("ok");
    }

    @GetMapping("/{id}")
    @Operation(summary = "获取考勤记录详情")
    public Result<AttendanceDtos.AttendanceResponse> getById(@PathVariable Long id) {
        return Resp.ok(attendanceService.getAttendanceById(id));
    }

    @GetMapping
    @Operation(summary = "查询考勤记录列表")
    public Result<AttendanceDtos.PageResult<AttendanceDtos.AttendanceResponse>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) Long userId,
            @RequestParam(required = false) java.util.Date dateFrom,
            @RequestParam(required = false) java.util.Date dateTo) {
        return Resp.ok(attendanceService.listAttendances(page, pageSize, userId, dateFrom, dateTo));
    }

    @PostMapping("/clock-in")
    @Operation(summary = "上班打卡")
    public Result<Map<String, Object>> clockIn(@RequestParam Long userId,
                                               @RequestParam(required = false) String location) {
        Long id = attendanceService.clockIn(userId, location);
        return Resp.ok(Map.of("id", id));
    }

    @PostMapping("/clock-out")
    @Operation(summary = "下班打卡")
    public Result<Map<String, Object>> clockOut(@RequestParam Long userId,
                                                @RequestParam(required = false) String location) {
        Long id = attendanceService.clockOut(userId, location);
        return Resp.ok(Map.of("id", id));
    }

    @GetMapping("/today/{userId}")
    @Operation(summary = "获取今日考勤记录")
    public Result<AttendanceDtos.AttendanceResponse> getToday(@PathVariable Long userId) {
        java.util.Date today = new Date();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTime(today);
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        java.util.Date todayDate = cal.getTime();
        
        return Resp.ok(attendanceService.listAttendances(1, 1, userId, todayDate, todayDate)
                .getRecords()
                .stream()
                .findFirst()
                .orElse(null));
    }
}
