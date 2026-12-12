package com.yangyun.app.controller.mes;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.WorkCardDtos;
import com.yangyun.llmai.mes.service.MesWorkCardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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
 * MES 流转卡接口：制卡、扫码进出站、冻结、报废。
 *
 * <p>扫码接口按 {@code card_no} 唯一索引单独优化，不走全表。
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/mes/work-cards")
@RequiredArgsConstructor
@Tag(name = "MES 流转卡", description = "制卡、拆卡、扫码进出站、冻结、报废")
public class MesWorkCardController {

  private final MesWorkCardService workCardService;

  @PostMapping
  @Operation(summary = "制卡", description = "按物料追溯粒度决定填批次号还是序列号")
  public Result<IdResponse> create(@Valid @RequestBody WorkCardDtos.CreateCardRequest req) {
    return Resp.ok(IdResponse.of(workCardService.create(req)));
  }

  @PostMapping("/batch")
  @Operation(summary = "批量拆卡", description = "按张数拆分总量，最后一张承担余数")
  public Result<ListResponse> batchCreate(@Valid @RequestBody WorkCardDtos.BatchCreateRequest req) {
    return Resp.ok(new ListResponse(workCardService.batchCreate(req)));
  }

  @PostMapping("/scan-in")
  @Operation(summary = "扫码进站", description = "待加工 → 在制，记录当前工序与工作中心")
  public Result<Void> scanIn(@Valid @RequestBody WorkCardDtos.ScanRequest req) {
    workCardService.scanIn(req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/scan-out")
  @Operation(summary = "扫码出站", description = "非末道推进到下一工序，末道直接完工")
  public Result<Void> scanOut(@Valid @RequestBody WorkCardDtos.ScanRequest req) {
    workCardService.scanOut(req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/freeze")
  @Operation(summary = "冻结流转卡", description = "质量或设备异常时挂起，冻结期间不可流转")
  public Result<Void> freeze(
      @PathVariable Long id, @Valid @RequestBody WorkCardDtos.FreezeRequest req) {
    workCardService.freeze(id, req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/unfreeze")
  @Operation(summary = "解冻流转卡")
  public Result<Void> unfreeze(@PathVariable Long id) {
    workCardService.unfreeze(id);
    return Resp.okMsg("ok");
  }

  @PostMapping("/{id}/scrap")
  @Operation(summary = "报废流转卡", description = "整卡作废，报废是终态")
  public Result<Void> scrap(
      @PathVariable Long id, @Valid @RequestBody WorkCardDtos.ScrapRequest req) {
    workCardService.scrap(id, req);
    return Resp.okMsg("ok");
  }

  @GetMapping
  @Operation(summary = "分页查询流转卡")
  public Result<PageResult<WorkCardDtos.WorkCardResponse>> list(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "工单ID") @RequestParam(required = false) Long orderId,
      @Parameter(description = "状态：PENDING/IN_PROGRESS/PENDING_QC/COMPLETED/SCRAPPED/FROZEN")
          @RequestParam(required = false)
          String status,
      @Parameter(description = "批次号精确匹配") @RequestParam(required = false) String batchNo,
      @Parameter(description = "序列号精确匹配") @RequestParam(required = false) String sn) {
    return Resp.ok(workCardService.list(page, pageSize, orderId, status, batchNo, sn));
  }

  /** 批量操作的ID列表响应。 */
  public record ListResponse(List<Long> ids) {}
}
