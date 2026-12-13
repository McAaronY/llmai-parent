package com.yangyun.app.controller.erp;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.CreatePlanRequest;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.DispatchRequest;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.PlanQuery;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.PlanResponse;
import com.yangyun.llmai.erp.dto.ErpProductionPlanDtos.UpdatePlanRequest;
import com.yangyun.llmai.erp.service.ErpProductionPlanService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * ERP 生产计划接口。
 *
 * <p>分组 {@code ERP-生产计划}。
 *
 * <p>创建与下发是两个动作：创建只登记计划（草稿），下发才生成 MES 工单。 中间留出复核环节——计划录错了可以先改，一旦下发工单就进 MES 排产。
 */
@RestController
@RequestMapping("/api/erp/production-plans")
@RequiredArgsConstructor
@Tag(name = "ERP-生产计划", description = "生产计划：要生产什么、多少、何时，下发后生成 MES 工单")
public class ErpProductionPlanController {

  private final ErpProductionPlanService planService;

  @PostMapping
  @Operation(summary = "创建生产计划（草稿，不生成工单）")
  public Result<IdResponse> create(@Valid @RequestBody CreatePlanRequest req) {
    return Resp.ok(IdResponse.of(planService.create(req)));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新生产计划（仅草稿可改）")
  public Result<Void> update(@PathVariable Long id, @Valid @RequestBody UpdatePlanRequest req) {
    planService.update(id, req);
    return Resp.okMsg("已更新");
  }

  @PostMapping("/{id}/dispatch")
  @Operation(summary = "下发生产计划（生成 MES 工单，不可重复）")
  public Result<IdResponse> dispatch(
      @PathVariable Long id, @Valid @RequestBody DispatchRequest req) {
    return Resp.ok(IdResponse.of(planService.dispatch(id, req)));
  }

  @PostMapping("/{id}/cancel")
  @Operation(summary = "作废生产计划（仅草稿可作废）")
  public Result<Void> cancel(@PathVariable Long id) {
    planService.cancel(id);
    return Resp.okMsg("已作废");
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除生产计划（仅草稿可删）")
  public Result<Void> delete(@PathVariable Long id) {
    planService.delete(id);
    return Resp.okMsg("已删除");
  }

  @GetMapping
  @Operation(summary = "分页查询生产计划")
  public Result<PageResult<PlanResponse>> page(PlanQuery query) {
    return Resp.ok(planService.page(query));
  }

  @GetMapping("/{id}")
  @Operation(summary = "查生产计划详情")
  public Result<PlanResponse> get(@PathVariable Long id) {
    return Resp.ok(planService.get(id));
  }
}
