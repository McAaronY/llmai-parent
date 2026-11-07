package com.yangyun.llmai.oa.service;

import com.yangyun.llmai.common.db.entity.oa.LeaveRequestEntity;
import com.yangyun.llmai.common.db.mapper.oa.LeaveRequestMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.oa.dto.LeaveRequestDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link LeaveRequestService} 单元测试。
 *
 * <p>重点覆盖审批状态机：只有 pending 可被批准或拒绝，
 * 终态不可通过通用更新接口回退。</p>
 */
@ExtendWith(MockitoExtension.class)
class LeaveRequestServiceTest {

    private static final Long ID = 1L;
    private static final Long APPLICANT_ID = 10L;
    private static final Long APPROVER_ID = 99L;

    @Mock
    private LeaveRequestMapper leaveRequestMapper;

    @InjectMocks
    private LeaveRequestService leaveRequestService;

    /** 构造指定状态的请假申请。 */
    private static LeaveRequestEntity entityOf(String status) {
        LeaveRequestEntity entity = new LeaveRequestEntity();
        entity.setId(ID);
        entity.setApplicantId(APPLICANT_ID);
        entity.setLeaveType("sick");
        entity.setStatus(status);
        return entity;
    }

    /** 抓取最近一次 insert 的实体。 */
    private LeaveRequestEntity captureInserted() {
        ArgumentCaptor<LeaveRequestEntity> captor = ArgumentCaptor.forClass(LeaveRequestEntity.class);
        verify(leaveRequestMapper).insert(captor.capture());
        return captor.getValue();
    }

    /** 抓取最近一次 updateById 的实体。 */
    private LeaveRequestEntity captureUpdated() {
        ArgumentCaptor<LeaveRequestEntity> captor = ArgumentCaptor.forClass(LeaveRequestEntity.class);
        verify(leaveRequestMapper).updateById(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("创建请假申请：初始状态为 pending")
    void createDefaultsToPending() {
        LeaveRequestDtos.CreateLeaveRequestRequest req = new LeaveRequestDtos.CreateLeaveRequestRequest();
        req.setApplicantId(APPLICANT_ID);
        req.setLeaveType("sick");
        req.setDays(1.0);

        leaveRequestService.createLeaveRequest(req);

        assertThat(captureInserted().getStatus()).isEqualTo("pending");
    }

    @Test
    @DisplayName("批准：pending 变为 approved，并写入审批人、时间与意见")
    void approvePending() {
        when(leaveRequestMapper.selectById(ID)).thenReturn(entityOf("pending"));

        leaveRequestService.approveLeaveRequest(ID, APPROVER_ID, "同意");

        LeaveRequestEntity saved = captureUpdated();
        assertThat(saved.getStatus()).isEqualTo("approved");
        assertThat(saved.getApproverId()).isEqualTo(APPROVER_ID);
        assertThat(saved.getApproveTime()).isNotNull();
        assertThat(saved.getApprovalComment()).isEqualTo("同意");
    }

    @Test
    @DisplayName("拒绝：pending 变为 rejected")
    void rejectPending() {
        when(leaveRequestMapper.selectById(ID)).thenReturn(entityOf("pending"));

        leaveRequestService.rejectLeaveRequest(ID, APPROVER_ID, "材料不全");

        assertThat(captureUpdated().getStatus()).isEqualTo("rejected");
    }

    @Test
    @DisplayName("批准：已批准的申请不能再次批准，抛 400 且不写库")
    void approveAlreadyApprovedRejected() {
        when(leaveRequestMapper.selectById(ID)).thenReturn(entityOf("approved"));

        assertThatThrownBy(() -> leaveRequestService.approveLeaveRequest(ID, APPROVER_ID, "同意"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("待审批");

        verify(leaveRequestMapper, never()).updateById(any(LeaveRequestEntity.class));
    }

    @Test
    @DisplayName("拒绝：已拒绝的申请不能再次拒绝，抛 400 且不写库")
    void rejectAlreadyRejectedRejected() {
        when(leaveRequestMapper.selectById(ID)).thenReturn(entityOf("rejected"));

        assertThatThrownBy(() -> leaveRequestService.rejectLeaveRequest(ID, APPROVER_ID, "再拒一次"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("待审批");

        verify(leaveRequestMapper, never()).updateById(any(LeaveRequestEntity.class));
    }

    @Test
    @DisplayName("更新：非法状态值被拦截，抛 400 且不写库")
    void updateRejectsIllegalStatus() {
        when(leaveRequestMapper.selectById(ID)).thenReturn(entityOf("pending"));

        LeaveRequestDtos.UpdateLeaveRequestRequest req = new LeaveRequestDtos.UpdateLeaveRequestRequest();
        req.setStatus("whatever");

        assertThatThrownBy(() -> leaveRequestService.updateLeaveRequest(ID, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非法请假状态");

        verify(leaveRequestMapper, never()).updateById(any(LeaveRequestEntity.class));
    }

    @Test
    @DisplayName("更新：终态不能改回其他状态")
    void updateRejectsStatusRollbackFromFinalState() {
        when(leaveRequestMapper.selectById(ID)).thenReturn(entityOf("approved"));

        LeaveRequestDtos.UpdateLeaveRequestRequest req = new LeaveRequestDtos.UpdateLeaveRequestRequest();
        req.setStatus("pending");

        assertThatThrownBy(() -> leaveRequestService.updateLeaveRequest(ID, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不可再变更");

        verify(leaveRequestMapper, never()).updateById(any(LeaveRequestEntity.class));
    }

    @Test
    @DisplayName("更新：终态下重复提交同一状态属于幂等，允许通过")
    void updateAllowsIdempotentFinalStatus() {
        when(leaveRequestMapper.selectById(ID)).thenReturn(entityOf("approved"));

        LeaveRequestDtos.UpdateLeaveRequestRequest req = new LeaveRequestDtos.UpdateLeaveRequestRequest();
        req.setStatus("approved");
        req.setApprovalComment("补充说明");

        leaveRequestService.updateLeaveRequest(ID, req);

        LeaveRequestEntity saved = captureUpdated();
        assertThat(saved.getStatus()).isEqualTo("approved");
        assertThat(saved.getApprovalComment()).isEqualTo("补充说明");
    }

    @Test
    @DisplayName("更新：不存在的申请抛 404")
    void updateMissingThrowsNotFound() {
        when(leaveRequestMapper.selectById(ID)).thenReturn(null);

        assertThatThrownBy(() -> leaveRequestService.updateLeaveRequest(ID,
                new LeaveRequestDtos.UpdateLeaveRequestRequest()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不存在");
    }
}
