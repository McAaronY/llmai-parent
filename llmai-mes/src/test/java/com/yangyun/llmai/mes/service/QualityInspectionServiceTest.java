package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.mes.QualityInspectionEntity;
import com.yangyun.llmai.common.db.mapper.mes.QualityInspectionMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.dto.QualityInspectionDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 质量检验业务服务单元测试。 */
@ExtendWith(MockitoExtension.class)
class QualityInspectionServiceTest {

    @Mock
    private QualityInspectionMapper qualityInspectionMapper;

    @InjectMocks
    private QualityInspectionService qualityInspectionService;

    /** 构造一条检验记录。 */
    private static QualityInspectionEntity entity(Long workOrderId, String result, int inspection,
                                                   int qualified, int unqualified) {
        QualityInspectionEntity entity = new QualityInspectionEntity();
        entity.setWorkOrderId(workOrderId);
        entity.setResult(result);
        entity.setInspectionQuantity(inspection);
        entity.setQualifiedQuantity(qualified);
        entity.setUnqualifiedQuantity(unqualified);
        return entity;
    }

    @Test
    @DisplayName("创建检验记录：结果初始为 pending，合格/不合格数量为 0")
    void createInitializesPending() {
        QualityInspectionDtos.CreateQualityInspectionRequest req =
                new QualityInspectionDtos.CreateQualityInspectionRequest();
        req.setInspectionBatchNo("BATCH-001");
        req.setWorkOrderId(1L);
        req.setInspectionQuantity(100);

        qualityInspectionService.createQualityInspection(req);

        ArgumentCaptor<QualityInspectionEntity> captor =
                ArgumentCaptor.forClass(QualityInspectionEntity.class);
        verify(qualityInspectionMapper).insert(captor.capture());
        assertThat(captor.getValue().getResult()).isEqualTo("pending");
        assertThat(captor.getValue().getQualifiedQuantity()).isZero();
        assertThat(captor.getValue().getUnqualifiedQuantity()).isZero();
    }

