package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Date;
import lombok.Data;

/** 统一字典（mes_dict）的请求与响应对象。 */
public class DictDtos {

  /** 字典类型合法值，禁止在业务表里写死字符串。 */
  private static final String DICT_TYPE_PATTERN =
      "DEFECT_CODE|DOWN_REASON|OP_TYPE|REPORT_TYPE|DISPOSITION";

  /** 字典编码字符集。 */
  private static final String CODE_PATTERN = "^[A-Za-z0-9_-]+$";

  @Data
  public static class CreateDictRequest {

    @NotBlank(message = "字典类型不能为空")
    @Pattern(
        regexp = DICT_TYPE_PATTERN,
        message = "字典类型不合法，仅支持 DEFECT_CODE/DOWN_REASON/OP_TYPE/REPORT_TYPE/DISPOSITION")
    private String dictType;

    @NotBlank(message = "字典编码不能为空")
    @Size(max = 32, message = "字典编码长度需在 1~32 之间")
    @Pattern(regexp = CODE_PATTERN, message = "字典编码只能包含字母、数字、下划线与中划线")
    private String dictCode;

    @NotBlank(message = "字典显示名不能为空")
    @Size(max = 200, message = "字典显示名长度需在 1~200 之间")
    private String dictLabel;

    @Min(value = 0, message = "排序号不能为负数")
    private Integer sortOrder;

    @Size(max = 32, message = "父级编码长度不能超过 32")
    private String parentCode;

    /** 扩展属性，JSON 文本。 */
    @Size(max = 2000, message = "扩展属性长度不能超过 2000")
    private String extAttr;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class UpdateDictRequest {

    @Size(max = 200, message = "字典显示名长度需在 1~200 之间")
    private String dictLabel;

    @Min(value = 0, message = "排序号不能为负数")
    private Integer sortOrder;

    @Size(max = 32, message = "父级编码长度不能超过 32")
    private String parentCode;

    @Size(max = 2000, message = "扩展属性长度不能超过 2000")
    private String extAttr;

    @Pattern(regexp = "active|disabled", message = "状态不合法，仅支持 active/disabled")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class DictResponse {

    private Long id;
    private String dictType;
    private String dictCode;
    private String dictLabel;
    private Integer sortOrder;
    private String parentCode;
    private String extAttr;
    private String status;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
  }
}
