package com.yangyun.llmai.erp.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import lombok.Data;

/** ERP 采购入库单的请求与响应对象。 */
public class ErpReceiptDtos {

  /** 明细行数上限，防止一次提交过多行拖垮请求。 */
  public static final int MAX_ITEM_ROWS = 200;

  @Data
  public static class CreateReceiptRequest {

    @NotNull(message = "供应商不能为空")
    private Long supplierId;

    @NotNull(message = "入库日期不能为空")
    private Date receiptDate;

    /** 入库库位，不填则确认入库时必须指定。 */
    private Long warehouseId;

    @NotEmpty(message = "入库明细不能为空")
    @Size(max = MAX_ITEM_ROWS, message = "单次入库明细不能超过 " + MAX_ITEM_ROWS + " 行")
    @Valid
    private List<ReceiptItem> items;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class ReceiptItem {

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @NotNull(message = "入库数量不能为空")
    @DecimalMin(value = "0.000001", message = "入库数量必须大于 0")
    private BigDecimal qty;

    @DecimalMin(value = "0", message = "单价不能为负数")
    private BigDecimal unitPrice;

    /** 批次号，物料按批次追溯时必填。 */
    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    private Date produceDate;

    private Date expireDate;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 确认入库请求：草稿态转已入库，同时写 MES 库存。 */
  @Data
  public static class ConfirmReceiptRequest {

    /** 库位，单据未指定库位时必填。 */
    private Long warehouseId;

    /** 库存状态，默认 NORMAL（正常可用）。 */
    @Pattern(
        regexp = "NORMAL|PENDING_QC|FROZEN|SCRAPPED",
        message = "库存状态不合法，仅支持 NORMAL/PENDING_QC/FROZEN/SCRAPPED")
    private String stockStatus;
  }

  @Data
  public static class ReceiptQuery {

    private Integer page = 1;
    private Integer pageSize = 20;
    private Long supplierId;
    private String status;
    private String keyword;
  }

  @Data
  public static class ReceiptItemResponse {

    private Long id;
    private Long itemId;
    private String itemCode;
    private String itemName;
    private BigDecimal qty;
    private String unit;
    private BigDecimal unitPrice;
    private BigDecimal amount;
    private String batchNo;
    private Date produceDate;
    private Date expireDate;
    private String remark;
  }

  @Data
  public static class ReceiptResponse {

    private Long id;
    private String receiptNo;
    private Long supplierId;

    /** 供应商名称，便于列表直接显示。 */
    private String supplierName;

    private Date receiptDate;
    private Long warehouseId;
    private String status;
    private BigDecimal totalQty;
    private Integer itemKinds;
    private BigDecimal totalAmount;
    private Integer mesInboundDone;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
    private Integer versionNo;

    private List<ReceiptItemResponse> items;
  }
}
