package com.yangyun.llmai.common.db.entity.oa;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 办公自动化 - 考勤记录表 oa_attendance。 */
@Data
@TableName("oa_attendance")
public class AttendanceEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户ID（关联 users.id）。 */
    private Long userId;

    /** 考勤日期（仅日期部分，不含时间）。 */
    private Date date;

    /** 上班打卡时间。 */
    private Date clockInTime;

    /** 下班打卡时间。 */
    private Date clockOutTime;

    /** 上班地点（可选，如GPS坐标或办公室名称）。 */
    private String clockInLocation;

    /** 下班地点（可选）。 */
    private String clockOutLocation;

    /** 是否迟到：0-否，1-是。 */
    private Integer isLate;

    /** 迟到分钟数。 */
    private Integer lateMinutes;

    /** 是否早退：0-否，1-是。 */
    private Integer isEarlyLeave;

    /** 早退分钟数。 */
    private Integer earlyLeaveMinutes;

    /** 是否旷工：0-否，1-是（未打卡或打卡时间不足）。 */
    private Integer isAbsent;

    /** 备注。 */
    private String remark;

    private Date createdAt;

    private Date updatedAt;
}