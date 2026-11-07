package com.yangyun.llmai.oa.dto;

import lombok.Data;

import java.util.Date;

/** 考勤记录数据传输对象。 */
public class AttendanceDtos {

    @Data
    public static class CreateAttendanceRequest {
        private Long userId;
        private Date date; // 仅日期部分
        private Date clockInTime;
        private Date clockOutTime;
        private String clockInLocation;
        private String clockOutLocation;
        private String remark;
    }

    @Data
    public static class UpdateAttendanceRequest {
        private Date clockInTime;
        private Date clockOutTime;
        private String clockInLocation;
        private String clockOutLocation;
        private Integer isLate;
        private Integer lateMinutes;
        private Integer isEarlyLeave;
        private Integer earlyLeaveMinutes;
        private Integer isAbsent;
        private String remark;
    }

    @Data
    public static class AttendanceResponse {
        private Long id;
        private Long userId;
        private Date date;
        private Date clockInTime;
        private Date clockOutTime;
        private String clockInLocation;
        private String clockOutLocation;
        private Integer isLate;
        private Integer lateMinutes;
        private Integer isEarlyLeave;
        private Integer earlyLeaveMinutes;
        private Integer isAbsent;
        private String remark;
        private Date createdAt;
        private Date updatedAt;
    }
}
