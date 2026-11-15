package com.yangyun.app.controller;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.rbac.dto.RbacDtos;
import com.yangyun.llmai.rbac.service.RbacService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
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

import java.util.List;

/**
 * 角色权限管理（RBAC）后台接口。
 *
 * <p>整组接口落在 {@code /api/admin/rbac/**}，由 {@code SecurityConfig} 的
 * {@code hasRole("ADMIN")} 强制保护。提供：角色分组、角色、用户-角色授权、
 * API 权限点的 CRUD。</p>
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/rbac")
@RequiredArgsConstructor
@Tag(name = "角色权限管理", description = "RBAC：角色分组 / 角色 / 用户授权 / API 权限点（需 ADMIN）")
public class RbacController {

    private final RbacService rbacService;

    // ============================================================
    //  角色分组
    // ============================================================

    @GetMapping("/role-groups")
    @Operation(summary = "角色分组列表（含每组角色数）")
    public Result<List<RbacDtos.RoleGroupResponse>> listRoleGroups() {
        return Resp.ok(rbacService.listRoleGroups());
    }

    @PostMapping("/role-groups")
    @Operation(summary = "新建角色分组")
    public Result<IdResponse> createRoleGroup(@Valid @RequestBody RbacDtos.CreateRoleGroupRequest req) {
        return Resp.ok(IdResponse.of(rbacService.createRoleGroup(req)));
    }

    @PutMapping("/role-groups/{id}")
    @Operation(summary = "更新角色分组")
    public Result<Void> updateRoleGroup(@PathVariable Long id,
            @Valid @RequestBody RbacDtos.UpdateRoleGroupRequest req) {
        rbacService.updateRoleGroup(id, req);
        return Resp.okMsg("ok");
    }

    @DeleteMapping("/role-groups/{id}")
    @Operation(summary = "删除角色分组（组下有角色时禁止）")
    public Result<Void> deleteRoleGroup(@PathVariable Long id) {
        rbacService.deleteRoleGroup(id);
        return Resp.okMsg("ok");
    }

    // ============================================================
    //  角色
    // ============================================================

    @GetMapping("/roles")
    @Operation(summary = "角色列表（可按分组过滤）")
    public Result<List<RbacDtos.RoleResponse>> listRoles(
            @RequestParam(required = false) Long groupId) {
        return Resp.ok(rbacService.listRoles(groupId));
    }

    @PostMapping("/roles")
    @Operation(summary = "新建角色")
    public Result<IdResponse> createRole(@Valid @RequestBody RbacDtos.CreateRoleRequest req) {
        return Resp.ok(IdResponse.of(rbacService.createRole(req)));
    }

    @PutMapping("/roles/{id}")
    @Operation(summary = "更新角色")
    public Result<Void> updateRole(@PathVariable Long id,
            @Valid @RequestBody RbacDtos.UpdateRoleRequest req) {
        rbacService.updateRole(id, req);
        return Resp.okMsg("ok");
    }

    @DeleteMapping("/roles/{id}")
    @Operation(summary = "删除角色（内置角色/已授权角色禁止）")
    public Result<Void> deleteRole(@PathVariable Long id) {
        rbacService.deleteRole(id);
        return Resp.okMsg("ok");
    }

    // ============================================================
    //  用户-角色授权
    // ============================================================

    @GetMapping("/users/{userId}/roles")
    @Operation(summary = "查询用户已绑定的角色")
    public Result<List<RbacDtos.RoleResponse>> listUserRoles(@PathVariable Long userId) {
        return Resp.ok(rbacService.listUserRoles(userId));
    }

    @PutMapping("/users/{userId}/roles")
    @Operation(summary = "给用户批量绑定角色（覆盖式）")
    public Result<Void> assignRoles(@PathVariable Long userId,
            @Valid @RequestBody RbacDtos.AssignRolesRequest req) {
        rbacService.assignRoles(userId, req.getRoleIds());
        return Resp.okMsg("ok");
    }

    // ============================================================
    //  API 权限点
    // ============================================================

    @GetMapping("/api-permissions")
    @Operation(summary = "API 权限点列表")
    public Result<List<RbacDtos.ApiPermissionResponse>> listApiPermissions(
            @RequestParam(required = false) String method,
            @RequestParam(required = false) String path) {
        return Resp.ok(rbacService.listApiPermissions(method, path));
    }

    @PostMapping("/api-permissions")
    @Operation(summary = "新建 API 权限点")
    public Result<IdResponse> createApiPermission(
            @Valid @RequestBody RbacDtos.CreateApiPermissionRequest req) {
        return Resp.ok(IdResponse.of(rbacService.createApiPermission(req)));
    }

    @PutMapping("/api-permissions/{id}")
    @Operation(summary = "更新 API 权限点")
    public Result<Void> updateApiPermission(@PathVariable Long id,
            @Valid @RequestBody RbacDtos.UpdateApiPermissionRequest req) {
        rbacService.updateApiPermission(id, req);
        return Resp.okMsg("ok");
    }

    @DeleteMapping("/api-permissions/{id}")
    @Operation(summary = "删除 API 权限点")
    public Result<Void> deleteApiPermission(@PathVariable Long id) {
        rbacService.deleteApiPermission(id);
        return Resp.okMsg("ok");
    }
}