package com.yangyun.app.controller.admin;

import com.yangyun.llmai.common.web.IdResponse;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.user.dto.UserDtos;
import com.yangyun.llmai.user.service.UserAdminService;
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

/**
 * 用户管理后台接口。
 *
 * <p>整组接口落在 {@code /api/admin/users/**}，由 {@code SecurityConfig} 的 {@code hasRole("ADMIN")} 强制保护。
 * 提供：用户增删查改、分页列表、启用/禁用、重置密码，以及员工资料（简历 / 招聘来源 / 工资 / 职位）维护。
 *
 * <p>所有响应统一为 {@link Result} 结构（{@code code}/{@code message}/{@code data}）。
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/users")
@RequiredArgsConstructor
@Tag(name = "用户管理", description = "后台用户增删查改、列表、启用禁用、员工资料维护（需 ADMIN）")
public class UserAdminController {

  private final UserAdminService userAdminService;

  @PostMapping
  @Operation(summary = "新建用户", description = "同时创建账号与员工档案；初始密码固定为 12345")
  public Result<IdResponse> create(@Valid @RequestBody UserDtos.CreateUserRequest req) {
    return Resp.ok(IdResponse.of(userAdminService.createUser(req)));
  }

  @PutMapping("/{id}")
  @Operation(summary = "更新用户", description = "仅更新传入字段；状态变更请调用启用/禁用接口")
  public Result<Void> update(
      @PathVariable Long id, @Valid @RequestBody UserDtos.UpdateUserRequest req) {
    userAdminService.updateUser(id, req);
    return Resp.okMsg("ok");
  }

  @DeleteMapping("/{id}")
  @Operation(summary = "删除用户（逻辑删除）", description = "档案置 deleted=1，账号置 status=deleted 并立即下线")
  public Result<Void> delete(@PathVariable Long id) {
    userAdminService.deleteUser(id);
    return Resp.okMsg("ok");
  }

  @GetMapping("/{id}")
  @Operation(summary = "用户详情", description = "身份证、银行卡返回脱敏值")
  public Result<UserDtos.UserResponse> getById(@PathVariable Long id) {
    return Resp.ok(userAdminService.getUserDetail(id));
  }

  @GetMapping
  @Operation(summary = "用户分页列表", description = "username 支持用户名/姓名/手机号模糊匹配")
  public Result<PageResult<UserDtos.UserResponse>> list(
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "20") int pageSize,
      @RequestParam(required = false) String username,
      @RequestParam(required = false) String role,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String position,
      @RequestParam(required = false) String recruitSource) {
    return Resp.ok(
        userAdminService.listUsers(
            page, pageSize, username, role, status, position, recruitSource));
  }

  @PutMapping("/{id}/status")
  @Operation(summary = "启用 / 禁用用户", description = "禁用后立即清除该用户全部登录会话")
  public Result<Void> updateStatus(
      @PathVariable Long id, @Valid @RequestBody UserDtos.UpdateStatusRequest req) {
    userAdminService.updateStatus(id, req.getStatus());
    return Resp.okMsg("ok");
  }

  @PutMapping("/{id}/password")
  @Operation(summary = "重置用户密码", description = "重置后该用户所有登录会话立即失效")
  public Result<Void> resetPassword(
      @PathVariable Long id, @Valid @RequestBody UserDtos.ResetPasswordRequest req) {
    userAdminService.resetPassword(id, req.getNewPassword());
    return Resp.okMsg("ok");
  }
}
