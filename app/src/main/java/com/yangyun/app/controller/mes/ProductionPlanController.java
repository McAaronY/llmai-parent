package com.yangyun.app.controller.mes;

import com.yangyun.app.security.SecurityUtils;
import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.ProductionPlanDtos;
import com.yangyun.llmai.mes.service.ProductionPlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 制造执行系统 - 生产计划管理接口。
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。 HTTP 状态保持 200，业务错误由
 * {@code body.code} 表达。
 *
 * @deprecated 一期 MES 重构已由设计文档《MES 系统模块与数据表设计说明》重新建模， 本接口基于旧表 {@code
 *     mes_production_plans}，仅供前端平滑迁移期使用，不再新增功能。 请改用 {@code /api/mes/production-orders}。旧表数据迁移映射见
 *     {@code app/src/main/resources/sql/migrations/015_mes_phase1.sql} 末尾说明。
 */
@Slf4j
@RestController
@RequestMapping("/api/mes/production-plans")
@RequiredArgsConstructor
@Tag(name = "MES 生产计划管理", description = "制造执行系统生产计划制定、批准、执行、完成等功能")
@Deprecated
public class ProductionPlanController {

  private final ProductionPlanService productionPlanService;

  @PostMapping
  @Operation(summary = "创建生产计划")
  public Result<IdResponse> create(
      @Valid @RequestBody ProductionPlanDtos.CreateProductionPlanRequest req) {
    req.setPlannerId(Long.parseLong(SecurityUtils.getCurrentUserId()));
    Long id = productionPlanService.createProductionPlan(req);
    return Resp.ok(IdResponse.of(id));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新生产计划")
  public Result<Void> update(
      @PathVariable Long id,
      @Valid @RequestBody ProductionPlanDtos.UpdateProductionPlanRequest req) {
    productionPlanService.updateProductionPlan(id, req);
    return Resp.okMsg("ok");
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除生产计划")
  public Result<Void> delete(@PathVariable Long id) {
    productionPlanService.deleteProductionPlan(id);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}")
  @Operation(summary = "获取生产计划详情")
  public Result<ProductionPlanDtos.ProductionPlanResponse> getById(@PathVariable Long id) {
    return Resp.ok(productionPlanService.getProductionPlanById(id));
  }

  @GetMapping
  @Operation(summary = "查询生产计划列表")
  public Result<PageResult<ProductionPlanDtos.ProductionPlanResponse>> list(
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "20") int pageSize,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) java.util.Date startDateFrom,
      @RequestParam(required = false) java.util.Date startDateTo,
      @RequestParam(required = false) String productId) {
    return Resp.ok(
        productionPlanService.listProductionPlans(
            page, pageSize, status, startDateFrom, startDateTo, productId));
  }

  @PostMapping("/{id}/approve")
  @Operation(summary = "批准生产计划")
  public Result<Void> approve(@PathVariable Long id, @RequestParam Long approverId) {
    productionPlanService.approveProductionPlan(id, approverId);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/start")
  @Operation(summary = "开始执行生产计划")
  public Result<Void> start(@PathVariable Long id) {
    productionPlanService.startProductionPlan(id);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/complete")
  @Operation(summary = "完成生产计划", description = "actualQuantity 不传时按该计划下已完成工单的实际产量汇总")
  public Result<Void> complete(
      @PathVariable Long id,
      @Parameter(description = "实际产量，不传则自动汇总已完成工单") @RequestParam(required = false)
          Integer actualQuantity) {
    productionPlanService.completeProductionPlan(id, actualQuantity);
    return Resp.okMsg("ok");
  }
}
