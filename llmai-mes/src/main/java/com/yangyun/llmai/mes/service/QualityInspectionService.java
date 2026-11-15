package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.PageQuery;
import com.yangyun.llmai.common.db.entity.mes.QualityInspectionEntity;
import com.yangyun.llmai.common.db.mapper.mes.QualityInspectionMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.mes.dto.QualityInspectionDtos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.List;
import java.util.Set;

/** 质量检验业务服务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QualityInspectionService {

    /** 待检验：新建记录的初始结果。 */
    private static final String RESULT_PENDING = "pending";
    /** 检验合格。 */
    private static final String RESULT_PASS = "pass";
    /** 检验不合格。 */
    private static final String RESULT_FAIL = "fail";
    /** 需返修。 */
    private static final String RESULT_REWORK = "rework";

    /** 允许写入的检验结果集合。 */
    private static final Set<String> VALID_RESULTS =
            Set.of(RESULT_PENDING, RESULT_PASS, RESULT_FAIL, RESULT_REWORK);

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
        inspection.setResult(RESULT_PENDING); // 初始为待检验
        inspection.setInspectionDate(new Date());
        inspection.setCreatedAt(new Date());
        inspection.setUpdatedAt(new Date());
        inspection.setInspectorId(req.getInspectorId());// 质检员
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
        if (req.getQualifiedQuantity() != null || req.getUnqualifiedQuantity() != null) {
            requirePendingFor(inspection, "合格/不合格数量");
            if (req.getQualifiedQuantity() != null) {
                inspection.setQualifiedQuantity(req.getQualifiedQuantity());
            }
            if (req.getUnqualifiedQuantity() != null) {
                inspection.setUnqualifiedQuantity(req.getUnqualifiedQuantity());
            }
        }
        if (req.getResult() != null) {
            requirePendingFor(inspection, "检验结果");
            requireValidResult(req.getResult());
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
    public PageResult<QualityInspectionDtos.QualityInspectionResponse> listQualityInspections(
            int page, int pageSize,
            Long workOrderId,
            String result,
            Date inspectionDateFrom,
            Date inspectionDateTo) {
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

        Page<QualityInspectionEntity> pageResult = qualityInspectionMapper.selectPage(
                new Page<>(PageQuery.normalizePage(page), PageQuery.normalizePageSize(pageSize)), wrapper);

        return PageQuery.toPageResult(pageResult, this::toResponse);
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
     *
     * @param qualifiedQuantity   合格数量，非负
     * @param unqualifiedQuantity 不合格数量，非负
     * @param result              检验结果：pass / fail / rework
     */
    @Transactional
    public void completeQualityInspection(Long id, Integer qualifiedQuantity, Integer unqualifiedQuantity,
                                          String result, String defectDescription, String handlingAdvice) {
        QualityInspectionEntity inspection = qualityInspectionMapper.selectById(id);
        if (inspection == null) {
            throw BusinessException.notFound("质量检验记录不存在");
        }
        if (!RESULT_PENDING.equals(inspection.getResult())) {
            throw BusinessException.badRequest("只能完成待检验的质量检验记录");
        }
        requireValidResult(result);
        requireQuantity(qualifiedQuantity, "合格数量");
        requireQuantity(unqualifiedQuantity, "不合格数量");
        inspection.setQualifiedQuantity(qualifiedQuantity);
        inspection.setUnqualifiedQuantity(unqualifiedQuantity);
        inspection.setResult(result);
        inspection.setDefectDescription(defectDescription);
        inspection.setHandlingAdvice(handlingAdvice);
        inspection.setUpdatedAt(new Date());
        qualityInspectionMapper.updateById(inspection);
        log.info("[MES QualityInspection] 完成质量检验记录 id={}, 结果={}, 合格={}, 不合格={}",
                id, result, qualifiedQuantity, unqualifiedQuantity);
    }

    /**
     * 根据工单ID获取质量检验汇总。
     *
     * @param workOrderId 工单ID
     * @return 汇总结果；该工单无检验记录时各项计数为 0、合格率为 0.0
     */
    public QualityInspectionDtos.QualitySummaryResponse getQualitySummaryByWorkOrder(Long workOrderId) {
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
            // 历史数据可能存在 NULL（例如建表默认值未生效），拆箱前先兜底为 0
            totalInspectionQuantity += nvl(inspection.getInspectionQuantity());
            totalQualifiedQuantity += nvl(inspection.getQualifiedQuantity());
            totalUnqualifiedQuantity += nvl(inspection.getUnqualifiedQuantity());
            String result = inspection.getResult();
            if (RESULT_PASS.equals(result)) {
                passCount++;
            } else if (RESULT_FAIL.equals(result)) {
                failCount++;
            } else if (RESULT_REWORK.equals(result)) {
                reworkCount++;
            }
        }

        QualityInspectionDtos.QualitySummaryResponse summary = new QualityInspectionDtos.QualitySummaryResponse();
        summary.setWorkOrderId(workOrderId);
        summary.setTotalInspectionQuantity(totalInspectionQuantity);
        summary.setTotalQualifiedQuantity(totalQualifiedQuantity);
        summary.setTotalUnqualifiedQuantity(totalUnqualifiedQuantity);
        summary.setQualifiedRate(totalInspectionQuantity > 0
                ? (double) totalQualifiedQuantity / totalInspectionQuantity
                : 0.0);
        summary.setPassCount(passCount);
        summary.setFailCount(failCount);
        summary.setReworkCount(reworkCount);
        summary.setTotalInspections(inspections.size());
        return summary;
    }

    /** 校验检验结果取值。 */
    /** 已出结论的记录只允许补充说明类字段，判定类字段一律不再接受修改。 */
    private static void requirePendingFor(QualityInspectionEntity inspection, String field) {
        if (!RESULT_PENDING.equals(inspection.getResult())) {
            throw BusinessException.badRequest("检验结果已登记为 " + inspection.getResult()
                    + "，不能再修改" + field + "；如需修正请新建检验记录");
        }
    }

    private static void requireValidResult(String result) {
        if (!VALID_RESULTS.contains(result)) {
            throw BusinessException.badRequest("非法的检验结果：" + result);
        }
    }

    /** 校验数量为非负整数。 */
    private static void requireQuantity(Integer quantity, String fieldName) {
        if (quantity == null || quantity < 0) {
            throw BusinessException.badRequest(fieldName + "必须为非负整数");
        }
    }

    /** Integer 求和兜底：null 视为 0，避免拆箱 NPE。 */
    private static int nvl(Integer value) {
        return value == null ? 0 : value;
    }
}
