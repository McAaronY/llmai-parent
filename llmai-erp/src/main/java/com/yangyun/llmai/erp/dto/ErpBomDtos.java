package com.yangyun.llmai.erp.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import lombok.Data;

/**
 * ERP BOM 的请求与响应对象。
 *
 * <p>多层 BOM 的明细用树形结构提交：每个节点自带 children， 服务端按树深度写入 line_level 与 parent_bom_item_id。
 */
public class ErpBomDtos {

  /** BOM 状态合法值。 */
  private static final String STATUS_PATTERN = "DRAFT|ACTIVE|OBSOLETE";

  /** 版本号字符集。 */
  private static final String VERSION_PATTERN = "^[A-Za-z0-9_.-]+$";

  @Data
  public static class CreateBomRequest {

    @NotNull(message = "产品不能为空")
    private Long itemId;

    @NotBlank(message = "BOM 版本号不能为空")
    @Size(max = 32, message = "版本号长度需在 1~32 之间")
    @Pattern(regexp = VERSION_PATTERN, message = "版本号只能包含字母、数字、下划线、点与中划线")
    private String bomVersion;

    /** 基准产量，不填默认 1，表示用量按「1 个产品」计。 */
    @DecimalMin(value = "0.000001", message = "基准产量必须大于 0")
    private BigDecimal baseQty;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 DRAFT/ACTIVE/OBSOLETE")
    private String status;

    private Date effectiveDate;

    private Date expireDate;

    /** 明细树，至少一行。 */
    @NotNull(message = "BOM 明细不能为空")
    private List<BomItemNode> items;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** BOM 明细节点，children 为空表示叶子（外购件）。 */
  @Data
  public static class BomItemNode {

    @NotNull(message = "组件不能为空")
    private Long componentItemId;

    @NotNull(message = "单件用量不能为空")
    @DecimalMin(value = "0.000001", message = "单件用量必须大于 0")
    private BigDecimal qtyPer;

    @DecimalMin(value = "0", message = "损耗率不能为负数")
    @DecimalMax(value = "1", message = "损耗率不能超过 100%")
    private BigDecimal lossRate;

    /** 是否半成品，不填时由服务端按物料类型自动判定。 */
    @Min(value = 0, message = "是否半成品只能为 0 或 1")
    @Max(value = 1, message = "是否半成品只能为 0 或 1")
    private Integer semiFinished;

    @Size(max = 64, message = "位号长度不能超过 64")
    private String positionNo;

    private Integer sortOrder;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;

    /** 子组件，仅半成品需要。 */
    private List<BomItemNode> children;
  }

  @Data
  public static class BomItemResponse {

    private Long id;
    private Long bomId;
    private Long parentBomItemId;
    private Integer lineLevel;
    private Long componentItemId;

    /** 组件编码，便于前端直接显示而不必回查物料表。 */
    private String componentCode;

    /** 组件名称。 */
    private String componentName;

    /** 组件类型。 */
    private String componentType;

    private BigDecimal qtyPer;
    private String unit;
    private BigDecimal lossRate;
    private Integer semiFinished;
    private String positionNo;
    private Integer sortOrder;
    private String remark;

    /** 子节点，树形返回。 */
    private List<BomItemResponse> children;
  }

  @Data
  public static class BomResponse {

    private Long id;
    private Long tenantId;
    private Long itemId;

    /** 产品编码。 */
    private String itemCode;

    /** 产品名称。 */
    private String itemName;

    private String bomVersion;
    private BigDecimal baseQty;
    private String status;
    private Date effectiveDate;
    private Date expireDate;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
    private Integer versionNo;

    /** 明细树。 */
    private List<BomItemResponse> items;
  }

  @Data
  public static class BomQuery {

    private Integer page = 1;
    private Integer pageSize = 20;

    /** 按产品过滤。 */
    private Long itemId;

    /** 按状态过滤。 */
    private String status;

    /** 编码或名称模糊匹配。 */
    private String keyword;
  }
}
