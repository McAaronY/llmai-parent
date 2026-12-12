package com.yangyun.app.controller.mes;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.WorkOrderDtos;
import com.yangyun.llmai.mes.service.WorkOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 制造执行系统 - 工单管理接口。
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。 HTTP 状态保持 200，业务错误由
 * {@code body.code} 表达。
 *
 * @deprecated 一期 MES 重构已由设计文档《MES 系统模块与数据表设计说明》重新建模， 本接口基于旧表 {@code
 *     mes_work_orders}，仅供前端平滑迁移期使用，不再新增功能。 请改用 {@code /api/mes/production-orders}。旧表数据迁移映射见 {@code
 *     app/src/main/resources/sql/migrations/015_mes_phase1.sql} 末尾说明。
 */
@Slf4j
@RestController
@RequestMapping("/api/mes/work-orders")
@RequiredArgsConstructor
@Tag(name = "MES 工单管理", description = "制造执行系统工单创建、排程、执行、完成等功能")
@Deprecated
public class WorkOrderController {

  private final WorkOrderService workOrderService;

  @PostMapping
  @Operation(summary = "创建工单")
  public Result<IdResponse> create(@Valid @RequestBody WorkOrderDtos.CreateWorkOrderRequest req) {
    Long id = workOrderService.createWorkOrder(req);
    return Resp.ok(IdResponse.of(id));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新工单")
  public Result<Void> update(
      @PathVariable Long id, @Valid @RequestBody WorkOrderDtos.UpdateWorkOrderRequest req) {
    workOrderService.updateWorkOrder(id, req);
    return Resp.okMsg("ok");
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除工单")
  public Result<Void> delete(@PathVariable Long id) {
    workOrderService.deleteWorkOrder(id);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}")
  @Operation(summary = "获取工单详情")
  public Result<WorkOrderDtos.WorkOrderResponse> getById(@PathVariable Long id) {
    return Resp.ok(workOrderService.getWorkOrderById(id));
  }

  @GetMapping
  @Operation(summary = "查询工单列表")
  public Result<PageResult<WorkOrderDtos.WorkOrderResponse>> list(
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "20") int pageSize,
      @RequestParam(required = false) Long planId,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String workCenter,
      @RequestParam(required = false) Long assigneeId,
      @RequestParam(required = false) java.util.Date plannedStartTimeFrom,
      @RequestParam(required = false) java.util.Date plannedStartTimeTo) {
    return Resp.ok(
        workOrderService.listWorkOrders(
            page,
            pageSize,
            planId,
            status,
            workCenter,
            assigneeId,
            plannedStartTimeFrom,
            plannedStartTimeTo));
  }

  @PostMapping("/{id}/release")
  @Operation(summary = "下达工单")
  public Result<Void> release(@PathVariable Long id) {
    workOrderService.releaseWorkOrder(id);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/start")
  @Operation(summary = "开始执工单")
  public Result<Void> start(@PathVariable Long id) {
    workOrderService.startWorkOrder(id);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/pause")
  @Operation(summary = "暂停工单")
  public Result<Void> pause(@PathVariable Long id) {
    workOrderService.pauseWorkOrder(id);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/resume")
  @Operation(summary = "恢复工单")
  public Result<Void> resume(@PathVariable Long id) {
    workOrderService.resumeWorkOrder(id);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/complete")
  @Operation(summary = "完成工单")
  public Result<Void> complete(
      @PathVariable Long id,
      @RequestParam Integer actualQuantity,
      @RequestParam Integer defectQuantity) {
    workOrderService.completeWorkOrder(id, actualQuantity, defectQuantity);
    return Resp.okMsg("ok");
  }
}
