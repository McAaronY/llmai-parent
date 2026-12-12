package com.yangyun.app.controller.mes;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.NonconformDtos;
import com.yangyun.llmai.mes.dto.PickTaskDtos;
import com.yangyun.llmai.mes.dto.WorkCardDtos;
import com.yangyun.llmai.mes.service.MesNonconformService;
import com.yangyun.llmai.mes.service.MesPickTaskService;
import com.yangyun.llmai.mes.service.MesTraceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MES 追溯、不良与领料接口。
 *
 * <p>追溯方向语义照设计文档 §3.7：正向从原料批次查产出（召回影响面）， 反向从成品序列号查投入（质量溯源）。
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/mes")
@RequiredArgsConstructor
@Tag(name = "MES 追溯与不良", description = "正反向追溯、不良处置、领料齐套")
public class MesTraceController {

  private final MesTraceService traceService;
  private final MesNonconformService nonconformService;
  private final MesPickTaskService pickTaskService;

  @PostMapping("/trace/query")
  @Operation(summary = "追溯查询", description = "FORWARD 沿投入→产出，BACKWARD 逆着产出→投入")
  public Result<WorkCardDtos.TraceResultResponse> trace(
      @Valid @RequestBody WorkCardDtos.TraceQueryRequest req) {
    return Resp.ok(traceService.trace(req));
  }

  @GetMapping("/trace/order/{orderId}")
  @Operation(summary = "按工单查追溯关系")
  public Result<List<WorkCardDtos.TraceNodeResponse>> traceByOrder(@PathVariable Long orderId) {
    return Resp.ok(traceService.listByOrder(orderId));
  }

  @GetMapping("/trace/work-card/{workCardId}")
  @Operation(summary = "按流转卡查追溯关系")
  public Result<List<WorkCardDtos.TraceNodeResponse>> traceByWorkCard(
      @PathVariable Long workCardId) {
    return Resp.ok(traceService.listByWorkCard(workCardId));
  }

  @PostMapping("/nonconforms")
  @Operation(summary = "登记不良明细")
  public Result<IdResponse> createNonconform(
      @Valid @RequestBody NonconformDtos.CreateNonconformRequest req) {
    return Resp.ok(IdResponse.of(nonconformService.create(req)));
  }

  @PostMapping("/nonconforms/{id}/submit-disposition")
  @Operation(summary = "提交不良处置", description = "待处理 → 处置中，等 BPMN 审批")
  public Result<Void> submitDisposition(@PathVariable Long id) {
    nonconformService.submitDisposition(id);
    return Resp.okMsg("ok");
  }

  @PostMapping("/nonconforms/{id}/disposition")
  @Operation(summary = "回写处置结论", description = "必须带 BPMN 流程实例ID，不允许绕过审批")
  public Result<Void> applyDisposition(
      @PathVariable Long id, @Valid @RequestBody NonconformDtos.DispositionRequest req) {
    nonconformService.applyDisposition(id, req);
    return Resp.okMsg("ok");
  }

  @GetMapping("/nonconforms")
  @Operation(summary = "分页查询不良明细")
  public Result<PageResult<NonconformDtos.NonconformResponse>> listNonconforms(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @RequestParam(required = false) Long orderId,
      @RequestParam(required = false) String defectCode,
      @RequestParam(required = false) String status) {
    return Resp.ok(nonconformService.list(page, pageSize, orderId, defectCode, status));
  }

  @PostMapping("/pick-tasks")
  @Operation(summary = "创建领料任务")
  public Result<IdResponse> createPickTask(
      @Valid @RequestBody PickTaskDtos.CreatePickTaskRequest req) {
    return Resp.ok(IdResponse.of(pickTaskService.create(req)));
  }

  @PostMapping("/pick-tasks/batch")
  @Operation(summary = "批量创建领料任务")
  public Result<PickTaskDtos.BatchCreateResponse> batchCreatePickTasks(
      @Valid @RequestBody PickTaskDtos.BatchCreateRequest req) {
    List<Long> ids = pickTaskService.batchCreate(req);
    return Resp.ok(new PickTaskDtos.BatchCreateResponse(ids));
  }

  @PostMapping("/pick-tasks/{id}/pick")
  @Operation(summary = "登记实际领料", description = "领料量不得超过剩余需求量")
  public Result<Void> pick(
      @PathVariable Long id, @Valid @RequestBody PickTaskDtos.PickRequest req) {
    pickTaskService.pick(id, req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/pick-tasks/{id}/cancel")
  @Operation(summary = "取消领料任务")
  public Result<Void> cancelPickTask(@PathVariable Long id) {
    pickTaskService.cancel(id);
    return Resp.okMsg("ok");
  }

  @GetMapping("/pick-tasks/kitting-check")
  @Operation(summary = "齐套校验", description = "检查工单下所有领料任务是否已领足")
  public Result<PickTaskDtos.KittingCheckResponse> checkKitting(@RequestParam Long orderId) {
    return Resp.ok(pickTaskService.checkKitting(orderId));
  }
}
