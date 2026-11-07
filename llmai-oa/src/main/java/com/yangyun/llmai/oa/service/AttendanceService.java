package com.yangyun.llmai.oa.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.oa.AttendanceEntity;
import com.yangyun.llmai.common.db.mapper.oa.AttendanceMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.oa.dto.AttendanceDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Calendar;
import java.util.Date;

/** 考勤记录业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttendanceService {

    /** 上班时间（时）。迟到判定基准。 */
    private static final int WORK_START_HOUR = 9;

    /** 下班时间（时）。早退判定基准。 */
    private static final int WORK_END_HOUR = 18;

    private static final int NOT_LATE = 0;
    private static final int LATE = 1;
    private static final int NOT_EARLY_LEAVE = 0;
    private static final int EARLY_LEAVE = 1;
    private static final int NOT_ABSENT = 0;
    private static final int ABSENT = 1;

    private final AttendanceMapper attendanceMapper;

    /**
     * 创建考勤记录。
     *
     * <p>日期统一归零到当天 00:00:00，保证「一人一天一条」的等值匹配可用；
     * 迟到/早退/缺勤由服务端依据打卡时间计算，忽略请求体中的同名伪造字段。</p>
     *
     * @return 新建考勤记录 ID
     */
    @Transactional
    public Long createAttendance(AttendanceDtos.CreateAttendanceRequest req) {
        AttendanceEntity attendance = new AttendanceEntity();
        attendance.setUserId(req.getUserId());
        attendance.setDate(req.getDate() == null ? today() : truncateToDay(req.getDate()));
        attendance.setClockInTime(req.getClockInTime());
        attendance.setClockOutTime(req.getClockOutTime());
        attendance.setClockInLocation(req.getClockInLocation());
        attendance.setClockOutLocation(req.getClockOutLocation());
        applyAttendanceStatus(attendance, req.getClockInTime(), req.getClockOutTime());
        attendance.setRemark(req.getRemark());
        attendance.setCreatedAt(new Date());
        attendance.setUpdatedAt(new Date());
        attendanceMapper.insert(attendance);
        log.info("[OA Attendance] 创建考勤记录 id={}, userId={}, date={}",
                attendance.getId(), attendance.getUserId(), attendance.getDate());
        return attendance.getId();
    }

    /**
     * 更新考勤记录。
     *
     * <p>请求体显式给出迟到/早退/缺勤字段时以管理员修正值为准；
     * 否则打卡时间一有变化就按新时间重算，避免判定与打卡时间脱节。</p>
     */
    @Transactional
    public void updateAttendance(Long id, AttendanceDtos.UpdateAttendanceRequest req) {
        AttendanceEntity attendance = attendanceMapper.selectById(id);
        if (attendance == null) {
            throw BusinessException.notFound("考勤记录不存在");
        }

        boolean clockChanged = false;
        if (req.getClockInTime() != null) {
            attendance.setClockInTime(req.getClockInTime());
            clockChanged = true;
        }
        if (req.getClockOutTime() != null) {
            attendance.setClockOutTime(req.getClockOutTime());
            clockChanged = true;
        }
        if (req.getClockInLocation() != null) {
            attendance.setClockInLocation(req.getClockInLocation());
        }
        if (req.getClockOutLocation() != null) {
            attendance.setClockOutLocation(req.getClockOutLocation());
        }
        if (req.getIsLate() != null) {
            attendance.setIsLate(req.getIsLate());
        }
        if (req.getLateMinutes() != null) {
            attendance.setLateMinutes(req.getLateMinutes());
        }
        if (req.getIsEarlyLeave() != null) {
            attendance.setIsEarlyLeave(req.getIsEarlyLeave());
        }
        if (req.getEarlyLeaveMinutes() != null) {
            attendance.setEarlyLeaveMinutes(req.getEarlyLeaveMinutes());
        }
        if (req.getIsAbsent() != null) {
            attendance.setIsAbsent(req.getIsAbsent());
        }
        if (req.getRemark() != null) {
            attendance.setRemark(req.getRemark());
        }

        // 仅改了打卡时间且没显式给判定结果时，重算迟到/早退/缺勤
        if (clockChanged && !hasExplicitStatus(req)) {
            applyAttendanceStatus(attendance, attendance.getClockInTime(), attendance.getClockOutTime());
        }

        attendance.setUpdatedAt(new Date());
        attendanceMapper.updateById(attendance);
        log.info("[OA Attendance] 更新考勤记录 id={}", id);
    }

    /** 请求体是否显式携带了任一判定字段。 */
    private boolean hasExplicitStatus(AttendanceDtos.UpdateAttendanceRequest req) {
        return req.getIsLate() != null
                || req.getLateMinutes() != null
                || req.getIsEarlyLeave() != null
                || req.getEarlyLeaveMinutes() != null
                || req.getIsAbsent() != null;
    }

    /**
     * 删除考勤记录。
     */
    @Transactional
    public void deleteAttendance(Long id) {
        AttendanceEntity attendance = attendanceMapper.selectById(id);
        if (attendance == null) {
            throw BusinessException.notFound("考勤记录不存在");
        }
        attendanceMapper.deleteById(id);
        log.info("[OA Attendance] 删除考勤记录 id={}", id);
    }

    /**
     * 获取考勤记录详情。
     */
    public AttendanceDtos.AttendanceResponse getAttendanceById(Long id) {
        AttendanceEntity attendance = attendanceMapper.selectById(id);
        if (attendance == null) {
            throw BusinessException.notFound("考勤记录不存在");
        }
        return toResponse(attendance);
    }

    /**
     * 分页查询考勤记录列表（可过滤）。
     */
    public PageResult<AttendanceDtos.AttendanceResponse> listAttendances(
            int page, int pageSize,
            Long userId,
            Date dateFrom,
            Date dateTo) {

        LambdaQueryWrapper<AttendanceEntity> wrapper = new LambdaQueryWrapper<>();
        if (userId != null) {
            wrapper.eq(AttendanceEntity::getUserId, userId);
        }
        if (dateFrom != null) {
            wrapper.ge(AttendanceEntity::getDate, truncateToDay(dateFrom));
        }
        if (dateTo != null) {
            wrapper.le(AttendanceEntity::getDate, truncateToDay(dateTo));
        }
        wrapper.orderByDesc(AttendanceEntity::getDate);

        Page<AttendanceEntity> pageResult = attendanceMapper.selectPage(
                new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)), wrapper);

        return PageQuery.toPageResult(pageResult, this::toResponse);
    }

    /**
     * 获取指定员工某一天的考勤记录，不存在返回 {@code null}。
     *
     * <p>「今日考勤」等场景由本方法统一按日期零点查询，避免调用方各自
     * 拼接零点导致查不到记录。</p>
     */
    public AttendanceDtos.AttendanceResponse getAttendanceByUserAndDate(Long userId, Date date) {
        AttendanceEntity attendance = findEntityByUserAndDate(userId, date);
        return attendance == null ? null : toResponse(attendance);
    }

    /**
     * 将实体转换为响应DTO。
     */
    private AttendanceDtos.AttendanceResponse toResponse(AttendanceEntity entity) {
        AttendanceDtos.AttendanceResponse resp = new AttendanceDtos.AttendanceResponse();
        resp.setId(entity.getId());
        resp.setUserId(entity.getUserId());
        resp.setDate(entity.getDate());
        resp.setClockInTime(entity.getClockInTime());
        resp.setClockOutTime(entity.getClockOutTime());
        resp.setClockInLocation(entity.getClockInLocation());
        resp.setClockOutLocation(entity.getClockOutLocation());
        resp.setIsLate(entity.getIsLate());
        resp.setLateMinutes(entity.getLateMinutes());
        resp.setIsEarlyLeave(entity.getIsEarlyLeave());
        resp.setEarlyLeaveMinutes(entity.getEarlyLeaveMinutes());
        resp.setIsAbsent(entity.getIsAbsent());
        resp.setRemark(entity.getRemark());
        resp.setCreatedAt(entity.getCreatedAt());
        resp.setUpdatedAt(entity.getUpdatedAt());
        return resp;
    }

    // ============================================================
    //  辅助方法：打卡状态计算
    // ============================================================

    /** 按打卡时间填写迟到/早退/缺勤相关字段。 */
    private void applyAttendanceStatus(AttendanceEntity attendance, Date clockInTime, Date clockOutTime) {
        int lateMinutes = calculateLateMinutes(clockInTime);
        attendance.setIsLate(lateMinutes > 0 ? LATE : NOT_LATE);
        attendance.setLateMinutes(lateMinutes);

        int earlyLeaveMinutes = calculateEarlyLeaveMinutes(clockOutTime);
        attendance.setIsEarlyLeave(earlyLeaveMinutes > 0 ? EARLY_LEAVE : NOT_EARLY_LEAVE);
        attendance.setEarlyLeaveMinutes(earlyLeaveMinutes);

        attendance.setIsAbsent(calculateIsAbsent(clockInTime, clockOutTime));
    }

    /**
     * 以 {@code day} 当天 00:00:00 的零点时间作为查询键。
     */
    private AttendanceEntity findEntityByUserAndDate(Long userId, Date day) {
        LambdaQueryWrapper<AttendanceEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AttendanceEntity::getUserId, userId);
        wrapper.eq(AttendanceEntity::getDate, truncateToDay(day));
        return attendanceMapper.selectOne(wrapper);
    }

    /** 取当天零点，秒与毫秒清零。 */
    private static Date truncateToDay(Date time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(time);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTime();
    }

    /** 今天的零点时间。 */
    private static Date today() {
        return truncateToDay(new Date());
    }

    /** 迟到分钟数：{@code 0} 表示未迟到。 */
    private int calculateLateMinutes(Date clockInTime) {
        if (clockInTime == null) {
            return 0;
        }
        return minutesAfter(clockInTime, WORK_START_HOUR);
    }

    /** 早退分钟数：{@code 0} 表示未早退。 */
    private int calculateEarlyLeaveMinutes(Date clockOutTime) {
        if (clockOutTime == null) {
            return 0;
        }
        return minutesBefore(clockOutTime, WORK_END_HOUR);
    }

    /** 某时间点晚于基准整点的分钟数，早于或等于基准返回 0。 */
    private static int minutesAfter(Date time, int benchmarkHour) {
        int hour = hourOf(time);
        int minute = minuteOf(time);
        if (hour > benchmarkHour) {
            return (hour - benchmarkHour) * 60 + minute;
        }
        if (hour == benchmarkHour) {
            return minute;
        }
        return 0;
    }

    /** 某时间点早于基准整点的分钟数，晚于或等于基准返回 0。 */
    private static int minutesBefore(Date time, int benchmarkHour) {
        int hour = hourOf(time);
        int minute = minuteOf(time);
        if (hour < benchmarkHour) {
            return (benchmarkHour - hour) * 60 - minute;
        }
        return 0;
    }

    private static int hourOf(Date time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(time);
        return calendar.get(Calendar.HOUR_OF_DAY);
    }

    private static int minuteOf(Date time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(time);
        return calendar.get(Calendar.MINUTE);
    }

    /**
     * 缺勤判定：上班与下班两次打卡**都**没有，才算缺勤。
     *
     * <p>原实现把该规则放在 createAttendance 里，而 clockIn/clockOut
     * 必然至少写入一个时间，故缺勤恒为 0。现在改为可被「过期补录」等场景显式复用。</p>
     */
    private Integer calculateIsAbsent(Date clockInTime, Date clockOutTime) {
        return (clockInTime == null && clockOutTime == null) ? ABSENT : NOT_ABSENT;
    }

    /**
     * 今日签到（上班打卡）。已存在今日记录则覆盖签到时间。
     */
    @Transactional
    public Long clockIn(Long userId, String location) {
        return clock(userId, location, true);
    }

    /**
     * 今日签退（下班打卡）。已存在今日记录则覆盖签退时间。
     */
    @Transactional
    public Long clockOut(Long userId, String location) {
        return clock(userId, location, false);
    }

    /**
     * 打卡统一入口。
     *
     * @param isClockIn {@code true} 上班打卡，{@code false} 下班打卡
     */
    private Long clock(Long userId, String location, boolean isClockIn) {
        if (userId == null) {
            throw BusinessException.badRequest("打卡必须指定员工");
        }

        Date now = new Date();
        AttendanceEntity existing = findEntityByUserAndDate(userId, now);

        if (existing == null) {
            AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
            req.setUserId(userId);
            req.setDate(today());
            if (isClockIn) {
                req.setClockInTime(now);
                req.setClockInLocation(location);
            } else {
                req.setClockOutTime(now);
                req.setClockOutLocation(location);
            }
            return createAttendance(req);
        }

        AttendanceDtos.UpdateAttendanceRequest req = new AttendanceDtos.UpdateAttendanceRequest();
        if (isClockIn) {
            req.setClockInTime(now);
            req.setClockInLocation(location);
        } else {
            req.setClockOutTime(now);
            req.setClockOutLocation(location);
        }
        updateAttendance(existing.getId(), req);
        return existing.getId();
    }
}
