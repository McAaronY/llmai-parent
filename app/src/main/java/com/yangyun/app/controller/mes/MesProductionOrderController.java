package com.yangyun.app.controller.mes;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.ProductionOrderDtos;
import com.yangyun.llmai.mes.dto.ShortageDtos;
import com.yangyun.llmai.mes.service.MesProductionOrderService;
import com.yangyun.llmai.mes.service.MesShortageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MES 生产工单接口。
 *
 * <p>覆盖工单创建（含工序清单）、下达、状态流转与派工。状态迁移非法时返回 {@code code=400}， 消息里带上「当前允许的目标状态」。
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/mes/production-orders")
@RequiredArgsConstructor
@Tag(name = "MES 生产工单", description = "工单创建、下达、状态流转、派工")
public class MesProductionOrderController {

  private final MesProductionOrderService orderService;
  private final MesShortageService shortageService;

  @PostMapping
  @Operation(summary = "创建工单", description = "同时提交工序清单，工序与工单同事务写入")
  public Result<IdResponse> create(@Valid @RequestBody ProductionOrderDtos.CreateOrderRequest req) {
    return Resp.ok(IdResponse.of(orderService.create(req)));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新工单", description = "仅草稿态可改；已下达需走变更审批")
  public Result<Void> update(
      @PathVariable Long id, @Valid @RequestBody ProductionOrderDtos.UpdateOrderRequest req) {
    orderService.update(id, req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/release")
  @Operation(summary = "下达工单", description = "锁定物料/BOM/工艺/机器人程序四个版本快照")
  public Result<Void> release(
      @PathVariable Long id,
      @RequestBody(required = false) ProductionOrderDtos.TransitionRequest req) {
    orderService.release(id, req == null ? new ProductionOrderDtos.TransitionRequest() : req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/start")
  @Operation(summary = "工单进入生产中")
  public Result<Void> start(
      @PathVariable Long id,
      @RequestBody(required = false) ProductionOrderDtos.TransitionRequest req) {
    orderService.start(id, req == null ? new ProductionOrderDtos.TransitionRequest() : req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/pause")
  @Operation(summary = "暂停工单")
  public Result<Void> pause(
      @PathVariable Long id,
      @RequestBody(required = false) ProductionOrderDtos.TransitionRequest req) {
    orderService.pause(id, req == null ? new ProductionOrderDtos.TransitionRequest() : req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/resume")
  @Operation(summary = "恢复工单")
  public Result<Void> resume(
      @PathVariable Long id,
      @RequestBody(required = false) ProductionOrderDtos.TransitionRequest req) {
    orderService.resume(id, req == null ? new ProductionOrderDtos.TransitionRequest() : req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/complete")
  @Operation(summary = "完工工单")
  public Result<Void> complete(
      @PathVariable Long id,
      @RequestBody(required = false) ProductionOrderDtos.TransitionRequest req) {
    orderService.complete(id, req == null ? new ProductionOrderDtos.TransitionRequest() : req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/close")
  @Operation(summary = "关闭工单", description = "结算与余料退库完成后收口，关闭是终态")
  public Result<Void> close(
      @PathVariable Long id,
      @RequestBody(required = false) ProductionOrderDtos.TransitionRequest req) {
    orderService.close(id, req == null ? new ProductionOrderDtos.TransitionRequest() : req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/cancel")
  @Operation(summary = "取消工单", description = "仅草稿或已下达可取消")
  public Result<Void> cancel(
      @PathVariable Long id,
      @RequestBody(required = false) ProductionOrderDtos.TransitionRequest req) {
    orderService.cancel(id, req == null ? new ProductionOrderDtos.TransitionRequest() : req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/operations/{operationId}/dispatch")
  @Operation(summary = "工序派工", description = "指派工作中心与班组，待派工 → 已派工")
  public Result<Void> dispatch(
      @PathVariable Long operationId, @Valid @RequestBody ProductionOrderDtos.DispatchRequest req) {
    orderService.dispatch(operationId, req);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}")
  @Operation(summary = "查询工单详情", description = "含按序号升序的工序清单")
  public Result<ProductionOrderDtos.OrderResponse> getDetail(@PathVariable Long id) {
    return Resp.ok(orderService.getDetail(id));
  }

  @GetMapping("/{id}/shortage")
  @Operation(
      summary = "查询工单缺料情况",
      description = "按 BOM 展开用料需求并与全厂库存对比，返回缺什么、缺多少。" + "只提示不拦截：缺料不影响开工，车间可边生产边补料。")
  public Result<ShortageDtos.ShortageResponse> getShortage(@PathVariable Long id) {
    return Resp.ok(shortageService.calculate(id));
  }

  @GetMapping
  @Operation(summary = "分页查询工单")
  public Result<PageResult<ProductionOrderDtos.OrderListItemResponse>> list(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "工单状态，如 DRAFT/RELEASED/IN_PROGRESS") @RequestParam(required = false)
          String status,
      @Parameter(description = "产出物料ID") @RequestParam(required = false) Long itemId,
      @Parameter(description = "工单号模糊搜索") @RequestParam(required = false) String keyword,
      @Parameter(description = "排序字段：createdAt/priority/planQty/orderNo，默认 priority")
          @RequestParam(required = false)
          String sortBy,
      @Parameter(description = "排序方向：asc/desc，默认 desc") @RequestParam(required = false)
          String sortOrder) {
    return Resp.ok(orderService.list(page, pageSize, status, itemId, keyword, sortBy, sortOrder));
  }
}
