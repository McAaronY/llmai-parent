package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.ProductionPlanEntity;
import com.yangyun.llmai.common.db.entity.mes.WorkOrderEntity;
import com.yangyun.llmai.common.db.mapper.mes.ProductionPlanMapper;
import com.yangyun.llmai.common.db.mapper.mes.WorkOrderMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.dto.ProductionPlanDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.Security;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 生产计划业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductionPlanService {

    /** 草稿。 */
    private static final String STATUS_DRAFT = "draft";
    /** 已批准。 */
    private static final String STATUS_APPROVED = "approved";
    /** 进行中。 */
    private static final String STATUS_IN_PROGRESS = "in_progress";
    /** 已完成。 */
    private static final String STATUS_COMPLETED = "completed";
    /** 已取消。 */
    private static final String STATUS_CANCELLED = "cancelled";

    /** 合法状态集合，拦截拼写错误导致的脏数据。 */
    private static final Set<String> VALID_STATUSES =
            Set.of(STATUS_DRAFT, STATUS_APPROVED, STATUS_IN_PROGRESS, STATUS_COMPLETED, STATUS_CANCELLED);

    /** 终态集合：进入后不可再迁移到其他状态。 */
    private static final Set<String> FINAL_STATUSES = Set.of(STATUS_COMPLETED, STATUS_CANCELLED);

    private final ProductionPlanMapper productionPlanMapper;
    private final WorkOrderMapper workOrderMapper;

    /**
     * 创建生产计划。
     *
     * @return 新建生产计划 ID
     */
    @Transactional
    public Long createProductionPlan(ProductionPlanDtos.CreateProductionPlanRequest req) {
        ProductionPlanEntity plan = new ProductionPlanEntity();
        plan.setPlanCode(req.getPlanCode());
        plan.setProductId(req.getProductId());
        plan.setProductName(req.getProductName());
        plan.setStartDate(req.getStartDate());
        plan.setEndDate(req.getEndDate());
        plan.setPlannedQuantity(req.getPlannedQuantity());
        plan.setStatus(STATUS_DRAFT); // 默认草稿
        plan.setRemark(req.getRemark());
        plan.setCreatedAt(new Date());
        plan.setUpdatedAt(new Date());
        plan.setPlannerId(req.getPlannerId());
        productionPlanMapper.insert(plan);
        log.info("[MES ProductionPlan] 创建生产计划 id={}", plan.getId());
        return plan.getId();
    }

    /**
     * 更新生产计划。
     */
    @Transactional
    public void updateProductionPlan(Long id, ProductionPlanDtos.UpdateProductionPlanRequest req) {
        ProductionPlanEntity plan = productionPlanMapper.selectById(id);
        if (plan == null) {
            throw BusinessException.notFound("生产计划不存在");
        }

        if (req.getPlanCode() != null) {
            plan.setPlanCode(req.getPlanCode());
        }
        if (req.getProductId() != null) {
            plan.setProductId(req.getProductId());
        }
        if (req.getProductName() != null) {
            plan.setProductName(req.getProductName());
        }
        if (req.getStartDate() != null) {
            plan.setStartDate(req.getStartDate());
        }
        if (req.getEndDate() != null) {
            plan.setEndDate(req.getEndDate());
        }
        if (req.getPlannedQuantity() != null) {
            plan.setPlannedQuantity(req.getPlannedQuantity());
        }
        if (req.getStatus() != null) {
            requireValidStatus(req.getStatus());
            requireAllowedStatusTransition(plan.getStatus(), req.getStatus());
            plan.setStatus(req.getStatus());
        }
        if (req.getRemark() != null) {
            plan.setRemark(req.getRemark());
        }
        plan.setUpdatedAt(new Date());
        productionPlanMapper.updateById(plan);
        log.info("[MES ProductionPlan] 更新生产计划 id={}", id);
    }

    /**
     * 删除生产计划。
     */
    @Transactional
    public void deleteProductionPlan(Long id) {
        ProductionPlanEntity plan = productionPlanMapper.selectById(id);
        if (plan == null) {
            throw BusinessException.notFound("生产计划不存在");
        }
        productionPlanMapper.deleteById(id);
        log.info("[MES ProductionPlan] 删除生产计划 id={}", id);
    }

    /**
     * 获取生产计划详情。
     */
    public ProductionPlanDtos.ProductionPlanResponse getProductionPlanById(Long id) {
        ProductionPlanEntity plan = productionPlanMapper.selectById(id);
        if (plan == null) {
            throw BusinessException.notFound("生产计划不存在");
        }
        return toResponse(plan);
    }

    /**
     * 分页查询生产计划列表（可过滤）。
     */
    public PageResult<ProductionPlanDtos.ProductionPlanResponse> listProductionPlans(
            int page, int pageSize,
            String status,
            Date startDateFrom,
            Date startDateTo,
            String productId) {

        LambdaQueryWrapper<ProductionPlanEntity> wrapper = new LambdaQueryWrapper<>();
        if (status != null) {
            wrapper.eq(ProductionPlanEntity::getStatus, status);
        }
        if (startDateFrom != null) {
            wrapper.ge(ProductionPlanEntity::getStartDate, startDateFrom);
        }
        if (startDateTo != null) {
            wrapper.le(ProductionPlanEntity::getStartDate, startDateTo);
        }
        if (productId != null) {
            wrapper.eq(ProductionPlanEntity::getProductId, productId);
        }
        wrapper.orderByDesc(ProductionPlanEntity::getCreatedAt);

        Page<ProductionPlanEntity> pageResult = productionPlanMapper.selectPage(
                new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)), wrapper);

        return PageQuery.toPageResult(pageResult, this::toResponse);
    }

    /**
     * 将实体转换为响应DTO。
     */
    private ProductionPlanDtos.ProductionPlanResponse toResponse(ProductionPlanEntity entity) {
        ProductionPlanDtos.ProductionPlanResponse resp = new ProductionPlanDtos.ProductionPlanResponse();
        resp.setId(entity.getId());
        resp.setPlanCode(entity.getPlanCode());
        resp.setProductId(entity.getProductId());
        resp.setProductName(entity.getProductName());
        resp.setStartDate(entity.getStartDate());
        resp.setEndDate(entity.getEndDate());
        resp.setPlannedQuantity(entity.getPlannedQuantity());
        resp.setActualQuantity(entity.getActualQuantity());
        resp.setStatus(entity.getStatus());
        resp.setPlannerId(entity.getPlannerId());
        resp.setApproverId(entity.getApproverId());
        resp.setRemark(entity.getRemark());
        resp.setCreatedAt(entity.getCreatedAt());
        resp.setUpdatedAt(entity.getUpdatedAt());
        return resp;
    }

    /**
     * 批准生产计划。
     */
    @Transactional
    public void approveProductionPlan(Long id, Long approverId) {
        ProductionPlanEntity plan = productionPlanMapper.selectById(id);
        if (plan == null) {
            throw BusinessException.notFound("生产计划不存在");
        }
        if (!STATUS_DRAFT.equals(plan.getStatus())) {
            throw BusinessException.badRequest("只能批准草稿状态的生产计划");
        }
        plan.setStatus(STATUS_APPROVED);
        plan.setApproverId(approverId);
        plan.setUpdatedAt(new Date());
        productionPlanMapper.updateById(plan);
        log.info("[MES ProductionPlan] 批准生产计划 id={}, 审批人={}", id, approverId);
    }

    /**
     * 开始执行生产计划。
     */
    @Transactional
    public void startProductionPlan(Long id) {
        ProductionPlanEntity plan = productionPlanMapper.selectById(id);
        if (plan == null) {
            throw BusinessException.notFound("生产计划不存在");
        }
        if (!STATUS_APPROVED.equals(plan.getStatus())) {
            throw BusinessException.badRequest("只能开始已批准的生产计划");
        }
        plan.setStatus(STATUS_IN_PROGRESS);
        plan.setUpdatedAt(new Date());
        productionPlanMapper.updateById(plan);
        log.info("[MES ProductionPlan] 开始执行生产计划 id={}", id);
    }

    /**
     * 完成生产计划。
     */
    @Transactional
    public void completeProductionPlan(Long id, Integer actualQuantity) {
        ProductionPlanEntity plan = productionPlanMapper.selectById(id);
        if (plan == null) {
            throw BusinessException.notFound("生产计划不存在");
        }
        if (!STATUS_IN_PROGRESS.equals(plan.getStatus())) {
            throw BusinessException.badRequest("只能完成进行中的生产计划");
        }
        int quantity = resolveActualQuantity(plan, actualQuantity);
        plan.setStatus(STATUS_COMPLETED);
        plan.setActualQuantity(quantity);
        plan.setUpdatedAt(new Date());
        productionPlanMapper.updateById(plan);
        log.info("[MES ProductionPlan] 完成生产计划 id={}, 实际产量={}", id, quantity);
    }

    /**
     * 确定计划的最终实际产量。
     *
     * <p>调用方显式传入时以人工值为准（允许修正与工单统计口径不一致的情况）；
     * 未传时按该计划下已完成工单的实际产量汇总，
     * 避免「计划实际产量」与「工单实际产量」两个来源长期互相矛盾。</p>
     */
    private int resolveActualQuantity(ProductionPlanEntity plan, Integer explicitQuantity) {
        if (explicitQuantity != null) {
            requireNonNegativeQuantity(explicitQuantity, "实际产量");
            return explicitQuantity;
        }
        List<WorkOrderEntity> orders = workOrderMapper.selectList(
                new LambdaQueryWrapper<WorkOrderEntity>()
                        .eq(WorkOrderEntity::getPlanId, plan.getId())
                        .eq(WorkOrderEntity::getStatus, "completed"));
        int sum = 0;
        for (WorkOrderEntity order : orders) {
            if (order.getActualQuantity() != null) {
                sum += order.getActualQuantity();
            }
        }
        return sum;
    }

    /**
     * 校验更新接口提交的状态迁移是否允许。
     *
     * <p>更新接口只承担「取消」这类无副作用的迁移；批准与完工涉及审批人、实际产量
     * 等字段写入，必须走专用操作接口，否则这些字段会静默缺失。</p>
     */
    private static void requireAllowedStatusTransition(String current, String target) {
        if (Objects.equals(current, target)) {
            return;
        }
        if (FINAL_STATUSES.contains(current)) {
            throw BusinessException.badRequest("生产计划已是终态 " + current + "，不能改为 " + target);
        }
        if (!STATUS_CANCELLED.equals(target)) {
            throw BusinessException.badRequest("更新接口只支持取消（status=cancelled），改为 " + target
                    + " 请调用对应的操作接口");
        }
    }

    /** 校验状态值是否在合法集合内。 */
    private static void requireValidStatus(String status) {
        if (!VALID_STATUSES.contains(status)) {
            throw BusinessException.badRequest("非法的生产计划状态：" + status);
        }
    }

    /** 校验数量非负。 */
    private static void requireNonNegativeQuantity(Integer quantity, String fieldName) {
        if (quantity == null || quantity < 0) {
            throw BusinessException.badRequest(fieldName + "必须为非负整数");
        }
    }
}
