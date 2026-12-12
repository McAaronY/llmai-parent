package com.yangyun.app.controller.mes;

import com.yangyun.app.security.SecurityUtils;
import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.QualityInspectionDtos;
import com.yangyun.llmai.mes.service.QualityInspectionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 制造执行系统 - 质量检验管理接口。
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。 HTTP 状态保持 200，业务错误由
 * {@code body.code} 表达。
 *
 * @deprecated 一期 MES 重构已由设计文档《MES 系统模块与数据表设计说明》重新建模， 本接口基于旧表 {@code
 *     mes_quality_inspections}，仅供前端平滑迁移期使用，不再新增功能。 请改用 {@code /api/mes/nonconforms}。旧表数据迁移映射见
 *     {@code app/src/main/resources/sql/migrations/015_mes_phase1.sql} 末尾说明。
 */
@Slf4j
@RestController
@RequestMapping("/api/mes/quality-inspections")
@RequiredArgsConstructor
@Tag(name = "MES 质量检验管理", description = "制造执行系统质量检验记录、结果登记、质量分析等功能")
@Deprecated
public class QualityInspectionController {

  private final QualityInspectionService qualityInspectionService;

  @PostMapping
  @Operation(summary = "创建质量检验记录")
  public Result<IdResponse> create(
      @Valid @RequestBody QualityInspectionDtos.CreateQualityInspectionRequest req) {
    req.setInspectorId(Long.parseLong(SecurityUtils.getCurrentUserId()));
    Long id = qualityInspectionService.createQualityInspection(req);
    return Resp.ok(IdResponse.of(id));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新质量检验记录")
  public Result<Void> update(
      @PathVariable Long id,
      @Valid @RequestBody QualityInspectionDtos.UpdateQualityInspectionRequest req) {
    qualityInspectionService.updateQualityInspection(id, req);
    return Resp.okMsg("ok");
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除质量检验记录")
  public Result<Void> delete(@PathVariable Long id) {
    qualityInspectionService.deleteQualityInspection(id);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}")
  @Operation(summary = "获取质量检验记录详情")
  public Result<QualityInspectionDtos.QualityInspectionResponse> getById(@PathVariable Long id) {
    return Resp.ok(qualityInspectionService.getQualityInspectionById(id));
  }

  @GetMapping
  @Operation(summary = "查询质量检验记录列表")
  public Result<PageResult<QualityInspectionDtos.QualityInspectionResponse>> list(
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "20") int pageSize,
      @RequestParam(required = false) Long workOrderId,
      @RequestParam(required = false) String result,
      @RequestParam(required = false) java.util.Date inspectionDateFrom,
      @RequestParam(required = false) java.util.Date inspectionDateTo) {
    return Resp.ok(
        qualityInspectionService.listQualityInspections(
            page, pageSize, workOrderId, result, inspectionDateFrom, inspectionDateTo));
  }

  @PostMapping("/{id}/complete")
  @Operation(summary = "完成质量检验")
  public Result<Void> complete(
      @PathVariable Long id,
      @RequestParam Integer qualifiedQuantity,
      @RequestParam Integer unqualifiedQuantity,
      @RequestParam String result,
      @RequestParam(required = false) String defectDescription,
      @RequestParam(required = false) String handlingAdvice) {
    qualityInspectionService.completeQualityInspection(
        id, qualifiedQuantity, unqualifiedQuantity, result, defectDescription, handlingAdvice);
    return Resp.okMsg("ok");
  }

  @GetMapping("/summary/{workOrderId}")
  @Operation(summary = "获取工单质量检验汇总")
  public Result<QualityInspectionDtos.QualitySummaryResponse> getQualitySummary(
      @PathVariable Long workOrderId) {
    return Resp.ok(qualityInspectionService.getQualitySummaryByWorkOrder(workOrderId));
  }
}
