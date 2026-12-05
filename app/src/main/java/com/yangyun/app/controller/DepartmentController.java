package com.yangyun.app.controller;

import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.rbac.dto.DepartmentDtos;
import com.yangyun.llmai.rbac.service.DepartmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
 * 部门管理后台接口。
 *
 * <p>整组接口落在 {@code /api/admin/departments/**}，由 {@code SecurityConfig} 的 {@code hasRole("ADMIN")}
 * 统一保护。提供部门树 CRUD、成员维护、负责人指定，以及审批流程依赖的「按人查部门 / 取部门主管」。
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}），HTTP 状态保持 200。
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/departments")
@RequiredArgsConstructor
@Tag(name = "部门管理", description = "部门树 / 部门成员 / 负责人（需 ADMIN）")
public class DepartmentController {

  private final DepartmentService departmentService;

  // ============================================================
  //  部门
  // ============================================================

  @PostMapping
  @Operation(summary = "新增部门")
  public Result<DepartmentDtos.DepartmentResponse> create(
      @Valid @RequestBody DepartmentDtos.CreateDepartmentRequest req) {
    return Resp.ok(departmentService.create(req));
  }

  @PutMapping("/{id}")
  @Operation(summary = "修改部门（含调整上级部门）")
  public Result<DepartmentDtos.DepartmentResponse> update(
      @PathVariable Long id, @Valid @RequestBody DepartmentDtos.UpdateDepartmentRequest req) {
    return Resp.ok(departmentService.update(id, req));
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除部门（有下级或成员时拒绝）")
  public Result<Void> delete(@PathVariable Long id) {
    departmentService.delete(id);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}")
  @Operation(summary = "部门详情")
  public Result<DepartmentDtos.DepartmentResponse> getById(@PathVariable Long id) {
    return Resp.ok(departmentService.getById(id));
  }

  @GetMapping
  @Operation(summary = "部门列表（分页）")
  public Result<PageResult<DepartmentDtos.DepartmentResponse>> list(
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "20") int pageSize,
      @RequestParam(required = false) String keyword,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Long parentId) {
    return Resp.ok(departmentService.list(page, pageSize, keyword, status, parentId));
  }

  @GetMapping("/tree")
  @Operation(summary = "部门树")
  public Result<List<DepartmentDtos.DepartmentTreeNode>> tree(
      @RequestParam(required = false) String status) {
    return Resp.ok(departmentService.tree(status));
  }

  // ============================================================
  //  成员与负责人
  // ============================================================

  @PostMapping("/{id}/members")
  @Operation(summary = "批量添加部门成员（已存在则跳过）")
  public Result<List<DepartmentDtos.DepartmentMemberResponse>> addMembers(
      @PathVariable Long id, @Valid @RequestBody DepartmentDtos.AddMemberRequest req) {
    return Resp.ok(departmentService.addMembers(id, req));
  }

  @DeleteMapping("/{id}/members/{userId}")
  @Operation(summary = "移除部门成员")
  public Result<Void> removeMember(@PathVariable Long id, @PathVariable Long userId) {
    departmentService.removeMember(id, userId);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}/members")
  @Operation(summary = "部门成员列表")
  public Result<List<DepartmentDtos.DepartmentMemberResponse>> listMembers(@PathVariable Long id) {
    return Resp.ok(departmentService.listMembers(id));
  }

  @PutMapping("/{id}/leader")
  @Operation(summary = "指定/清空部门负责人（必须是该部门成员）")
  public Result<DepartmentDtos.DepartmentResponse> setLeader(
      @PathVariable Long id, @RequestBody DepartmentDtos.SetLeaderRequest req) {
    return Resp.ok(departmentService.setLeader(id, req.getLeaderId()));
  }

  // ============================================================
  //  按人查询（审批流程用）
  // ============================================================

  @GetMapping("/of-user/{userId}")
  @Operation(summary = "某人所属部门列表")
  public Result<List<DepartmentDtos.DepartmentResponse>> departmentsOfUser(
      @PathVariable Long userId) {
    return Resp.ok(departmentService.departmentsOfUser(userId));
  }
}
