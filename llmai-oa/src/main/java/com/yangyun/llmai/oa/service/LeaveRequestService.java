package com.yangyun.llmai.oa.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.oa.LeaveRequestEntity;
import com.yangyun.llmai.common.db.mapper.oa.LeaveRequestMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.oa.dto.LeaveRequestDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/** 请假申请业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LeaveRequestService {

    private final LeaveRequestMapper leaveRequestMapper;

    /**
     * 创建请假申请。
     *
     * @return 新建请假申请 ID
     */
    @Transactional
    public Long createLeaveRequest(LeaveRequestDtos.CreateLeaveRequestRequest req) {
        LeaveRequestEntity leaveRequest = new LeaveRequestEntity();
        leaveRequest.setApplicantId(req.getApplicantId());
        leaveRequest.setLeaveType(req.getLeaveType());
        leaveRequest.setStartTime(req.getStartTime());
        leaveRequest.setEndTime(req.getEndTime());
        leaveRequest.setDays(req.getDays());
        leaveRequest.setReason(req.getReason());
        leaveRequest.setStatus("pending"); // 默认待审批
        leaveRequest.setCreatedAt(new Date());
        leaveRequest.setUpdatedAt(new Date());
        leaveRequestMapper.insert(leaveRequest);
        log.info("[OA LeaveRequest] 创建请假申请 id={}", leaveRequest.getId());
        return leaveRequest.getId();
    }

    /**
     * 更新请假申请。
     */
    @Transactional
    public void updateLeaveRequest(Long id, LeaveRequestDtos.UpdateLeaveRequestRequest req) {
        LeaveRequestEntity leaveRequest = leaveRequestMapper.selectById(id);
        if (leaveRequest == null) {
            throw BusinessException.notFound("请假申请不存在");
        }

        if (req.getLeaveType() != null) {
            leaveRequest.setLeaveType(req.getLeaveType());
        }
        if (req.getStartTime() != null) {
            leaveRequest.setStartTime(req.getStartTime());
        }
        if (req.getEndTime() != null) {
            leaveRequest.setEndTime(req.getEndTime());
        }
        if (req.getDays() != null) {
            leaveRequest.setDays(req.getDays());
        }
        if (req.getReason() != null) {
            leaveRequest.setReason(req.getReason());
        }
        if (req.getStatus() != null) {
            leaveRequest.setStatus(req.getStatus());
            if ("approved".equalsIgnoreCase(req.getStatus()) || "rejected".equalsIgnoreCase(req.getStatus())) {
                leaveRequest.setApproveTime(new Date());
            }
        }
        if (req.getApprovalComment() != null) {
            leaveRequest.setApprovalComment(req.getApprovalComment());
        }
        leaveRequest.setUpdatedAt(new Date());
        leaveRequestMapper.updateById(leaveRequest);
        log.info("[OA LeaveRequest] 更新请假申请 id={}", id);
    }

    /**
     * 删除请假申请。
     */
    @Transactional
    public void deleteLeaveRequest(Long id) {
        LeaveRequestEntity leaveRequest = leaveRequestMapper.selectById(id);
        if (leaveRequest == null) {
            throw BusinessException.notFound("请假申请不存在");
        }
        leaveRequestMapper.deleteById(id);
        log.info("[OA LeaveRequest] 删除请假申请 id={}", id);
    }

    /**
     * 获取请假申请详情。
     */
    public LeaveRequestDtos.LeaveRequestResponse getLeaveRequestById(Long id) {
        LeaveRequestEntity leaveRequest = leaveRequestMapper.selectById(id);
        if (leaveRequest == null) {
            throw BusinessException.notFound("请假申请不存在");
        }
        return toResponse(leaveRequest);
    }

    /**
     * 分页查询请假申请列表（可过滤）。
     */
    public LeaveRequestDtos.PageResult<LeaveRequestDtos.LeaveRequestResponse> listLeaveRequests(
            int page, int pageSize,
            Long applicantId,
            String status,
            Date startTimeFrom,
            Date startTimeTo) {
        
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(pageSize, 1), 100);
        
        LambdaQueryWrapper<LeaveRequestEntity> wrapper = new LambdaQueryWrapper<>();
        if (applicantId != null) {
            wrapper.eq(LeaveRequestEntity::getApplicantId, applicantId);
        }
        if (status != null) {
            wrapper.eq(LeaveRequestEntity::getStatus, status);
        }
        if (startTimeFrom != null) {
            wrapper.ge(LeaveRequestEntity::getStartTime, startTimeFrom);
        }
        if (startTimeTo != null) {
            wrapper.le(LeaveRequestEntity::getStartTime, startTimeTo);
        }
        wrapper.orderByDesc(LeaveRequestEntity::getCreatedAt);
        
        Page<LeaveRequestEntity> pageResult = leaveRequestMapper.selectPage(new Page<>(p, s), wrapper);
        
        LeaveRequestDtos.PageResult<LeaveRequestDtos.LeaveRequestResponse> response = new LeaveRequestDtos.PageResult<>();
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
    private LeaveRequestDtos.LeaveRequestResponse toResponse(LeaveRequestEntity entity) {
        LeaveRequestDtos.LeaveRequestResponse resp = new LeaveRequestDtos.LeaveRequestResponse();
        resp.setId(entity.getId());
        resp.setApplicantId(entity.getApplicantId());
        resp.setLeaveType(entity.getLeaveType());
        resp.setStartTime(entity.getStartTime());
        resp.setEndTime(entity.getEndTime());
        resp.setDays(entity.getDays());
        resp.setReason(entity.getReason());
        resp.setStatus(entity.getStatus());
        resp.setApproverId(entity.getApproverId());
        resp.setApproveTime(entity.getApproveTime());
        resp.setApprovalComment(entity.getApprovalComment());
        resp.setCreatedAt(entity.getCreatedAt());
        resp.setUpdatedAt(entity.getUpdatedAt());
        return resp;
    }

    /**
     * 批准请假申请。
     */
    @Transactional
    public void approveLeaveRequest(Long id, Long approverId, String comment) {
        LeaveRequestEntity leaveRequest = leaveRequestMapper.selectById(id);
        if (leaveRequest == null) {
            throw BusinessException.notFound("请假申请不存在");
        }
        if (!"pending".equals(leaveRequest.getStatus())) {
            throw BusinessException.badRequest("只能批准待审批的请假申请");
        }
        leaveRequest.setStatus("approved");
        leaveRequest.setApproverId(approverId);
        leaveRequest.setApproveTime(new Date());
        leaveRequest.setApprovalComment(comment);
        leaveRequest.setUpdatedAt(new Date());
        leaveRequestMapper.updateById(leaveRequest);
        log.info("[OA LeaveRequest] 批准请假申请 id={}, 审批人={}", id, approverId);
    }

    /**
     * 拒绝请假申请。
     */
    @Transactional
    public void rejectLeaveRequest(Long id, Long approverId, String comment) {
        LeaveRequestEntity leaveRequest = leaveRequestMapper.selectById(id);
        if (leaveRequest == null) {
            throw BusinessException.notFound("请假申请不存在");
        }
        if (!"pending".equals(leaveRequest.getStatus())) {
            throw BusinessException.badRequest("只能拒绝待审批的请假申请");
        }
        leaveRequest.setStatus("rejected");
        leaveRequest.setApproverId(approverId);
        leaveRequest.setApproveTime(new Date());
        leaveRequest.setApprovalComment(comment);
        leaveRequest.setUpdatedAt(new Date());
        leaveRequestMapper.updateById(leaveRequest);
        log.info("[OA LeaveRequest] 拒绝请假申请 id={}, 审批人={}", id, approverId);
    }
}