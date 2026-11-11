package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.WorkOrderEntity;
import com.yangyun.llmai.common.db.mapper.mes.ProductionPlanMapper;
import com.yangyun.llmai.common.db.mapper.mes.WorkOrderMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.dto.WorkOrderDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.Objects;
import java.util.Set;

/** 工单业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkOrderService {

    /** 待排程。 */
    private static final String STATUS_PENDING = "pending";
    /** 已下达。 */
    private static final String STATUS_RELEASED = "released";
    /** 进行中。 */
    private static final String STATUS_IN_PROGRESS = "in_progress";
    /** 已暂停。 */
    private static final String STATUS_PAUSED = "paused";
    /** 已完成。 */
    private static final String STATUS_COMPLETED = "completed";

    /** 已取消。 */
    private static final String STATUS_CANCELLED = "cancelled";

    /** 合法状态集合，拦截拼写错误导致的脏数据。 */
    private static final Set<String> VALID_STATUSES =
            Set.of(STATUS_PENDING, STATUS_RELEASED, STATUS_IN_PROGRESS, STATUS_PAUSED,
                    STATUS_COMPLETED, STATUS_CANCELLED);

    /** 终态集合：进入后不可再迁移到其他状态。 */
    private static final Set<String> FINAL_STATUSES = Set.of(STATUS_COMPLETED, STATUS_CANCELLED);

    private final WorkOrderMapper workOrderMapper;
    private final ProductionPlanMapper productionPlanMapper;

    /**
     * 创建工单。
     *
     * @return 新建工单 ID
     */
    @Transactional
    public Long createWorkOrder(WorkOrderDtos.CreateWorkOrderRequest req) {
        requirePlanExists(req.getPlanId());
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
        workOrder.setStatus(STATUS_PENDING); // 默认待排程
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
            requireValidStatus(req.getStatus());
            requireAllowedStatusTransition(workOrder.getStatus(), req.getStatus());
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
    public PageResult<WorkOrderDtos.WorkOrderResponse> listWorkOrders(
            int page, int pageSize,
            Long planId,
            String status,
            String workCenter,
            Long assigneeId,
            Date plannedStartTimeFrom,
            Date plannedStartTimeTo) {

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

        Page<WorkOrderEntity> pageResult = workOrderMapper.selectPage(
                new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)), wrapper);

        return PageQuery.toPageResult(pageResult, this::toResponse);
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
        WorkOrderEntity workOrder = requireWorkOrder(id);
        if (!STATUS_PENDING.equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能下达待排程的工单");
        }
        workOrder.setStatus(STATUS_RELEASED);
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 下达工单 id={}", id);
    }

    /**
     * 开始执行工单。
     */
    @Transactional
    public void startWorkOrder(Long id) {
        WorkOrderEntity workOrder = requireWorkOrder(id);
        if (!STATUS_RELEASED.equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能开始已下达的工单");
        }
        workOrder.setStatus(STATUS_IN_PROGRESS);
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
        WorkOrderEntity workOrder = requireWorkOrder(id);
        if (!STATUS_IN_PROGRESS.equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能暂停进行中的工单");
        }
        workOrder.setStatus(STATUS_PAUSED);
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 暂停工单 id={}", id);
    }

    /**
     * 恢复工单：暂停 → 进行中。
     *
     * <p>{@code actualStartTime} 仅在首次开始时写入，恢复不覆盖，以保证工时统计的开工时刻不变。</p>
     */
    @Transactional
    public void resumeWorkOrder(Long id) {
        WorkOrderEntity workOrder = requireWorkOrder(id);
        if (!STATUS_PAUSED.equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能恢复已暂停的工单");
        }
        workOrder.setStatus(STATUS_IN_PROGRESS);
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 恢复工单 id={}", id);
    }

    /**
     * 完成工单。
     *
     * @param actualQuantity 实际产出数量，必须为非负数
     * @param defectQuantity 不良品数量，必须为非负数且不超过实际产出
     */
    @Transactional
    public void completeWorkOrder(Long id, Integer actualQuantity, Integer defectQuantity) {
        WorkOrderEntity workOrder = requireWorkOrder(id);
        if (!STATUS_IN_PROGRESS.equals(workOrder.getStatus()) && !STATUS_PAUSED.equals(workOrder.getStatus())) {
            throw BusinessException.badRequest("只能完成进行中或暂停的工单");
        }
        requireQuantity(actualQuantity, "实际产量");
        requireQuantity(defectQuantity, "不良品数量");
        if (defectQuantity > actualQuantity) {
            throw BusinessException.badRequest("不良品数量不能大于实际产量");
        }
        workOrder.setStatus(STATUS_COMPLETED);
        workOrder.setActualEndTime(new Date());
        workOrder.setActualQuantity(actualQuantity);
        workOrder.setDefectQuantity(defectQuantity);
        workOrder.setUpdatedAt(new Date());
        workOrderMapper.updateById(workOrder);
        log.info("[MES WorkOrder] 完成工单 id={}, 实际产量={}, 不良品={}", id, actualQuantity, defectQuantity);
    }

    /**
     * 按 ID 查询工单，不存在则抛 404。
     */
    private WorkOrderEntity requireWorkOrder(Long id) {
        WorkOrderEntity workOrder = workOrderMapper.selectById(id);
        if (workOrder == null) {
            throw BusinessException.notFound("工单不存在");
        }
        return workOrder;
    }

    /**
     * 校验工单归属的生产计划存在。
     *
     * <p>表上无外键约束，不挡会出现指向不存在计划的孤儿工单，
     * 后续按计划汇总产量时直接漏算。</p>
     */
    private void requirePlanExists(Long planId) {
        if (planId == null) {
            return;
        }
        if (productionPlanMapper.selectById(planId) == null) {
            throw BusinessException.badRequest("生产计划不存在：" + planId);
        }
    }

    /**
     * 校验更新接口提交的状态迁移是否允许。
     *
     * <p>工单的 released / in_progress / paused / completed 都是专用接口负责的迁移，
     * 这些接口除了写状态还要写时间戳，绕过会导致工时统计断档。更新接口只保留「取消」。</p>
     */
    private static void requireAllowedStatusTransition(String current, String target) {
        if (Objects.equals(current, target)) {
            return;
        }
        if (FINAL_STATUSES.contains(current)) {
            throw BusinessException.badRequest("工单已是终态 " + current + "，不能改为 " + target);
        }
        if (!STATUS_CANCELLED.equals(target)) {
            throw BusinessException.badRequest("更新接口只支持取消（status=cancelled），改为 " + target
                    + " 请调用对应的操作接口");
        }
    }

    /** 校验状态值是否在合法集合内。 */
    private static void requireValidStatus(String status) {
        if (!VALID_STATUSES.contains(status)) {
            throw BusinessException.badRequest("非法的工单状态：" + status);
        }
    }

    /** 校验数量为非负整数。 */
    private static void requireQuantity(Integer quantity, String fieldName) {
        if (quantity == null || quantity < 0) {
            throw BusinessException.badRequest(fieldName + "必须为非负整数");
        }
    }
}
