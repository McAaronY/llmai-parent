package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.mes.QualityInspectionEntity;
import com.yangyun.llmai.common.db.mapper.mes.QualityInspectionMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.dto.QualityInspectionDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;

/** 质量检验业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QualityInspectionService {

    private final QualityInspectionMapper qualityInspectionMapper;

    /**
     * 创建质量检验记录。
     *
     * @return 新建质量检验记录 ID
     */
    @Transactional
    public Long createQualityInspection(QualityInspectionDtos.CreateQualityInspectionRequest req) {
        QualityInspectionEntity inspection = new QualityInspectionEntity();
        inspection.setInspectionBatchNo(req.getInspectionBatchNo());
        inspection.setWorkOrderId(req.getWorkOrderId());
        inspection.setProductId(req.getProductId());
        inspection.setInspectionItem(req.getInspectionItem());
        inspection.setInspectionStandard(req.getInspectionStandard());
        inspection.setInspectionQuantity(req.getInspectionQuantity());
        inspection.setQualifiedQuantity(0); // 初始为0
        inspection.setUnqualifiedQuantity(0); // 初始为0
        inspection.setResult("pending"); // 初始为待检验
        inspection.setInspectionDate(new Date());
        inspection.setCreatedAt(new Date());
        inspection.setUpdatedAt(new Date());
        qualityInspectionMapper.insert(inspection);
        log.info("[MES QualityInspection] 创建质量检验记录 id={}", inspection.getId());
        return inspection.getId();
    }

    /**
     * 更新质量检验记录。
     */
    @Transactional
    public void updateQualityInspection(Long id, QualityInspectionDtos.UpdateQualityInspectionRequest req) {
        QualityInspectionEntity inspection = qualityInspectionMapper.selectById(id);
        if (inspection == null) {
            throw BusinessException.notFound("质量检验记录不存在");
        }

        if (req.getInspectionBatchNo() != null) {
            inspection.setInspectionBatchNo(req.getInspectionBatchNo());
        }
        if (req.getWorkOrderId() != null) {
            inspection.setWorkOrderId(req.getWorkOrderId());
        }
        if (req.getProductId() != null) {
            inspection.setProductId(req.getProductId());
        }
        if (req.getInspectionItem() != null) {
            inspection.setInspectionItem(req.getInspectionItem());
        }
        if (req.getInspectionStandard() != null) {
            inspection.setInspectionStandard(req.getInspectionStandard());
        }
        if (req.getInspectionQuantity() != null) {
            inspection.setInspectionQuantity(req.getInspectionQuantity());
        }
        if (req.getQualifiedQuantity() != null) {
            inspection.setQualifiedQuantity(req.getQualifiedQuantity());
        }
        if (req.getUnqualifiedQuantity() != null) {
            inspection.setUnqualifiedQuantity(req.getUnqualifiedQuantity());
        }
        if (req.getResult() != null) {
            inspection.setResult(req.getResult());
        }
        if (req.getInspectorId() != null) {
            inspection.setInspectorId(req.getInspectorId());
        }
        if (req.getInspectionDate() != null) {
            inspection.setInspectionDate(req.getInspectionDate());
        }
        if (req.getDefectDescription() != null) {
            inspection.setDefectDescription(req.getDefectDescription());
        }
        if (req.getHandlingAdvice() != null) {
            inspection.setHandlingAdvice(req.getHandlingAdvice());
        }
        inspection.setUpdatedAt(new Date());
        qualityInspectionMapper.updateById(inspection);
        log.info("[MES QualityInspection] 更新质量检验记录 id={}", id);
    }

    /**
     * 删除质量检验记录。
     */
    @Transactional
    public void deleteQualityInspection(Long id) {
        QualityInspectionEntity inspection = qualityInspectionMapper.selectById(id);
        if (inspection == null) {
            throw BusinessException.notFound("质量检验记录不存在");
        }
        qualityInspectionMapper.deleteById(id);
        log.info("[MES QualityInspection] 删除质量检验记录 id={}", id);
    }

    /**
     * 获取质量检验记录详情。
     */
    public QualityInspectionDtos.QualityInspectionResponse getQualityInspectionById(Long id) {
        QualityInspectionEntity inspection = qualityInspectionMapper.selectById(id);
        if (inspection == null) {
            throw BusinessException.notFound("质量检验记录不存在");
        }
        return toResponse(inspection);
    }

    /**
     * 分页查询质量检验记录列表（可过滤）。
     */
    public QualityInspectionDtos.PageResult<QualityInspectionDtos.QualityInspectionResponse> listQualityInspections(
            int page, int pageSize,
            Long workOrderId,
            String result,
            Date inspectionDateFrom,
            Date inspectionDateTo) {
        
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(pageSize, 1), 100);
        
        LambdaQueryWrapper<QualityInspectionEntity> wrapper = new LambdaQueryWrapper<>();
        if (workOrderId != null) {
            wrapper.eq(QualityInspectionEntity::getWorkOrderId, workOrderId);
        }
        if (result != null) {
            wrapper.eq(QualityInspectionEntity::getResult, result);
        }
        if (inspectionDateFrom != null) {
            wrapper.ge(QualityInspectionEntity::getInspectionDate, inspectionDateFrom);
        }
        if (inspectionDateTo != null) {
            wrapper.le(QualityInspectionEntity::getInspectionDate, inspectionDateTo);
        }
        wrapper.orderByDesc(QualityInspectionEntity::getCreatedAt);
        
        Page<QualityInspectionEntity> pageResult = qualityInspectionMapper.selectPage(new Page<>(p, s), wrapper);
        
        QualityInspectionDtos.PageResult<QualityInspectionDtos.QualityInspectionResponse> response = new QualityInspectionDtos.PageResult<>();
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
    private QualityInspectionDtos.QualityInspectionResponse toResponse(QualityInspectionEntity entity) {
        QualityInspectionDtos.QualityInspectionResponse resp = new QualityInspectionDtos.QualityInspectionResponse();
        resp.setId(entity.getId());
        resp.setInspectionBatchNo(entity.getInspectionBatchNo());
        resp.setWorkOrderId(entity.getWorkOrderId());
        resp.setProductId(entity.getProductId());
        resp.setInspectionItem(entity.getInspectionItem());
        resp.setInspectionStandard(entity.getInspectionStandard());
        resp.setInspectionQuantity(entity.getInspectionQuantity());
        resp.setQualifiedQuantity(entity.getQualifiedQuantity());
        resp.setUnqualifiedQuantity(entity.getUnqualifiedQuantity());
        resp.setResult(entity.getResult());
        resp.setInspectorId(entity.getInspectorId());
        resp.setInspectionDate(entity.getInspectionDate());
        resp.setDefectDescription(entity.getDefectDescription());
        resp.setHandlingAdvice(entity.getHandlingAdvice());
        resp.setCreatedAt(entity.getCreatedAt());
        resp.setUpdatedAt(entity.getUpdatedAt());
        return resp;
    }

    /**
     * 完成质量检验（设置检验结果）。
     */
    @Transactional
    public void completeQualityInspection(Long id, Integer qualifiedQuantity, Integer unqualifiedQuantity, String result, String defectDescription, String handlingAdvice) {
        QualityInspectionEntity inspection = qualityInspectionMapper.selectById(id);
        if (inspection == null) {
            throw BusinessException.notFound("质量检验记录不存在");
        }
        if (!"pending".equals(inspection.getResult())) {
            throw BusinessException.badRequest("只能完成待检验的质量检验记录");
        }
        inspection.setQualifiedQuantity(qualifiedQuantity);
        inspection.setUnqualifiedQuantity(unqualifiedQuantity);
        inspection.setResult(result); // pass, fail, rework
        inspection.setDefectDescription(defectDescription);
        inspection.setHandlingAdvice(handlingAdvice);
        inspection.setUpdatedAt(new Date());
        qualityInspectionMapper.updateById(inspection);
        log.info("[MES QualityInspection] 完成质量检验记录 id={}, 结果={}, 合格={}, 不合格={}", id, result, qualifiedQuantity, unqualifiedQuantity);
    }

    /**
     * 根据工单ID获取质量检验汇总。
     */
    public java.util.Map<String, Object> getQualitySummaryByWorkOrder(Long workOrderId) {
        LambdaQueryWrapper<QualityInspectionEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(QualityInspectionEntity::getWorkOrderId, workOrderId);
        List<QualityInspectionEntity> inspections = qualityInspectionMapper.selectList(wrapper);
        
        int totalInspectionQuantity = 0;
        int totalQualifiedQuantity = 0;
        int totalUnqualifiedQuantity = 0;
        int passCount = 0;
        int failCount = 0;
        int reworkCount = 0;
        
        for (QualityInspectionEntity inspection : inspections) {
            totalInspectionQuantity += inspection.getInspectionQuantity();
            totalQualifiedQuantity += inspection.getQualifiedQuantity();
            totalUnqualifiedQuantity += inspection.getUnqualifiedQuantity();
            switch (inspection.getResult()) {
                case "pass": passCount++; break;
                case "fail": failCount++; break;
                case "rework": reworkCount++; break;
                default: break;
            }
        }
        
        java.util.Map<String, Object> summary = new java.util.HashMap<>();
        summary.put("workOrderId", workOrderId);
        summary.put("totalInspectionQuantity", totalInspectionQuantity);
        summary.put("totalQualifiedQuantity", totalQualifiedQuantity);
        summary.put("totalUnqualifiedQuantity", totalUnqualifiedQuantity);
        summary.put("qualifiedRate", totalInspectionQuantity > 0 ? (double) totalQualifiedQuantity / totalInspectionQuantity : 0.0);
        summary.put("passCount", passCount);
        summary.put("failCount", failCount);
        summary.put("reworkCount", reworkCount);
        summary.put("totalInspections", inspections.size());
        
        return summary;
    }
}