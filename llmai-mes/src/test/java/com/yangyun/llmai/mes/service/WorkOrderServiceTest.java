package com.yangyun.llmai.mes.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yangyun.llmai.common.db.entity.mes.WorkOrderEntity;
import com.yangyun.llmai.common.db.mapper.mes.WorkOrderMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.mes.dto.WorkOrderDtos;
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

/** 工单业务服务单元测试。 */
@ExtendWith(MockitoExtension.class)
class WorkOrderServiceTest {

    @Mock
    private WorkOrderMapper workOrderMapper;

    @InjectMocks
    private WorkOrderService workOrderService;

    /** 构造一条工单实体。 */
    private static WorkOrderEntity entity(Long id, String status) {
        WorkOrderEntity entity = new WorkOrderEntity();
        entity.setId(id);
        entity.setWorkOrderCode("WO-001");
        entity.setStatus(status);
        return entity;
    }

    @Test
    @DisplayName("创建工单：状态初始化为 pending，并写入时间戳")
    void createInitializesPendingStatus() {
        WorkOrderDtos.CreateWorkOrderRequest req = new WorkOrderDtos.CreateWorkOrderRequest();
        req.setWorkOrderCode("WO-002");
        req.setPlannedQuantity(50);

        workOrderService.createWorkOrder(req);

        ArgumentCaptor<WorkOrderEntity> captor = ArgumentCaptor.forClass(WorkOrderEntity.class);
        verify(workOrderMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("pending");
        assertThat(captor.getValue().getCreatedAt()).isNotNull();
        assertThat(captor.getValue().getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("更新工单：非法状态值抛 400")
    void updateRejectsIllegalStatus() {
        when(workOrderMapper.selectById(1L)).thenReturn(entity(1L, "pending"));
        WorkOrderDtos.UpdateWorkOrderRequest req = new WorkOrderDtos.UpdateWorkOrderRequest();
        req.setStatus("running");

        assertThatThrownBy(() -> workOrderService.updateWorkOrder(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非法的工单状态");
        verify(workOrderMapper, never()).updateById(any(WorkOrderEntity.class));
    }

    @Test
    @DisplayName("更新工单：不允许绕过操作接口直接跳到 completed")
    void updateRejectsBypassToCompleted() {
        when(workOrderMapper.selectById(1L)).thenReturn(entity(1L, "pending"));
        WorkOrderDtos.UpdateWorkOrderRequest req = new WorkOrderDtos.UpdateWorkOrderRequest();
        req.setStatus("completed");

        assertThatThrownBy(() -> workOrderService.updateWorkOrder(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只支持取消");
        verify(workOrderMapper, never()).updateById(any(WorkOrderEntity.class));
    }

    @Test
    @DisplayName("更新工单：已完成工单不可被改回其他状态")
    void updateRejectsTransitionFromFinalStatus() {
        when(workOrderMapper.selectById(1L)).thenReturn(entity(1L, "completed"));
        WorkOrderDtos.UpdateWorkOrderRequest req = new WorkOrderDtos.UpdateWorkOrderRequest();
        req.setStatus("pending");

        assertThatThrownBy(() -> workOrderService.updateWorkOrder(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("终态");
        verify(workOrderMapper, never()).updateById(any(WorkOrderEntity.class));
    }

    @Test
    @DisplayName("下达工单：仅 pending 可下达")
    void releaseOnlyFromPending() {
        when(workOrderMapper.selectById(2L)).thenReturn(entity(2L, "released"));

        assertThatThrownBy(() -> workOrderService.releaseWorkOrder(2L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能下达待排程");
    }

    @Test
    @DisplayName("下达工单：pending 变 released")
    void releaseMovesToReleased() {
        WorkOrderEntity workOrder = entity(2L, "pending");
        when(workOrderMapper.selectById(2L)).thenReturn(workOrder);

        workOrderService.releaseWorkOrder(2L);

        assertThat(workOrder.getStatus()).isEqualTo("released");
    }

    @Test
    @DisplayName("开始执行工单：仅 released 可开始")
    void startOnlyFromReleased() {
        when(workOrderMapper.selectById(3L)).thenReturn(entity(3L, "pending"));

        assertThatThrownBy(() -> workOrderService.startWorkOrder(3L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能开始已下达");
    }

    @Test
    @DisplayName("暂停工单：仅 in_progress 可暂停")
    void pauseOnlyFromInProgress() {
        when(workOrderMapper.selectById(4L)).thenReturn(entity(4L, "released"));

        assertThatThrownBy(() -> workOrderService.pauseWorkOrder(4L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能暂停进行中");
    }

    @Test
    @DisplayName("恢复工单：paused 变 in_progress，且不重置实际开工时间")
    void resumeKeepsActualStartTime() {
        Date startedAt = new Date(1_700_000_000_000L);
        WorkOrderEntity workOrder = entity(5L, "paused");
        workOrder.setActualStartTime(startedAt);
        when(workOrderMapper.selectById(5L)).thenReturn(workOrder);

        workOrderService.resumeWorkOrder(5L);

        assertThat(workOrder.getStatus()).isEqualTo("in_progress");
        assertThat(workOrder.getActualStartTime()).isEqualTo(startedAt);
    }

    @Test
    @DisplayName("恢复工单：非 paused 状态拒绝")
    void resumeRejectsNonPaused() {
        when(workOrderMapper.selectById(6L)).thenReturn(entity(6L, "in_progress"));

        assertThatThrownBy(() -> workOrderService.resumeWorkOrder(6L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只能恢复已暂停");
    }

    @Test
    @DisplayName("完成工单：不良品数大于实际产出时拒绝")
    void completeRejectsDefectGreaterThanActual() {
        when(workOrderMapper.selectById(7L)).thenReturn(entity(7L, "in_progress"));

        assertThatThrownBy(() -> workOrderService.completeWorkOrder(7L, 10, 11))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不良品数量不能大于实际产量");
        verify(workOrderMapper, never()).updateById(any(WorkOrderEntity.class));
    }

    @Test
    @DisplayName("完成工单：实际产量为负时拒绝")
    void completeRejectsNegativeQuantity() {
        when(workOrderMapper.selectById(8L)).thenReturn(entity(8L, "in_progress"));

        assertThatThrownBy(() -> workOrderService.completeWorkOrder(8L, -1, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("实际产量必须为非负整数");
    }

    @Test
    @DisplayName("完成工单：paused 状态可完成并记录数量")
    void completeFromPaused() {
        WorkOrderEntity workOrder = entity(9L, "paused");
        when(workOrderMapper.selectById(9L)).thenReturn(workOrder);

        workOrderService.completeWorkOrder(9L, 90, 10);

        assertThat(workOrder.getStatus()).isEqualTo("completed");
        assertThat(workOrder.getActualQuantity()).isEqualTo(90);
        assertThat(workOrder.getDefectQuantity()).isEqualTo(10);
        assertThat(workOrder.getActualEndTime()).isNotNull();
    }

    @Test
    @DisplayName("分页查询：页码与条数越界时归一化")
    void listNormalizesPaging() {
        Page<WorkOrderEntity> page = new Page<>(1, 100);
        page.setRecords(List.of(entity(1L, "pending")));
        page.setTotal(1);
        when(workOrderMapper.selectPage(any(), any())).thenReturn(page);

        var result = workOrderService.listWorkOrders(0, 1000, null, null, null, null, null, null);

        ArgumentCaptor<Page<WorkOrderEntity>> captor = ArgumentCaptor.forClass(Page.class);
        verify(workOrderMapper).selectPage(captor.capture(), any());
        assertThat(captor.getValue().getCurrent()).isEqualTo(1);
        assertThat(captor.getValue().getSize()).isEqualTo(100);
        assertThat(result.getTotal()).isEqualTo(1);
    }

    @Test
    @DisplayName("删除工单：不存在时抛 404")
    void deleteMissingThrowsNotFound() {
        when(workOrderMapper.selectById(10L)).thenReturn(null);

        assertThatThrownBy(() -> workOrderService.deleteWorkOrder(10L))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(404);
    }
}
