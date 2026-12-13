package com.yangyun.app.controller.erp;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ConfirmReceiptRequest;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.CreateReceiptRequest;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ReceiptQuery;
import com.yangyun.llmai.erp.dto.ErpReceiptDtos.ReceiptResponse;
import com.yangyun.llmai.erp.service.ErpPurchaseReceiptService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * ERP 采购入库接口。
 *
 * <p>分组 {@code ERP-采购入库}。
 *
 * <p>创建与确认是两个动作：创建只登记凭证（草稿），确认才写 MES 库存。 中间留出复核环节——录错了可以先改，一旦确认库存就变了。
 */
@RestController
@RequestMapping("/api/erp/purchase-receipts")
@RequiredArgsConstructor
@Tag(name = "ERP-采购入库", description = "采购入库单：向供应商买了什么，确认后写入库存")
public class ErpPurchaseReceiptController {

  private final ErpPurchaseReceiptService receiptService;

  @PostMapping
  @Operation(summary = "创建入库单（草稿，不动库存）")
  public Result<IdResponse> create(@Valid @RequestBody CreateReceiptRequest req) {
    return Resp.ok(IdResponse.of(receiptService.create(req)));
  }

  @PostMapping("/{id}/confirm")
  @Operation(summary = "确认入库（写 MES 库存，不可重复）")
  public Result<Void> confirm(
      @PathVariable Long id, @RequestBody(required = false) ConfirmReceiptRequest req) {
    receiptService.confirm(id, req == null ? new ConfirmReceiptRequest() : req);
    return Resp.okMsg("入库成功，库存已更新");
  }

  @PostMapping("/{id}/cancel")
  @Operation(summary = "作废入库单（仅草稿可作废）")
  public Result<Void> cancel(@PathVariable Long id) {
    receiptService.cancel(id);
    return Resp.okMsg("已作废");
  }

  @GetMapping
  @Operation(summary = "分页查询入库单")
  public Result<PageResult<ReceiptResponse>> page(ReceiptQuery query) {
    return Resp.ok(receiptService.page(query));
  }

  @GetMapping("/{id}")
  @Operation(summary = "查入库单详情（含明细）")
  public Result<ReceiptResponse> get(@PathVariable Long id) {
    return Resp.ok(receiptService.get(id));
  }
}
