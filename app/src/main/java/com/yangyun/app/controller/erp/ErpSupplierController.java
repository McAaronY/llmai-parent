package com.yangyun.app.controller.erp;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.erp.dto.ErpSupplierDtos.CreateSupplierRequest;
import com.yangyun.llmai.erp.dto.ErpSupplierDtos.SupplierQuery;
import com.yangyun.llmai.erp.dto.ErpSupplierDtos.SupplierResponse;
import com.yangyun.llmai.erp.dto.ErpSupplierDtos.UpdateSupplierRequest;
import com.yangyun.llmai.erp.service.ErpSupplierService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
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
 * ERP 供应商接口。
 *
 * <p>分组 {@code ERP-供应商}，与 MES 接口分开，便于前端按系统对接。
 */
@RestController
@RequestMapping("/api/erp/suppliers")
@RequiredArgsConstructor
@Tag(name = "ERP-供应商", description = "供应商档案维护")
public class ErpSupplierController {

  private final ErpSupplierService supplierService;

  @PostMapping
  @Operation(summary = "创建供应商")
  public Result<IdResponse> create(@Valid @RequestBody CreateSupplierRequest req) {
    return Resp.ok(IdResponse.of(supplierService.create(req)));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新供应商")
  public Result<Void> update(@PathVariable Long id, @Valid @RequestBody UpdateSupplierRequest req) {
    supplierService.update(id, req);
    return Resp.okMsg("更新成功");
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除供应商")
  public Result<Void> delete(@PathVariable Long id) {
    supplierService.delete(id);
    return Resp.okMsg("删除成功");
  }

  @GetMapping
  @Operation(summary = "分页查询供应商")
  public Result<PageResult<SupplierResponse>> page(SupplierQuery query) {
    return Resp.ok(supplierService.page(query));
  }

  @GetMapping("/selectable")
  @Operation(summary = "查可用供应商（供下拉选择）")
  public Result<List<SupplierResponse>> selectable() {
    List<SupplierResponse> list =
        supplierService.listSelectable().stream()
            .map(entity -> supplierService.get(entity.getId()))
            .toList();
    return Resp.ok(list);
  }

  @GetMapping("/{id}")
  @Operation(summary = "查供应商详情")
  public Result<SupplierResponse> get(@PathVariable Long id) {
    return Resp.ok(supplierService.get(id));
  }
}
