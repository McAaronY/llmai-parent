package com.yangyun.app.controller;

import com.yangyun.app.security.SecurityUtils;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.user.dto.UserDtos;
import com.yangyun.llmai.user.service.UserAdminService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户自助接口：登录用户查看 / 修改自己的信息。
 *
 * <p>落在 {@code /api/users/me}，只需登录（{@code /api/**} 已要求 Bearer JWT），不要求 ADMIN 角色， 与后台管理接口 {@code
 * /api/admin/users/**} 严格区分。
 *
 * <p>用户身份一律取 SecurityContext 中的 JWT（{@link SecurityUtils#getCurrentUserId()}），不接受前端传 userId，
 * 避免越权修改他人资料。
 */
@Slf4j
@RestController
@RequestMapping("/api/users/me")
@RequiredArgsConstructor
@Tag(name = "用户自助", description = "登录用户查看与修改自己的信息（简历 / 联系方式等）")
public class UserSelfController {

  private final UserAdminService userAdminService;

  @GetMapping
  @Operation(summary = "查看我的信息", description = "身份证、银行卡返回脱敏值")
  public Result<UserDtos.UserResponse> getMyProfile() {
    return Resp.ok(userAdminService.getMyProfile(currentUserId()));
  }

  @PutMapping
  @Operation(summary = "修改我的信息", description = "仅可修改联系方式、证件、简历与扩展字段；角色、状态、工资、职位、招聘来源、入职日期不可自改")
  public Result<Void> updateMyProfile(@Valid @RequestBody UserDtos.UpdateSelfRequest req) {
    userAdminService.updateMyProfile(currentUserId(), req);
    return Resp.okMsg("ok");
  }

  /** 当前登录用户 ID（JWT 的 user_id claim）。 */
  private Long currentUserId() {
    return Long.valueOf(SecurityUtils.getCurrentUserId());
  }
}
