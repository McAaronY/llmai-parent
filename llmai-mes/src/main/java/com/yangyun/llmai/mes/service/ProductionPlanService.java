package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.mes.ProductionPlanEntity;
import com.yangyun.llmai.common.db.mapper.mes.ProductionPlanMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.dto.ProductionPlanDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/** 生产计划业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProductionPlanService {

    private final ProductionPlanMapper productionPlanMapper;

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
        plan.setStatus("draft"); // 默认草稿
        plan.setRemark(req.getRemark());
        plan.setCreatedAt(new Date());
        plan.setUpdatedAt(new Date());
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
    public ProductionPlanDtos.PageResult<ProductionPlanDtos.ProductionPlanResponse> listProductionPlans(
            int page, int pageSize,
            String status,
            Date startDateFrom,
            Date startDateTo,
            String productId) {
        
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(pageSize, 1), 100);
        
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
        
        Page<ProductionPlanEntity> pageResult = productionPlanMapper.selectPage(new Page<>(p, s), wrapper);
        
        ProductionPlanDtos.PageResult<ProductionPlanDtos.ProductionPlanResponse> response = new ProductionPlanDtos.PageResult<>();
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
        if (!"draft".equals(plan.getStatus())) {
            throw BusinessException.badRequest("只能批准草稿状态的生产计划");
        }
        plan.setStatus("approved");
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
        if (!"approved".equals(plan.getStatus())) {
            throw BusinessException.badRequest("只能开始已批准的生产计划");
        }
        plan.setStatus("in_progress");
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
        if (!"in_progress".equals(plan.getStatus())) {
            throw BusinessException.badRequest("只能完成进行中的生产计划");
        }
        plan.setStatus("completed");
        plan.setActualQuantity(actualQuantity);
        plan.setUpdatedAt(new Date());
        productionPlanMapper.updateById(plan);
        log.info("[MES ProductionPlan] 完成生产计划 id={}, 实际产量={}", id, actualQuantity);
    }
}