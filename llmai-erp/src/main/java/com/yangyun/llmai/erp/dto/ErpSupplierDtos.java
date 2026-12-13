package com.yangyun.llmai.erp.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Date;
import lombok.Data;

/** ERP 供应商的请求与响应对象。 */
public class ErpSupplierDtos {

  /** 状态合法值。 */
  private static final String STATUS_PATTERN = "ACTIVE|INACTIVE|BLOCKED";

  /** 编码字符集。 */
  private static final String CODE_PATTERN = "^[A-Za-z0-9_-]+$";

  /** 手机号格式，允许为空。 */
  private static final String PHONE_PATTERN = "^$|^1[3-9]\\d{9}$";

  @Data
  public static class CreateSupplierRequest {

    @NotBlank(message = "供应商编码不能为空")
    @Size(max = 64, message = "供应商编码长度需在 1~64 之间")
    @Pattern(regexp = CODE_PATTERN, message = "供应商编码只能包含字母、数字、下划线与中划线")
    private String supplierCode;

    @NotBlank(message = "供应商名称不能为空")
    @Size(max = 200, message = "供应商名称长度需在 1~200 之间")
    private String supplierName;

    @Size(max = 64, message = "联系人长度不能超过 64")
    private String contactPerson;

    @Pattern(regexp = PHONE_PATTERN, message = "手机号格式不正确")
    private String contactPhone;

    @Size(max = 300, message = "地址长度不能超过 300")
    private String address;

    @Size(max = 64, message = "纳税人识别号长度不能超过 64")
    private String taxNo;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 ACTIVE/INACTIVE/BLOCKED")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class UpdateSupplierRequest {

    @NotBlank(message = "供应商名称不能为空")
    @Size(max = 200, message = "供应商名称长度需在 1~200 之间")
    private String supplierName;

    @Size(max = 64, message = "联系人长度不能超过 64")
    private String contactPerson;

    @Pattern(regexp = PHONE_PATTERN, message = "手机号格式不正确")
    private String contactPhone;

    @Size(max = 300, message = "地址长度不能超过 300")
    private String address;

    @Size(max = 64, message = "纳税人识别号长度不能超过 64")
    private String taxNo;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 ACTIVE/INACTIVE/BLOCKED")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class SupplierQuery {

    private Integer page = 1;
    private Integer pageSize = 20;
    private String keyword;
    private String status;
  }

  @Data
  public static class SupplierResponse {

    private Long id;
    private String supplierCode;
    private String supplierName;
    private String contactPerson;
    private String contactPhone;
    private String address;
    private String taxNo;
    private String status;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
    private Integer versionNo;
  }
}
