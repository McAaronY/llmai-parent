package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/** 物料主数据（mes_item）的请求与响应对象。 */
public class ItemDtos {

  /** 物料类型合法值：原材料/半成品/成品/辅料。 */
  private static final String ITEM_TYPE_PATTERN = "RAW|SEMI|FINISHED|AUXILIARY";

  /** 追溯粒度合法值：不追溯/批次/序列号。 */
  private static final String TRACE_TYPE_PATTERN = "NONE|BATCH|SN";

  /** 状态合法值。 */
  private static final String STATUS_PATTERN = "active|disabled";

  /** 编码类字段的字符集：字母、数字、下划线、中划线。 */
  private static final String CODE_PATTERN = "^[A-Za-z0-9_-]+$";

  @Data
  public static class CreateItemRequest {

    @NotBlank(message = "物料编码不能为空")
    @Size(max = 64, message = "物料编码长度需在 1~64 之间")
    @Pattern(regexp = CODE_PATTERN, message = "物料编码只能包含字母、数字、下划线与中划线")
    private String itemCode;

    @NotBlank(message = "物料名称不能为空")
    @Size(max = 200, message = "物料名称长度需在 1~200 之间")
    private String itemName;

    @NotBlank(message = "物料类型不能为空")
    @Pattern(regexp = ITEM_TYPE_PATTERN, message = "物料类型不合法，仅支持 RAW/SEMI/FINISHED/AUXILIARY")
    private String itemType;

    @Size(max = 200, message = "规格型号长度不能超过 200")
    private String spec;

    @NotBlank(message = "计量单位不能为空")
    @Size(max = 16, message = "计量单位长度需在 1~16 之间")
    private String unit;

    @NotBlank(message = "追溯粒度不能为空")
    @Pattern(regexp = TRACE_TYPE_PATTERN, message = "追溯粒度不合法，仅支持 NONE/BATCH/SN")
    private String traceType;

    @NotNull(message = "保质期天数不能为空")
    @DecimalMin(value = "0", message = "保质期天数不能为负数")
    private Integer shelfLifeDays;

    @Size(max = 32, message = "默认版本号长度不能超过 32")
    private String defaultVersion;

    @DecimalMin(value = "0", message = "标准成本不能为负数")
    private BigDecimal standardCost;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /**
   * 更新物料请求。
   *
   * <p>字段全部可选，为 null 表示不改。
   */
  @Data
  public static class UpdateItemRequest {

    @Size(max = 200, message = "物料名称长度需在 1~200 之间")
    private String itemName;

    @Pattern(regexp = ITEM_TYPE_PATTERN, message = "物料类型不合法，仅支持 RAW/SEMI/FINISHED/AUXILIARY")
    private String itemType;

    @Size(max = 200, message = "规格型号长度不能超过 200")
    private String spec;

    @Size(max = 16, message = "计量单位长度需在 1~16 之间")
    private String unit;

    @Pattern(regexp = TRACE_TYPE_PATTERN, message = "追溯粒度不合法，仅支持 NONE/BATCH/SN")
    private String traceType;

    @DecimalMin(value = "0", message = "保质期天数不能为负数")
    private Integer shelfLifeDays;

    @Size(max = 32, message = "默认版本号长度不能超过 32")
    private String defaultVersion;

    @DecimalMin(value = "0", message = "标准成本不能为负数")
    private BigDecimal standardCost;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 active/disabled")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class ItemResponse {

    private Long id;
    private String itemCode;
    private String itemName;
    private String itemType;
    private String spec;
    private String unit;
    private String traceType;
    private Integer shelfLifeDays;
    private String defaultVersion;
    private BigDecimal standardCost;
    private String status;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
  }
}
