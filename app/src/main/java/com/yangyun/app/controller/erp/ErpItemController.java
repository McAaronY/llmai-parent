package com.yangyun.app.controller.erp;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.erp.dto.ErpItemDtos.CreateItemRequest;
import com.yangyun.llmai.erp.dto.ErpItemDtos.ItemQuery;
import com.yangyun.llmai.erp.dto.ErpItemDtos.ItemResponse;
import com.yangyun.llmai.erp.dto.ErpItemDtos.UpdateItemRequest;
import com.yangyun.llmai.erp.dto.MaterialRequirementDtos.ExplosionResult;
import com.yangyun.llmai.erp.service.ErpBomExplosionService;
import com.yangyun.llmai.erp.service.ErpItemService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.math.BigDecimal;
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
 * ERP 物料主数据与用料计算接口。
 *
 * <p>分组 {@code ERP-物料}。
 *
 * <p>用料展开（{@code /explode}）不是物料的功能，放在这里是因为它与 BOM 强相关； 它是被动查询——没人要生产时不会调用。
 */
@RestController
@RequestMapping("/api/erp/items")
@RequiredArgsConstructor
@Tag(name = "ERP-物料", description = "物料主数据与 BOM 用料展开")
public class ErpItemController {

  private final ErpItemService itemService;
  private final ErpBomExplosionService explosionService;

  @PostMapping
  @Operation(summary = "创建物料")
  public Result<IdResponse> create(@Valid @RequestBody CreateItemRequest req) {
    return Resp.ok(IdResponse.of(itemService.create(req)));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新物料（编码不可改）")
  public Result<Void> update(@PathVariable Long id, @Valid @RequestBody UpdateItemRequest req) {
    itemService.update(id, req);
    return Resp.okMsg("更新成功");
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除物料（仅已淘汰的可删）")
  public Result<Void> delete(@PathVariable Long id) {
    itemService.delete(id);
    return Resp.okMsg("删除成功");
  }

  @GetMapping
  @Operation(summary = "分页查询物料")
  public Result<PageResult<ItemResponse>> page(ItemQuery query) {
    return Resp.ok(itemService.page(query));
  }

  @GetMapping("/{id}")
  @Operation(summary = "查物料详情")
  public Result<ItemResponse> get(@PathVariable Long id) {
    return Resp.ok(itemService.get(id));
  }

  @GetMapping("/explode")
  @Operation(summary = "按 BOM 展开用料：生产某产品 N 个需要哪些料", description = "递归展开多层 BOM，同一种料在多处使用会自动累加")
  public Result<ExplosionResult> explode(
      @RequestParam Long productId, @RequestParam BigDecimal quantity) {
    return Resp.ok(explosionService.explode(productId, quantity));
  }
}
