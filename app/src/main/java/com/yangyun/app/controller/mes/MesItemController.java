package com.yangyun.app.controller.mes;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.ItemDtos;
import com.yangyun.llmai.mes.service.MesItemService;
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
 * MES 物料主数据接口。
 *
 * <p>响应统一为 {@link Result}（{@code code}/{@code message}/{@code data}），HTTP 状态保持 200， 业务错误由 {@code
 * body.code} 表达。
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/mes/items")
@RequiredArgsConstructor
@Tag(name = "MES 物料主数据", description = "物料编码、追溯粒度、保质期等主数据维护")
public class MesItemController {

  private final MesItemService itemService;

  @PostMapping
  @Operation(summary = "创建物料")
  public Result<IdResponse> create(@Valid @RequestBody ItemDtos.CreateItemRequest req) {
    return Resp.ok(IdResponse.of(itemService.create(req)));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新物料")
  public Result<Void> update(
      @PathVariable Long id, @Valid @RequestBody ItemDtos.UpdateItemRequest req) {
    itemService.update(id, req);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}")
  @Operation(summary = "查询物料详情")
  public Result<ItemDtos.ItemResponse> getDetail(@PathVariable Long id) {
    return Resp.ok(itemService.getById(id));
  }

  @GetMapping
  @Operation(summary = "分页查询物料")
  public Result<PageResult<ItemDtos.ItemResponse>> list(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "物料类型：RAW/SEMI/FINISHED/AUXILIARY") @RequestParam(required = false)
          String itemType,
      @Parameter(description = "追溯粒度：NONE/BATCH/SN") @RequestParam(required = false)
          String traceType,
      @Parameter(description = "编码或名称模糊搜索") @RequestParam(required = false) String keyword) {
    return Resp.ok(itemService.list(page, pageSize, itemType, traceType, keyword));
  }
}
