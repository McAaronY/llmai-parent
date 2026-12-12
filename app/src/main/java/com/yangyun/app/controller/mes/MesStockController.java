package com.yangyun.app.controller.mes;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.StockDtos;
import com.yangyun.llmai.mes.service.MesStockService;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MES 线边库存接口。
 *
 * <p>所有增减都同时写流水，不提供「直接改余额」的入口。可用库存不足时返回 {@code code=400}， 不会把余额扣成负数。
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/mes/stock")
@RequiredArgsConstructor
@Tag(name = "MES 线边库存", description = "线边库入库、领料、调拨、盘点、报废，余额与流水同事务")
public class MesStockController {

  private final MesStockService stockService;

  @PostMapping("/inbound")
  @Operation(summary = "入库", description = "写流水并增加余额，同一事务")
  public Result<IdResponse> inbound(@Valid @RequestBody StockDtos.InboundRequest req) {
    return Resp.ok(IdResponse.of(stockService.inbound(req)));
  }

  @PostMapping("/outbound")
  @Operation(summary = "领料出库", description = "只允许扣正常状态库存，可用量不足直接拒绝")
  public Result<IdResponse> outbound(@Valid @RequestBody StockDtos.OutboundRequest req) {
    return Resp.ok(IdResponse.of(stockService.outbound(req)));
  }

  @PostMapping("/transfer")
  @Operation(summary = "调拨", description = "源库位扣减与目标库位增加在同一事务，只写一条流水")
  public Result<IdResponse> transfer(@Valid @RequestBody StockDtos.TransferRequest req) {
    return Resp.ok(IdResponse.of(stockService.transfer(req)));
  }

  @PostMapping("/count-adjust")
  @Operation(summary = "盘点调整", description = "差额可正可负，负差不会把余额调成负数")
  public Result<IdResponse> countAdjust(@Valid @RequestBody StockDtos.CountAdjustRequest req) {
    return Resp.ok(IdResponse.of(stockService.countAdjust(req)));
  }

  @PostMapping("/scrap")
  @Operation(summary = "报废出库")
  public Result<IdResponse> scrap(@Valid @RequestBody StockDtos.OutboundRequest req) {
    return Resp.ok(IdResponse.of(stockService.scrap(req)));
  }

  @GetMapping
  @Operation(summary = "分页查询库存余额")
  public Result<PageResult<StockDtos.StockResponse>> list(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "物料ID") @RequestParam(required = false) Long itemId,
      @Parameter(description = "库位ID") @RequestParam(required = false) Long locationId,
      @Parameter(description = "库存状态：NORMAL/PENDING_QC/FROZEN/SCRAPPED")
          @RequestParam(required = false)
          String stockStatus,
      @Parameter(description = "批次号精确匹配") @RequestParam(required = false) String batchNo) {
    return Resp.ok(stockService.list(page, pageSize, itemId, locationId, stockStatus, batchNo));
  }

  @GetMapping("/transactions")
  @Operation(summary = "分页查询库存流水")
  public Result<PageResult<StockDtos.StockTransactionResponse>> listTransactions(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "流水类型：IN/PICK/BACKFLUSH/RETURN/TRANSFER/COUNT_ADJUST/SCRAP")
          @RequestParam(required = false)
          String transType,
      @Parameter(description = "物料ID") @RequestParam(required = false) Long itemId,
      @Parameter(description = "工单ID") @RequestParam(required = false) Long orderId) {
    return Resp.ok(stockService.listTransactions(page, pageSize, transType, itemId, orderId));
  }
}
