package com.yangyun.app.controller.mes;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.mes.dto.DictDtos;
import com.yangyun.llmai.mes.dto.MasterDataDtos;
import com.yangyun.llmai.mes.service.MesDictService;
import com.yangyun.llmai.mes.service.MesLocationService;
import com.yangyun.llmai.mes.service.MesWorkCenterService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
 * MES 主数据接口：工作中心、线边库位、统一字典。
 *
 * <p>三者都是被业务表引用的基础数据，停用前都要确认无引用， 因此本控制器的写接口只做「停用」不提供物理删除。
 */
@Slf4j
@Validated
@RestController
@RequestMapping("/api/mes")
@RequiredArgsConstructor
@Tag(name = "MES 主数据", description = "工作中心、线边库位、统一字典")
public class MesMasterDataController {

  private final MesWorkCenterService workCenterService;
  private final MesLocationService locationService;
  private final MesDictService dictService;

  @PostMapping("/work-centers")
  @Operation(summary = "创建工作中心")
  public Result<IdResponse> createWorkCenter(
      @Valid @RequestBody MasterDataDtos.CreateWorkCenterRequest req) {
    return Resp.ok(IdResponse.of(workCenterService.create(req)));
  }

  @PutMapping("/work-centers/{id}")
  @Operation(summary = "更新工作中心")
  public Result<Void> updateWorkCenter(
      @PathVariable Long id, @Valid @RequestBody MasterDataDtos.UpdateWorkCenterRequest req) {
    workCenterService.update(id, req);
    return Resp.okMsg("ok");
  }

  @GetMapping("/work-centers")
  @Operation(summary = "分页查询工作中心")
  public Result<PageResult<MasterDataDtos.WorkCenterResponse>> listWorkCenters(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "类型：WORKSTATION/LINE/ROBOT_STATION") @RequestParam(required = false)
          String centerType,
      @Parameter(description = "编码或名称模糊搜索") @RequestParam(required = false) String keyword) {
    return Resp.ok(workCenterService.list(page, pageSize, centerType, keyword));
  }

  @PostMapping("/locations")
  @Operation(summary = "创建线边库位", description = "线边库位必须绑定工作中心")
  public Result<IdResponse> createLocation(
      @Valid @RequestBody MasterDataDtos.CreateLocationRequest req) {
    return Resp.ok(IdResponse.of(locationService.create(req)));
  }

  @PutMapping("/locations/{id}")
  @Operation(summary = "更新库位", description = "停用前须确认库位上已无库存")
  public Result<Void> updateLocation(
      @PathVariable Long id, @Valid @RequestBody MasterDataDtos.UpdateLocationRequest req) {
    locationService.update(id, req);
    return Resp.okMsg("ok");
  }

  @GetMapping("/locations")
  @Operation(summary = "分页查询库位")
  public Result<PageResult<MasterDataDtos.LocationResponse>> listLocations(
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "类型：LINE_SIDE/WAREHOUSE/QC_HOLD") @RequestParam(required = false)
          String locationType,
      @Parameter(description = "工作中心ID") @RequestParam(required = false) Long workCenterId,
      @Parameter(description = "编码或名称模糊搜索") @RequestParam(required = false) String keyword) {
    return Resp.ok(locationService.list(page, pageSize, locationType, workCenterId, keyword));
  }

  @PostMapping("/dicts")
  @Operation(summary = "创建字典项")
  public Result<IdResponse> createDict(@Valid @RequestBody DictDtos.CreateDictRequest req) {
    return Resp.ok(IdResponse.of(dictService.create(req)));
  }

  @PutMapping("/dicts/{id}")
  @Operation(summary = "更新字典项", description = "全局共享字典不允许修改")
  public Result<Void> updateDict(
      @PathVariable Long id, @Valid @RequestBody DictDtos.UpdateDictRequest req) {
    dictService.update(id, req);
    return Resp.okMsg("ok");
  }

  @PostMapping("/dicts/{id}/disable")
  @Operation(summary = "停用字典项", description = "停用而非删除，历史不良记录仍需能解释编码")
  public Result<Void> disableDict(@PathVariable Long id) {
    dictService.disable(id);
    return Resp.okMsg("ok");
  }

  @GetMapping("/dicts")
  @Operation(summary = "分页查询字典")
  public Result<PageResult<DictDtos.DictResponse>> listDicts(
      @RequestParam @NotBlank(message = "字典类型不能为空") String dictType,
      @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码必须大于 0") int page,
      @RequestParam(defaultValue = "20")
          @Min(value = 1, message = "每页条数必须大于 0")
          @Max(value = 100, message = "每页条数不能超过 100")
          int pageSize,
      @Parameter(description = "编码或显示名模糊搜索") @RequestParam(required = false) String keyword) {
    return Resp.ok(dictService.list(page, pageSize, dictType, keyword));
  }
}
