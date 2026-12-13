package com.yangyun.llmai.erp.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/**
 * ERP 物料主数据（erp_item）的请求与响应对象。
 *
 * <p>校验分两层：注解负责格式（非空、长度、正则、范围），Service 负责业务规则 （编码唯一、换算率与采购单位的搭配是否合理）。
 */
public class ErpItemDtos {

  /** 物料类型合法值：原料/半成品/成品/辅料。 */
  private static final String ITEM_TYPE_PATTERN = "RAW|SEMI|FINISHED|AUXILIARY";

  /** 追溯粒度合法值：不追溯/批次/序列号。 */
  private static final String TRACE_TYPE_PATTERN = "NONE|BATCH|SN";

  /** 状态合法值：ERP 用大写三态，与 mes_item 的小写两态不同，映射规则见迁移脚本 018。 */
  private static final String STATUS_PATTERN = "ACTIVE|INACTIVE|OBSOLETE";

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

    @Size(max = 16, message = "采购单位长度不能超过 16")
    private String purchaseUnit;

    @DecimalMin(value = "0.000001", message = "换算率必须大于 0")
    private BigDecimal convertRatio;

    @NotNull(message = "是否外购不能为空")
    @Min(value = 0, message = "是否外购只能为 0 或 1")
    @Max(value = 1, message = "是否外购只能为 0 或 1")
    private Integer isPurchased;

    private Long defaultSupplierId;

    @DecimalMin(value = "0", message = "标准成本不能为负数")
    private BigDecimal standardCost;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 ACTIVE/INACTIVE/OBSOLETE")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class UpdateItemRequest {

    @NotNull(message = "乐观锁版本号不能为空")
    private Integer versionNo;

    @NotBlank(message = "物料名称不能为空")
    @Size(max = 200, message = "物料名称长度需在 1~200 之间")
    private String itemName;

    /**
     * 物料类型允许修改，但由 Service 校验是否已被 BOM 引用。
     *
     * <p>类型从「外购」改成「自产」意味着要走 BOM 生产，改错会导致领料链路断掉。
     */
    @NotBlank(message = "物料类型不能为空")
    @Pattern(regexp = ITEM_TYPE_PATTERN, message = "物料类型不合法，仅支持 RAW/SEMI/FINISHED/AUXILIARY")
    private String itemType;

    @Size(max = 200, message = "规格型号长度不能超过 200")
    private String spec;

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

    @Size(max = 16, message = "采购单位长度不能超过 16")
    private String purchaseUnit;

    @DecimalMin(value = "0.000001", message = "换算率必须大于 0")
    private BigDecimal convertRatio;

    @NotNull(message = "是否外购不能为空")
    @Min(value = 0, message = "是否外购只能为 0 或 1")
    @Max(value = 1, message = "是否外购只能为 0 或 1")
    private Integer isPurchased;

    private Long defaultSupplierId;

    @DecimalMin(value = "0", message = "标准成本不能为负数")
    private BigDecimal standardCost;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 ACTIVE/INACTIVE/OBSOLETE")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class ItemQuery {

    /** 页码，从 1 开始。 */
    private Integer page = 1;

    /** 每页条数。 */
    private Integer pageSize = 20;

    /** 编码或名称的模糊匹配关键字。 */
    private String keyword;

    /** 按类型过滤。 */
    private String itemType;

    /** 按状态过滤。 */
    private String status;
  }

  @Data
  public static class ItemResponse {

    private Long id;
    private Long tenantId;
    private String itemCode;
    private String itemName;
    private String itemType;
    private String spec;
    private String unit;
    private String traceType;
    private Integer shelfLifeDays;
    private String defaultVersion;
    private String purchaseUnit;
    private BigDecimal convertRatio;
    private Integer isPurchased;
    private Long defaultSupplierId;
    private BigDecimal standardCost;
    private String status;
    private String remark;
    private Long createdBy;
    private Date createdAt;
    private Long updatedBy;
    private Date updatedAt;
    private Integer versionNo;
  }
}
