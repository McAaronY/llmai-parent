package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.mes.ProductionPlanEntity;
import com.yangyun.llmai.common.db.mapper.mes.ProductionPlanMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.dto.ProductionPlanDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 生产计划业务服务单元测试。 */
@ExtendWith(MockitoExtension.class)
class ProductionPlanServiceTest {

    @Mock
    private ProductionPlanMapper productionPlanMapper;

    @InjectMocks
    private ProductionPlanService productionPlanService;

    /** 构造一条生产计划实体。 */
    private static ProductionPlanEntity entity(Long id, String status) {
        ProductionPlanEntity entity = new ProductionPlanEntity();
        entity.setId(id);
        entity.setPlanCode("PLAN-001");
        entity.setStatus(status);
        return entity;
    }

    @Test
    @DisplayName("创建生产计划：状态初始化为 draft，并写入时间戳")
    void createInitializesDraftStatus() {
        ProductionPlanDtos.CreateProductionPlanRequest req = new ProductionPlanDtos.CreateProductionPlanRequest();
        req.setPlanCode("PLAN-002");
        req.setPlannedQuantity(100);

        productionPlanService.createProductionPlan(req);

        ArgumentCaptor<ProductionPlanEntity> captor = ArgumentCaptor.forClass(ProductionPlanEntity.class);
        verify(productionPlanMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("draft");
        assertThat(captor.getValue().getCreatedAt()).isNotNull();
        assertThat(captor.getValue().getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("更新生产计划：非法状态值抛 400")
    void updateRejectsIllegalStatus() {
        when(productionPlanMapper.selectById(1L)).thenReturn(entity(1L, "draft"));
        ProductionPlanDtos.UpdateProductionPlanRequest req = new ProductionPlanDtos.UpdateProductionPlanRequest();
        req.setStatus("whatever");

        assertThatThrownBy(() -> productionPlanService.updateProductionPlan(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非法的生产计划状态");
        verify(productionPlanMapper, never()).updateById(any(ProductionPlanEntity.class));
    }

    @Test
    @DisplayName("更新生产计划：合法状态值可写入")
    void updateAcceptsLegalStatus() {
        ProductionPlanEntity existing = entity(1L, "draft");
        when(productionPlanMapper.selectById(1L)).thenReturn(existing);
        ProductionPlanDtos.UpdateProductionPlanRequest req = new ProductionPlanDtos.UpdateProductionPlanRequest();
        req.setStatus("cancelled");

        productionPlanService.updateProductionPlan(1L, req);

        assertThat(existing.getStatus()).isEqualTo("cancelled");
        verify(productionPlanMapper).updateById(existing);
    }

    @Test
    @DisplayName("更新生产计划：不允许绕过操作接口直接跳到 completed")
    void updateRejectsBypassToCompleted() {
        when(productionPlanMapper.selectById(1L)).thenReturn(entity(1L, "draft"));
        ProductionPlanDtos.UpdateProductionPlanRequest req = new ProductionPlanDtos.UpdateProductionPlanRequest();
        req.setStatus("completed");

        assertThatThrownBy(() -> productionPlanService.updateProductionPlan(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只支持取消");
        verify(productionPlanMapper, never()).updateById(any(ProductionPlanEntity.class));
    }

    @Test
    @DisplayName("更新生产计划：终态不可改回其他状态")
    void updateRejectsTransitionFromFinalStatus() {
        when(productionPlanMapper.selectById(1L)).thenReturn(entity(1L, "completed"));
        ProductionPlanDtos.UpdateProductionPlanRequest req = new ProductionPlanDtos.UpdateProductionPlanRequest();
        req.setStatus("cancelled");

        assertThatThrownBy(() -> productionPlanService.updateProductionPlan(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("终态");
        verify(productionPlanMapper, never()).updateById(any(ProductionPlanEntity.class));
    }

    @Test
    @DisplayName("更新生产计划：不存在时抛 404")
    void updateMissingThrowsNotFound() {
        when(productionPlanMapper.selectById(9L)).thenReturn(null);

        assertThatThrownBy(() -> productionPlanService.updateProductionPlan(
                9L, new ProductionPlanDtos.UpdateProductionPlanRequest()))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(404);
    }

    @Test
    @DisplayName("批准生产计划：非 draft 状态拒绝")
    void approveRejectsNonDraft() {
        when(productionPlanMapper.selectById(2L)).thenReturn(entity(2L, "completed"));

        assertThatThrownBy(() -> productionPlanService.approveProductionPlan(2L, 100L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能批准草稿状态");
        verify(productionPlanMapper, never()).updateById(any(ProductionPlanEntity.class));
    }

    @Test
    @DisplayName("批准生产计划：记录审批人并置为 approved")
    void approveSetsApproverAndStatus() {
        ProductionPlanEntity plan = entity(3L, "draft");
        when(productionPlanMapper.selectById(3L)).thenReturn(plan);

        productionPlanService.approveProductionPlan(3L, 100L);

        assertThat(plan.getStatus()).isEqualTo("approved");
        assertThat(plan.getApproverId()).isEqualTo(100L);
    }

    @Test
    @DisplayName("开始执行生产计划：未批准时拒绝")
    void startRejectsUnapproved() {
        when(productionPlanMapper.selectById(4L)).thenReturn(entity(4L, "draft"));

        assertThatThrownBy(() -> productionPlanService.startProductionPlan(4L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能开始已批准");
    }

    @Test
    @DisplayName("完成生产计划：实际产量为负时拒绝")
    void completeRejectsNegativeQuantity() {
        when(productionPlanMapper.selectById(5L)).thenReturn(entity(5L, "in_progress"));

        assertThatThrownBy(() -> productionPlanService.completeProductionPlan(5L, -1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("实际产量必须为非负整数");
        verify(productionPlanMapper, never()).updateById(any(ProductionPlanEntity.class));
    }

    @Test
    @DisplayName("分页查询：页码与条数越界时归一化")
    void listNormalizesPaging() {
        Page<ProductionPlanEntity> page = new Page<>(1, 100);
        page.setRecords(List.of(entity(1L, "draft")));
        page.setTotal(1);
        when(productionPlanMapper.selectPage(any(), any())).thenReturn(page);

        var result = productionPlanService.listProductionPlans(0, 1000, null, null, null, null);

        ArgumentCaptor<Page<ProductionPlanEntity>> captor = ArgumentCaptor.forClass(Page.class);
        verify(productionPlanMapper).selectPage(captor.capture(), any());
        assertThat(captor.getValue().getCurrent()).isEqualTo(1);
        assertThat(captor.getValue().getSize()).isEqualTo(100);
        assertThat(result.getRecords()).hasSize(1);
    }

    @Test
    @DisplayName("详情查询：不存在时抛 404")
    void getByIdMissingThrowsNotFound() {
        when(productionPlanMapper.selectById(7L)).thenReturn(null);

        assertThatThrownBy(() -> productionPlanService.getProductionPlanById(7L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(404);
    }
}
