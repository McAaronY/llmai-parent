package com.yangyun.llmai.oa.service;

import com.yangyun.llmai.common.db.entity.oa.AttendanceEntity;
import com.yangyun.llmai.common.db.mapper.oa.AttendanceMapper;
import com.yangyun.llmai.oa.dto.AttendanceDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Calendar;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

/**
 * {@link AttendanceService} 单元测试。
 *
 * <p>使用 Mockito 独立验证业务规则，不启动 Spring 容器、不连数据库。</p>
 */
@ExtendWith(MockitoExtension.class)
class AttendanceServiceTest {

    @Mock
    private AttendanceMapper attendanceMapper;

    @InjectMocks
    private AttendanceService attendanceService;

    /** 构造指定时分的时间，秒与毫秒为 0。 */
    private static Date timeAt(int hour, int minute) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, hour);
        calendar.set(Calendar.MINUTE, minute);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTime();
    }

    /** 取日期里的时。 */
    private static int hourOf(Date date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        return calendar.get(Calendar.HOUR_OF_DAY);
    }

    /** 取日期里的分。 */
    private static int minuteOf(Date date) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTime(date);
        return calendar.get(Calendar.MINUTE);
    }

    /** 抓取最近一次 insert 的实体。 */
    private AttendanceEntity captureInserted() {
        ArgumentCaptor<AttendanceEntity> captor = ArgumentCaptor.forClass(AttendanceEntity.class);
        verify(attendanceMapper).insert(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("创建考勤记录：日期归零到当天 00:00:00")
    void createAttendanceTruncatesDateToMidnight() {
        AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
        req.setUserId(1L);
        req.setDate(timeAt(15, 42));
        req.setClockInTime(timeAt(9, 0));

        attendanceService.createAttendance(req);

        AttendanceEntity saved = captureInserted();
        assertThat(hourOf(saved.getDate())).isZero();
        assertThat(minuteOf(saved.getDate())).isZero();
        assertThat(saved.getUserId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("创建考勤记录：请求未给日期时默认使用今天零点")
    void createAttendanceDefaultsToTodayWhenDateAbsent() {
        AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
        req.setUserId(2L);
        req.setClockInTime(timeAt(9, 0));

        attendanceService.createAttendance(req);

        AttendanceEntity saved = captureInserted();
        Calendar expected = Calendar.getInstance();
        expected.set(Calendar.HOUR_OF_DAY, 0);
        expected.set(Calendar.MINUTE, 0);
        expected.set(Calendar.SECOND, 0);
        expected.set(Calendar.MILLISECOND, 0);
        assertThat(saved.getDate()).isEqualTo(expected.getTime());
    }

    @Test
    @DisplayName("创建考勤记录：09:30 上班判定迟到 30 分钟")
    void createAttendanceMarksLate() {
        AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
        req.setUserId(3L);
        req.setClockInTime(timeAt(9, 30));
        req.setClockOutTime(timeAt(18, 0));

        attendanceService.createAttendance(req);

        AttendanceEntity saved = captureInserted();
        assertThat(saved.getIsLate()).isEqualTo(1);
        assertThat(saved.getLateMinutes()).isEqualTo(30);
        assertThat(saved.getIsEarlyLeave()).isZero();
        assertThat(saved.getEarlyLeaveMinutes()).isZero();
        assertThat(saved.getIsAbsent()).isZero();
    }

    @Test
    @DisplayName("创建考勤记录：08:55 正常上班，17:00 下班判定早退 60 分钟")
    void createAttendanceMarksEarlyLeave() {
        AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
        req.setUserId(4L);
        req.setClockInTime(timeAt(8, 55));
        req.setClockOutTime(timeAt(17, 0));

        attendanceService.createAttendance(req);

        AttendanceEntity saved = captureInserted();
        assertThat(saved.getIsLate()).isZero();
        assertThat(saved.getLateMinutes()).isZero();
        assertThat(saved.getIsEarlyLeave()).isEqualTo(1);
        assertThat(saved.getEarlyLeaveMinutes()).isEqualTo(60);
    }

    @Test
    @DisplayName("创建考勤记录：两次打卡都为空才判定缺勤")
    void createAttendanceMarksAbsentOnlyWhenBothMissing() {
        AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
        req.setUserId(5L);

        attendanceService.createAttendance(req);

        assertThat(captureInserted().getIsAbsent()).isEqualTo(1);
    }

    @Test
    @DisplayName("创建考勤记录：只打了上班卡不算缺勤")
    void createAttendanceIsNotAbsentWhenOnlyClockIn() {
        AttendanceDtos.CreateAttendanceRequest req = new AttendanceDtos.CreateAttendanceRequest();
        req.setUserId(6L);
        req.setClockInTime(timeAt(9, 0));

        attendanceService.createAttendance(req);

        assertThat(captureInserted().getIsAbsent()).isZero();
    }
}
