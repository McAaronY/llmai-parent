package com.yangyun.llmai.oa.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.oa.AttendanceEntity;
import com.yangyun.llmai.common.db.mapper.oa.AttendanceMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.oa.dto.AttendanceDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/** 考勤记录业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttendanceService {

    private final AttendanceMapper attendanceMapper;

    /**
     * 创建考勤记录。
     *
     * @return 新建考勤记录 ID
     */
    @Transactional
    public Long createAttendance(AttendanceDtos.CreateAttendanceRequest req) {
        AttendanceEntity attendance = new AttendanceEntity();
        attendance.setUserId(req.getUserId());
        attendance.setDate(new Date());
        attendance.setClockInTime(req.getClockInTime());
        attendance.setClockOutTime(req.getClockOutTime());
        attendance.setClockInLocation(req.getClockInLocation());
        attendance.setClockOutLocation(req.getClockOutLocation());
        
        // 计算迟到、早退、旷工状态
        attendance.setIsLate(calculateIsLate(req.getClockInTime()));
        attendance.setLateMinutes(calculateLateMinutes(req.getClockInTime()));
        attendance.setIsEarlyLeave(calculateIsEarlyLeave(req.getClockOutTime()));
        attendance.setEarlyLeaveMinutes(calculateEarlyLeaveMinutes(req.getClockOutTime()));
        attendance.setIsAbsent(calculateIsAbsent(req.getClockInTime(), req.getClockOutTime()));
        
        attendance.setRemark(req.getRemark());
        attendance.setCreatedAt(new Date());
        attendance.setUpdatedAt(new Date());
        attendanceMapper.insert(attendance);
        log.info("[OA Attendance] 创建考勤记录 id={}", attendance.getId());
        return attendance.getId();
    }

    /**
     * 更新考勤记录。
     */
    @Transactional
    public void updateAttendance(Long id, AttendanceDtos.UpdateAttendanceRequest req) {
        AttendanceEntity attendance = attendanceMapper.selectById(id);
        if (attendance == null) {
            throw BusinessException.notFound("考勤记录不存在");
        }

        if (req.getClockInTime() != null) {
            attendance.setClockInTime(req.getClockInTime());
        }
        if (req.getClockOutTime() != null) {
            attendance.setClockOutTime(req.getClockOutTime());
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
        attendance.setUpdatedAt(new Date());
        attendanceMapper.updateById(attendance);
        log.info("[OA Attendance] 更新考勤记录 id={}", id);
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
    public AttendanceDtos.PageResult<AttendanceDtos.AttendanceResponse> listAttendances(
            int page, int pageSize,
            Long userId,
            Date dateFrom,
            Date dateTo) {
        
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(pageSize, 1), 100);
        
        LambdaQueryWrapper<AttendanceEntity> wrapper = new LambdaQueryWrapper<>();
        if (userId != null) {
            wrapper.eq(AttendanceEntity::getUserId, userId);
        }
        if (dateFrom != null) {
            wrapper.ge(AttendanceEntity::getDate, dateFrom);
        }
        if (dateTo != null) {
            wrapper.le(AttendanceEntity::getDate, dateTo);
        }
        wrapper.orderByDesc(AttendanceEntity::getDate);
        
        Page<AttendanceEntity> pageResult = attendanceMapper.selectPage(new Page<>(p, s), wrapper);
        
        AttendanceDtos.PageResult<AttendanceDtos.AttendanceResponse> response = new AttendanceDtos.PageResult<>();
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
    //  辅助方法：计算考勤状态
    // ============================================================

    private Integer calculateIsLate(Date clockInTime) {
        if (clockInTime == null) {
            return 0;
        }
        // 简化逻辑：假设上班时间为09:00
        // 实际应用中应从配置或用户班表中读取
        return clockInTime.getHours() > 9 || (clockInTime.getHours() == 9 && clockInTime.getMinutes() > 0) ? 1 : 0;
    }

    private Integer calculateLateMinutes(Date clockInTime) {
        if (clockInTime == null) {
            return 0;
        }
        // 简化逻辑：假设上班时间为09:00
        int hourDiff = clockInTime.getHours() - 9;
        int minuteDiff = clockInTime.getMinutes();
        if (hourDiff < 0) {
            return 0;
        }
        return hourDiff * 60 + minuteDiff;
    }

    private Integer calculateIsEarlyLeave(Date clockOutTime) {
        if (clockOutTime == null) {
            return 0;
        }
        // 简化逻辑：假设下班时间为18:00
        return clockOutTime.getHours() < 18 || (clockOutTime.getHours() == 18 && clockOutTime.getMinutes() < 0) ? 1 : 0;
    }

    private Integer calculateEarlyLeaveMinutes(Date clockOutTime) {
        if (clockOutTime == null) {
            return 0;
        }
        // 简化逻辑：假设下班时间为18:00
        int hourDiff = 18 - clockOutTime.getHours();
        int minuteDiff = 0 - clockOutTime.getMinutes();
        if (hourDiff < 0 && minuteDiff <= 0) {
            return 0;
        }
        return Math.max(0, hourDiff * 60 + minuteDiff);
    }

    private Integer calculateIsAbsent(Date clockInTime, Date clockOutTime) {
        // 简化逻辑：如果两次打卡都没有记录，则视为旷工
        return (clockInTime == null && clockOutTime == null) ? 1 : 0;
    }

    /**
     * 今日签到（上班打卡）。
     */
    @Transactional
    public Long clockIn(Long userId, String location) {
        Date today = new Date();
        // 设置为今日日期，时间清零
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTime(today);
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        Date todayDate = cal.getTime();

        // 查询今日是否已有考勤记录
        LambdaQueryWrapper<AttendanceEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AttendanceEntity::getUserId, userId);
        wrapper.eq(AttendanceEntity::getDate, todayDate);
        AttendanceEntity existing = attendanceMapper.selectOne(wrapper);
        
        if (existing == null) {
            // 创建新记录
            AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
            req.setUserId(userId);
            req.setDate(todayDate);
            req.setClockInTime(new Date());
            req.setClockInLocation(location);
            return createAttendance(req);
        } else {
            // 更新打卡时间
            AttendanceDtos.UpdateAttendanceRequest req = new AttendanceDtos.UpdateAttendanceRequest();
            req.setClockInTime(new Date());
            req.setClockInLocation(location);
            updateAttendance(existing.getId(), req);
            return existing.getId();
        }
    }

    /**
     * 今日签退（下班打卡）。
     */
    @Transactional
    public Long clockOut(Long userId, String location) {
        Date today = new Date();
        // 设置为今日日期，时间清零
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.setTime(today);
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        Date todayDate = cal.getTime();

        // 查询今日是否已有考勤记录
        LambdaQueryWrapper<AttendanceEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AttendanceEntity::getUserId, userId);
        wrapper.eq(AttendanceEntity::getDate, todayDate);
        AttendanceEntity existing = attendanceMapper.selectOne(wrapper);
        
        if (existing == null) {
            // 创建新记录（只有下班打卡）
            AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
            req.setUserId(userId);
            req.setDate(todayDate);
            req.setClockOutTime(new Date());
            req.setClockOutLocation(location);
            return createAttendance(req);
        } else {
            // 更新下班打卡时间
            AttendanceDtos.UpdateAttendanceRequest req = new AttendanceDtos.UpdateAttendanceRequest();
            req.setClockOutTime(new Date());
            req.setClockOutLocation(location);
            updateAttendance(existing.getId(), req);
            return existing.getId();
        }
    }
}