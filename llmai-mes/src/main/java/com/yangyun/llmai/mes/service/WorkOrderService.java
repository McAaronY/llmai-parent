package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.mes.WorkOrderEntity;
import com.yangyun.llmai.common.db.mapper.mes.WorkOrderMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.dto.WorkOrderDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/** 工单业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkOrderService {

    private final WorkOrderMapper workOrderMapper;

    /**
     * 创建工单。
     *
     * @return 新建工单 ID
     */
    @Transactional
    public Long createWorkOrder(WorkOrderDtos.CreateWorkOrderRequest req) {
        WorkOrderEntity workOrder = new WorkOrderEntity();
        workOrder.setWorkOrderCode(req.getWorkOrderCode());
        workOrder.setPlanId(req.getPlanId());
        workOrder.setProductId(req.getProductId());
        workOrder.setProductName(req.getProductName());
        workOrder.setProcessId(req.getProcessId());
        workOrder.setProcessName(req.getProcessName());
        workOrder.setPlannedStartTime(req.getPlannedStartTime());
        workOrder.setPlannedEndTime(req.getPlannedEndTime());
        workOrder.setPlannedQuantity(req.getPlannedQuantity());
        workOrder.setWorkCenter(req.getWorkCenter());
        workOrder.setAssigneeId(req.getAssigneeId());
        workOrder.setRemark(req.getRemark());
        workOrder.setStatus("pending"); // 默认待排程
        workOrder.setCreatedAt(new Date());
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.insert(workOrder);
        log.info("[MES WorkOrder] 创建工单 id={}", workOrder.getId());
        return workOrder.getId();
    }

    /**
     * 更新工单。
     */
    @Transactional
    public void updateWorkOrder(Long id, WorkOrderDtos.UpdateWorkOrderRequest req) {
        WorkOrderEntity workOrder = workOrderMapper.selectById(id);
        if (workOrder == null) {
            throw BusinessException.notFound("工单不存在");
        }

        if (req.getWorkOrderCode() != null) {
            workOrder.setWorkOrderCode(req.getWorkOrderCode());
        }
        if (req.getPlanId() != null) {
            workOrder.setPlanId(req.getPlanId());
        }
        if (req.getProductId() != null) {
            workOrder.setProductId(req.getProductId());
        }
        if (req.getProductName() != null) {
            workOrder.setProductName(req.getProductName());
        }
        if (req.getProcessId() != null) {
            workOrder.setProcessId(req.getProcessId());
        }
        if (req.getProcessName() != null) {
            workOrder.setProcessName(req.getProcessName());
        }
        if (req.getPlannedStartTime() != null) {
            workOrder.setPlannedStartTime(req.getPlannedStartTime());
        }
        if (req.getPlannedEndTime() != null) {
            workOrder.setPlannedEndTime(req.getPlannedEndTime());
        }
        if (req.getActualStartTime() != null) {
            workOrder.setActualStartTime(req.getActualStartTime());
        }
        if (req.getActualEndTime() != null) {
            workOrder.setActualEndTime(req.getActualEndTime());
        }
        if (req.getPlannedQuantity() != null) {
            workOrder.setPlannedQuantity(req.getPlannedQuantity());
        }
        if (req.getActualQuantity() != null) {
            workOrder.setActualQuantity(req.getActualQuantity());
        }
        if (req.getDefectQuantity() != null) {
            workOrder.setDefectQuantity(req.getDefectQuantity());
        }
        if (req.getStatus() != null) {
            workOrder.setStatus(req.getStatus());
        }
        if (req.getWorkCenter() != null) {
            workOrder.setWorkCenter(req.getWorkCenter());
        }
        if (req.getAssigneeId() != null) {
            workOrder.setAssigneeId(req.getAssigneeId());
        }
        if (req.getRemark() != null) {
            workOrder.setRemark(req.getRemark());
        }
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 更新工单 id={}", id);
    }

    /**
     * 删除工单。
     */
    @Transactional
    public void deleteWorkOrder(Long id) {
        WorkOrderEntity workOrder = workOrderMapper.selectById(id);
        if (workOrder == null) {
            throw BusinessException.notFound("工单不存在");
        }
        workOrderMapper.deleteById(id);
        log.info("[MES WorkOrder] 删除工单 id={}", id);
    }

    /**
     * 获取工单详情。
     */
    public WorkOrderDtos.WorkOrderResponse getWorkOrderById(Long id) {
        WorkOrderEntity workOrder = workOrderMapper.selectById(id);
        if (workOrder == null) {
            throw BusinessException.notFound("工单不存在");
        }
        return toResponse(workOrder);
    }

    /**
     * 分页查询工单列表（可过滤）。
     */
    public WorkOrderDtos.PageResult<WorkOrderDtos.WorkOrderResponse> listWorkOrders(
            int page, int pageSize,
            Long planId,
            String status,
            String workCenter,
            Long assigneeId,
            Date plannedStartTimeFrom,
            Date plannedStartTimeTo) {
        
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(pageSize, 1), 100);
        
        LambdaQueryWrapper<WorkOrderEntity> wrapper = new LambdaQueryWrapper<>();
        if (planId != null) {
            wrapper.eq(WorkOrderEntity::getPlanId, planId);
        }
        if (status != null) {
            wrapper.eq(WorkOrderEntity::getStatus, status);
        }
        if (workCenter != null) {
            wrapper.eq(WorkOrderEntity::getWorkCenter, workCenter);
        }
        if (assigneeId != null) {
            wrapper.eq(WorkOrderEntity::getAssigneeId, assigneeId);
        }
        if (plannedStartTimeFrom != null) {
            wrapper.ge(WorkOrderEntity::getPlannedStartTime, plannedStartTimeFrom);
        }
        if (plannedStartTimeTo != null) {
            wrapper.le(WorkOrderEntity::getPlannedStartTime, plannedStartTimeTo);
        }
        wrapper.orderByDesc(WorkOrderEntity::getCreatedAt);
        
        Page<WorkOrderEntity> pageResult = workOrderMapper.selectPage(new Page<>(p, s), wrapper);
        
        WorkOrderDtos.PageResult<WorkOrderDtos.WorkOrderResponse> response = new WorkOrderDtos.PageResult<>();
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
    private WorkOrderDtos.WorkOrderResponse toResponse(WorkOrderEntity entity) {
        WorkOrderDtos.WorkOrderResponse resp = new WorkOrderDtos.WorkOrderResponse();
        resp.setId(entity.getId());
        resp.setWorkOrderCode(entity.getWorkOrderCode());
        resp.setPlanId(entity.getPlanId());
        resp.setProductId(entity.getProductId());
        resp.setProductName(entity.getProductName());
        resp.setProcessId(entity.getProcessId());
        resp.setProcessName(entity.getProcessName());
        resp.setPlannedStartTime(entity.getPlannedStartTime());
        resp.setPlannedEndTime(entity.getPlannedEndTime());
        resp.setActualStartTime(entity.getActualStartTime());
        resp.setActualEndTime(entity.getActualEndTime());
        resp.setPlannedQuantity(entity.getPlannedQuantity());
        resp.setActualQuantity(entity.getActualQuantity());
        resp.setDefectQuantity(entity.getDefectQuantity());
        resp.setStatus(entity.getStatus());
        resp.setWorkCenter(entity.getWorkCenter());
        resp.setAssigneeId(entity.getAssigneeId());
        resp.setRemark(entity.getRemark());
        resp.setCreatedAt(entity.getCreatedAt());
        resp.setUpdatedAt(entity.getUpdatedAt());
        return resp;
    }

    /**
     * 下达工单（变更状态为已下达）。
     */
    @Transactional
    public void releaseWorkOrder(Long id) {
        WorkOrderEntity workOrder = workOrderMapper.selectById(id);
        if (workOrder == null) {
            throw BusinessException.notFound("工单不存在");
        }
        if (!"pending".equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能下达待排程的工单");
        }
        workOrder.setStatus("released");
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 下达工单 id={}", id);
    }

    /**
     * 开始执行工单。
     */
    @Transactional
    public void startWorkOrder(Long id) {
        WorkOrderEntity workOrder = workOrderMapper.selectById(id);
        if (workOrder == null) {
            throw BusinessException.notFound("工单不存在");
        }
        if (!"released".equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能开始已下达的工单");
        }
        workOrder.setStatus("in_progress");
        workOrder.setActualStartTime(new Date());
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 开始执行工单 id={}", id);
    }

    /**
     * 暂停工单。
     */
    @Transactional
    public void pauseWorkOrder(Long id) {
        WorkOrderEntity workOrder = workOrderMapper.selectById(id);
        if (workOrder == null) {
            throw BusinessException.notFound("工单不存在");
        }
        if (!"in_progress".equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能暂停进行中的工单");
        }
        workOrder.setStatus("paused");
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 暂停工单 id={}", id);
    }

    /**
     * 完成工单。
     */
    @Transactional
    public void completeWorkOrder(Long id, Integer actualQuantity, Integer defectQuantity) {
        WorkOrderEntity workOrder = workOrderMapper.selectById(id);
        if (workOrder == null) {
            throw BusinessException.notFound("工单不存在");
        }
        if (!"in_progress".equals(workOrder.getStatus()) && !"paused".equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能完成进行中或暂停的工单");
        }
        workOrder.setStatus("completed");
        workOrder.setActualEndTime(new Date());
        workOrder.setActualQuantity(actualQuantity);
        workOrder.setDefectQuantity(defectQuantity);
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 完成工单 id={}, 实际产量={}, 不良品={}", id, actualQuantity, defectQuantity);
    }
}