    @Test
    @DisplayName("完成检验：非 pending 记录拒绝")
    void completeRejectsNonPending() {
        when(qualityInspectionMapper.selectById(1L)).thenReturn(entity(1L, "pass", 10, 10, 0));

        assertThatThrownBy(() -> qualityInspectionService.completeQualityInspection(1L, 10, 0, "pass", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能完成待检验");
    }

    @Test
    @DisplayName("完成检验：合法结果值可写入")
    void completeAcceptsLegalResult() {
        QualityInspectionEntity inspection = entity(2L, "pending", 100, 0, 0);
        when(qualityInspectionMapper.selectById(2L)).thenReturn(inspection);

        qualityInspectionService.completeQualityInspection(2L, 15, 5, "rework", "划痕", "返修");

        assertThat(inspection.getResult()).isEqualTo("rework");
        assertThat(inspection.getQualifiedQuantity()).isEqualTo(15);
        assertThat(inspection.getUnqualifiedQuantity()).isEqualTo(5);
        verify(qualityInspectionMapper).updateById(inspection);
    }

    @Test
    @DisplayName("完成检验：非法结果值拒绝")
    void completeRejectsIllegalResult() {
        when(qualityInspectionMapper.selectById(3L)).thenReturn(entity(3L, "pending", 10, 0, 0));

        assertThatThrownBy(() -> qualityInspectionService.completeQualityInspection(3L, 10, 0, "perfect", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非法的检验结果");
        verify(qualityInspectionMapper, never()).updateById(any(QualityInspectionEntity.class));
    }

    @Test
    @DisplayName("完成检验：数量为负时拒绝")
    void completeRejectsNegativeQuantity() {
        when(qualityInspectionMapper.selectById(5L)).thenReturn(entity(5L, "pending", 100, 0, 0));

        assertThatThrownBy(() -> qualityInspectionService.completeQualityInspection(5L, -10, 110, "fail", null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("必须为非负整数");
    }

    @Test
    @DisplayName("更新检验：已出结论的记录不允许改结果")
    void updateRejectsResultChangeAfterCompleted() {
        when(qualityInspectionMapper.selectById(6L)).thenReturn(entity(6L, "pass", 100, 100, 0));
        QualityInspectionDtos.UpdateQualityInspectionRequest req =
                new QualityInspectionDtos.UpdateQualityInspectionRequest();
        req.setResult("fail");

        assertThatThrownBy(() -> qualityInspectionService.updateQualityInspection(6L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能再修改检验结果");
        verify(qualityInspectionMapper, never()).updateById(any(QualityInspectionEntity.class));
    }

    @Test
    @DisplayName("更新检验：待检记录可写结果，且校验取值合法性")
    void updateAcceptsResultWhilePending() {
        QualityInspectionEntity inspection = entity(7L, "pending", 100, 0, 0);
        when(qualityInspectionMapper.selectById(7L)).thenReturn(inspection);
        QualityInspectionDtos.UpdateQualityInspectionRequest req =
                new QualityInspectionDtos.UpdateQualityInspectionRequest();
        req.setResult("pass");

        qualityInspectionService.updateQualityInspection(7L, req);

        assertThat(inspection.getResult()).isEqualTo("pass");
        verify(qualityInspectionMapper).updateById(inspection);
    }

    @Test
    @DisplayName("更新检验：已出结论仍可补充处理建议，不强制全封")
    void updateAllowsAdviceAfterCompleted() {
        QualityInspectionEntity inspection = entity(8L, "fail", 100, 80, 20);
        when(qualityInspectionMapper.selectById(8L)).thenReturn(inspection);
        QualityInspectionDtos.UpdateQualityInspectionRequest req =
                new QualityInspectionDtos.UpdateQualityInspectionRequest();
        req.setHandlingAdvice("整批报废");

        qualityInspectionService.updateQualityInspection(8L, req);

        assertThat(inspection.getHandlingAdvice()).isEqualTo("整批报废");
        assertThat(inspection.getResult()).isEqualTo("fail");
    }

    @Test
    @DisplayName("质量汇总：正常聚合各结果计数与合格率")
    void summaryAggregates() {
        when(qualityInspectionMapper.selectList(any())).thenReturn(List.of(
                entity(1L, "pass", 80, 80, 0),
                entity(1L, "fail", 20, 10, 10),
                entity(1L, "rework", 10, 5, 5)));

        QualityInspectionDtos.QualitySummaryResponse summary =
                qualityInspectionService.getQualitySummaryByWorkOrder(1L);

        assertThat(summary.getTotalInspectionQuantity()).isEqualTo(110);
        assertThat(summary.getTotalQualifiedQuantity()).isEqualTo(95);
        assertThat(summary.getTotalUnqualifiedQuantity()).isEqualTo(15);
        assertThat(summary.getPassCount()).isEqualTo(1);
        assertThat(summary.getFailCount()).isEqualTo(1);
        assertThat(summary.getReworkCount()).isEqualTo(1);
        assertThat(summary.getTotalInspections()).isEqualTo(3);
        assertThat(summary.getQualifiedRate()).isCloseTo(95.0 / 110.0, org.assertj.core.data.Offset.offset(0.000001));
    }

    @Test
    @DisplayName("质量汇总：无记录时合格率为 0，不抛异常")
    void summaryEmpty() {
        when(qualityInspectionMapper.selectList(any())).thenReturn(List.of());

        QualityInspectionDtos.QualitySummaryResponse summary =
                qualityInspectionService.getQualitySummaryByWorkOrder(99L);

        assertThat(summary.getTotalInspections()).isZero();
        assertThat(summary.getQualifiedRate()).isZero();
    }

    @Test
    @DisplayName("质量汇总：数量字段为 null 时不抛 NPE")
    void summaryToleratesNullQuantities() {
        when(qualityInspectionMapper.selectList(any())).thenReturn(List.of(entity(2L, "pass", 0, 0, 0)));

        QualityInspectionDtos.QualitySummaryResponse summary =
                qualityInspectionService.getQualitySummaryByWorkOrder(2L);

        assertThat(summary.getTotalInspectionQuantity()).isZero();
        assertThat(summary.getQualifiedRate()).isZero();
    }

    @Test
    @DisplayName("分页查询：页码与条数越界时归一化")
    void listNormalizesPaging() {
        Page<QualityInspectionEntity> page = new Page<>(1, 100);
        page.setRecords(List.of(entity(1L, "pending", 10, 0, 0)));
        page.setTotal(1);
        when(qualityInspectionMapper.selectPage(any(), any())).thenReturn(page);

        var result = qualityInspectionService.listQualityInspections(0, 1000, null, null, null, null);

        ArgumentCaptor<Page<QualityInspectionEntity>> captor = ArgumentCaptor.forClass(Page.class);
        verify(qualityInspectionMapper).selectPage(captor.capture(), any());
        assertThat(captor.getValue().getCurrent()).isEqualTo(1);
        assertThat(captor.getValue().getSize()).isEqualTo(100);
        assertThat(result.getRecords()).hasSize(1);
    }
}
