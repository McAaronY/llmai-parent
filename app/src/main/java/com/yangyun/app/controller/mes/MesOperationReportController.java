package com.yangyun.app.controller.mes;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.OperationReportDtos;
import com.yangyun.llmai.mes.service.MesOperationReportService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MES 工序报工接口：人工与机器人共用。
 *
 * <p>一次报工在同一事务内完成写报工、写不良、倒冲扣料、回写工序进度、生成追溯关系。 机器人重推同一 {@code robotTaskId} 时直接返回已有记录，重试无害。
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/mes/reports")
@RequiredArgsConstructor
@Tag(name = "MES 工序报工", description = "人工与机器人共用报工，扣料与追溯同事务")
public class MesOperationReportController {

  private final MesOperationReportService reportService;

  @PostMapping
  @Operation(summary = "报工", description = "合格/不良/报废/返工之和必须大于 0，不良必须落明细")
  public Result<IdResponse> create(
      @Valid @RequestBody OperationReportDtos.CreateReportRequest req) {
    return Resp.ok(IdResponse.of(reportService.create(req)));
  }

  @PostMapping("/{id}/reverse")
  @Operation(summary = "冲销报工", description = "库存加回、工序累计减回，原记录留痕不删除")
  public Result<Void> reverse(
      @PathVariable Long id, @Valid @RequestBody OperationReportDtos.ReverseRequest req) {
    reportService.reverse(id, req);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}")
  @Operation(summary = "查询报工详情")
  public Result<OperationReportDtos.ReportResponse> getDetail(@PathVariable Long id) {
    return Resp.ok(reportService.getDetail(id));
  }

  @GetMapping
  @Operation(summary = "分页查询报工记录")
  public Result<PageResult<OperationReportDtos.ReportResponse>> list(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "工单ID") @RequestParam(required = false) Long orderId,
      @Parameter(description = "工序计划ID") @RequestParam(required = false) Long operationPlanId,
      @Parameter(description = "执行来源：MANUAL/ROBOT/PLC") @RequestParam(required = false)
          String execSource) {
    return Resp.ok(reportService.list(page, pageSize, orderId, operationPlanId, execSource));
  }
}
