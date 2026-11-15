package com.yangyun.llmai.oa.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.Date;

/** 考勤记录数据传输对象。 */
public class AttendanceDtos {

    @Data
    public static class CreateAttendanceRequest {
        @NotNull(message = "用户ID不能为空")
        private Long userId;

        @NotNull(message = "考勤日期不能为空")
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

        @Min(value = 0, message = "isLate 只能为 0 或 1")
        @Max(value = 1, message = "isLate 只能为 0 或 1")
        private Integer isLate;

        @Min(value = 0, message = "lateMinutes 不能为负数")
        private Integer lateMinutes;

        @Min(value = 0, message = "isEarlyLeave 只能为 0 或 1")
        @Max(value = 1, message = "isEarlyLeave 只能为 0 或 1")
        private Integer isEarlyLeave;

        @Min(value = 0, message = "earlyLeaveMinutes 不能为负数")
        private Integer earlyLeaveMinutes;

        @Min(value = 0, message = "isAbsent 只能为 0 或 1")
        @Max(value = 1, message = "isAbsent 只能为 0 或 1")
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
