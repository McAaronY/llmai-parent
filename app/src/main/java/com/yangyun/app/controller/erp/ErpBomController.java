package com.yangyun.app.controller.erp;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.erp.dto.ErpBomDtos.BomQuery;
import com.yangyun.llmai.erp.dto.ErpBomDtos.BomResponse;
import com.yangyun.llmai.erp.dto.ErpBomDtos.CreateBomRequest;
import com.yangyun.llmai.erp.service.ErpBomService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * ERP BOM 接口。
 *
 * <p>分组 {@code ERP-BOM}。
 *
 * <p>BOM 是产品的配方表，属于静态资料：它不产生工单， 而是工单算用料时来查阅的字典。
 */
@RestController
@RequestMapping("/api/erp/boms")
@RequiredArgsConstructor
@Tag(name = "ERP-BOM", description = "产品物料清单，支持多层")
public class ErpBomController {

  private final ErpBomService bomService;

  @PostMapping
  @Operation(summary = "创建 BOM（明细用 children 嵌套提交）")
  public Result<IdResponse> create(@Valid @RequestBody CreateBomRequest req) {
    return Resp.ok(IdResponse.of(bomService.create(req)));
  }

  @PutMapping("/{id}/status")
  @Operation(summary = "变更 BOM 状态（DRAFT/ACTIVE/OBSOLETE）")
  public Result<Void> changeStatus(@PathVariable Long id, @RequestParam String status) {
    bomService.changeStatus(id, status);
    return Resp.okMsg("状态已更新");
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除 BOM（生效中的不允许删除）")
  public Result<Void> delete(@PathVariable Long id) {
    bomService.delete(id);
    return Resp.okMsg("删除成功");
  }

  @GetMapping
  @Operation(summary = "分页查询 BOM")
  public Result<PageResult<BomResponse>> page(BomQuery query) {
    return Resp.ok(bomService.page(query));
  }

  @GetMapping("/{id}")
  @Operation(summary = "查 BOM 详情（含明细树）")
  public Result<BomResponse> get(@PathVariable Long id) {
    return Resp.ok(bomService.get(id));
  }

  @GetMapping("/active")
  @Operation(summary = "查某产品当前生效的 BOM")
  public Result<BomResponse> getActive(@RequestParam Long itemId) {
    return Resp.ok(bomService.getActiveByItem(itemId));
  }
}
