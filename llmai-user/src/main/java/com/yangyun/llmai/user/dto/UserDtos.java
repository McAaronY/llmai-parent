package com.yangyun.llmai.user.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/** 用户管理数据传输对象。 */
public class UserDtos {

  /** 手机号：11 位中国大陆手机号。 */
  private static final String PHONE_PATTERN = "^1[3-9]\\d{9}$";

  /** 身份证：18 位（末位可为 X/x）。 */
  private static final String ID_CARD_PATTERN = "^\\d{17}[\\dXx]$";

  /** 银行卡：16~19 位数字。 */
  private static final String BANK_CARD_PATTERN = "^\\d{16,19}$";

  /** 招聘来源白名单。 */
  private static final String RECRUIT_SOURCE_PATTERN =
      "campus|social|referral|headhunter|internal|other";

  /** 账号状态白名单。 */
  private static final String STATUS_PATTERN = "enabled|disabled";

  /** 角色白名单：users.role 仅支持 user/admin。 */
  private static final String ROLE_PATTERN = "user|admin";

  /** 新建用户请求（同时创建 users 与 user_profiles）。 */
  @Data
  public static class CreateUserRequest {
    @NotBlank(message = "用户名不能为空")
    @Size(min = 3, max = 50, message = "用户名长度需在 3~50 之间")
    @Pattern(regexp = "^[A-Za-z0-9_.-]+$", message = "用户名只能包含字母、数字、下划线、点和短横线")
    private String username;

    @Pattern(regexp = ROLE_PATTERN, message = "角色不合法，仅支持 user/admin")
    private String role;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 enabled/disabled")
    private String status;

    /** 以下为资料字段，均可选。 */
    @Size(max = 50, message = "真实姓名长度不能超过 50")
    private String realName;

    @Pattern(regexp = PHONE_PATTERN, message = "手机号格式不正确")
    private String phone;

    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱长度不能超过 100")
    private String email;

    @Pattern(regexp = ID_CARD_PATTERN, message = "身份证号格式不正确，需为 18 位")
    private String idCard;

    @Pattern(regexp = BANK_CARD_PATTERN, message = "银行卡号格式不正确，需为 16~19 位数字")
    private String bankCard;

    @Size(max = 100, message = "开户行长度不能超过 100")
    private String bankName;

    @Size(max = 100, message = "职位长度不能超过 100")
    private String position;

    @DecimalMin(value = "0", message = "工资不能为负数")
    @DecimalMax(value = "99999999.99", message = "工资超出允许范围")
    private BigDecimal salary;

    @Pattern(
        regexp = RECRUIT_SOURCE_PATTERN,
        message = "招聘来源不合法，仅支持 campus/social/referral/headhunter/internal/other")
    private String recruitSource;

    private Date entryDate;

    /** 简历 Markdown 文本。 */
    private String resumeMarkdown;

    /** 简历文件对象键（先通过 /api/storage/upload 上传拿到 objectKey）。 */
    @Size(max = 500, message = "简历文件对象键长度不能超过 500")
    private String resumeFileKey;

    @Size(max = 500, message = "扩展字段1 长度不能超过 500")
    private String ext1;

    @Size(max = 500, message = "扩展字段2 长度不能超过 500")
    private String ext2;

    @Size(max = 500, message = "扩展字段3 长度不能超过 500")
    private String ext3;
  }

  /**
   * 更新用户请求。
   *
   * <p>仅传入的字段会被更新（null 表示不改）；账号状态请走启用/禁用专用接口。
   */
  @Data
  public static class UpdateUserRequest {
    @Pattern(regexp = ROLE_PATTERN, message = "角色不合法，仅支持 user/admin")
    private String role;

    @Size(max = 50, message = "真实姓名长度不能超过 50")
    private String realName;

    @Pattern(regexp = PHONE_PATTERN, message = "手机号格式不正确")
    private String phone;

    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱长度不能超过 100")
    private String email;

    @Pattern(regexp = ID_CARD_PATTERN, message = "身份证号格式不正确，需为 18 位")
    private String idCard;

    @Pattern(regexp = BANK_CARD_PATTERN, message = "银行卡号格式不正确，需为 16~19 位数字")
    private String bankCard;

    @Size(max = 100, message = "开户行长度不能超过 100")
    private String bankName;

    @Size(max = 100, message = "职位长度不能超过 100")
    private String position;

    @DecimalMin(value = "0", message = "工资不能为负数")
    @DecimalMax(value = "99999999.99", message = "工资超出允许范围")
    private BigDecimal salary;

    @Pattern(
        regexp = RECRUIT_SOURCE_PATTERN,
        message = "招聘来源不合法，仅支持 campus/social/referral/headhunter/internal/other")
    private String recruitSource;

    private Date entryDate;

    private String resumeMarkdown;

    @Size(max = 500, message = "简历文件对象键长度不能超过 500")
    private String resumeFileKey;

    @Size(max = 500, message = "扩展字段1 长度不能超过 500")
    private String ext1;

    @Size(max = 500, message = "扩展字段2 长度不能超过 500")
    private String ext2;

    @Size(max = 500, message = "扩展字段3 长度不能超过 500")
    private String ext3;
  }

  /**
   * 用户修改自己信息的请求（自助接口，登录即可调用）。
   *
   * <p><b>字段权限</b>：仅开放联系方式与简历等本人可维护的内容。
   *
   * <p><b>刻意不开放</b>的字段：{@code role}、{@code status}（篡改即可提权/解禁）、 {@code salary}、{@code
   * position}、{@code recruitSource}、{@code entryDate} （属人事管理信息，只能由管理员在后台维护）。
   */
  @Data
  public static class UpdateSelfRequest {
    @Size(max = 50, message = "真实姓名长度不能超过 50")
    private String realName;

    @Pattern(regexp = PHONE_PATTERN, message = "手机号格式不正确")
    private String phone;

    @Email(message = "邮箱格式不正确")
    @Size(max = 100, message = "邮箱长度不能超过 100")
    private String email;

    @Pattern(regexp = ID_CARD_PATTERN, message = "身份证号格式不正确，需为 18 位")
    private String idCard;

    @Pattern(regexp = BANK_CARD_PATTERN, message = "银行卡号格式不正确，需为 16~19 位数字")
    private String bankCard;

    @Size(max = 100, message = "开户行长度不能超过 100")
    private String bankName;

    private String resumeMarkdown;

    @Size(max = 500, message = "简历文件对象键长度不能超过 500")
    private String resumeFileKey;

    @Size(max = 500, message = "扩展字段1 长度不能超过 500")
    private String ext1;

    @Size(max = 500, message = "扩展字段2 长度不能超过 500")
    private String ext2;

    @Size(max = 500, message = "扩展字段3 长度不能超过 500")
    private String ext3;
  }

  /** 启用 / 禁用请求。 */
  @Data
  public static class UpdateStatusRequest {
    @NotBlank(message = "状态不能为空")
    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 enabled/disabled")
    private String status;
  }

  /** 重置密码请求。 */
  @Data
  public static class ResetPasswordRequest {
    @NotBlank(message = "新密码不能为空")
    @Size(min = 5, max = 64, message = "新密码长度需在 5~64 之间")
    private String newPassword;
  }

  /**
   * 用户详情 / 列表项响应。
   *
   * <p>身份证与银行卡返回脱敏值（如 {@code 110***********1234}），不返回明文。
   */
  @Data
  public static class UserResponse {
    private Long id;
    private String username;
    private String role;
    private String status;
    private String realName;
    private String phone;
    private String email;
    private String idCard;
    private String bankCard;
    private String bankName;
    private String position;
    private BigDecimal salary;
    private String recruitSource;
    private Date entryDate;
    private String resumeMarkdown;
    private String resumeFileKey;
    private String ext1;
    private String ext2;
    private String ext3;
    private Date createdAt;
    private Date updatedAt;
  }
}
