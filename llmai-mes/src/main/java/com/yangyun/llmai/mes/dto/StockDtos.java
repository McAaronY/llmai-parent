package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/**
 * 线边库存的请求与响应对象。
 *
 * <p>库存增减只能通过 {@code MesStockService} 的出入库方法，不提供「直接改余额」的接口： 余额必须与流水同事务，绕过流水改余额会让日报与追溯失去依据。
 */
public class StockDtos {

  /** 库存状态合法值。 */
  private static final String STOCK_STATUS_PATTERN = "NORMAL|PENDING_QC|FROZEN|SCRAPPED";

  /** 流水类型合法值。 */
  private static final String TRANS_TYPE_PATTERN =
      "IN|PICK|BACKFLUSH|RETURN|TRANSFER|COUNT_ADJUST|SCRAP";

  @Data
  public static class InboundRequest {

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @NotNull(message = "库位不能为空")
    private Long locationId;

    @NotNull(message = "入库数量不能为空")
    @DecimalMin(value = "0.001", message = "入库数量必须大于 0")
    private BigDecimal qty;

    @Pattern(
        regexp = STOCK_STATUS_PATTERN,
        message = "库存状态不合法，仅支持 NORMAL/PENDING_QC/FROZEN/SCRAPPED")
    private String stockStatus;

    private Date expireAt;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class OutboundRequest {

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @NotNull(message = "库位不能为空")
    private Long locationId;

    @NotNull(message = "出库数量不能为空")
    @DecimalMin(value = "0.001", message = "出库数量必须大于 0")
    private BigDecimal qty;

    /** 领料所属工单ID，追溯据此反查哪道工序消耗了这批料。 */
    private Long refOrderId;

    /** 领料所属工序计划ID。 */
    private Long refOperationPlanId;

    /** 领料所属报工记录ID，倒冲场景使用。 */
    private Long refReportId;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class TransferRequest {

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @NotNull(message = "源库位不能为空")
    private Long fromLocationId;

    @NotNull(message = "目标库位不能为空")
    private Long toLocationId;

    @NotNull(message = "调拨数量不能为空")
    @DecimalMin(value = "0.001", message = "调拨数量必须大于 0")
    private BigDecimal qty;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 盘点调整请求：差额可正可负。 */
  @Data
  public static class CountAdjustRequest {

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @NotNull(message = "库位不能为空")
    private Long locationId;

    @NotNull(message = "盘点差额不能为空")
    private BigDecimal qtyDelta;

    @NotBlank(message = "盘点原因不能为空")
    @Size(max = 500, message = "盘点原因长度需在 1~500 之间")
    private String reason;
  }

  @Data
  public static class StockResponse {

    private Long id;
    private Long itemId;
    private String batchNo;
    private String sn;
    private Long locationId;
    private BigDecimal qtyOnHand;
    private BigDecimal qtyAllocated;

    /** 可用量 = 现有量 - 已分配量。 */
    private BigDecimal qtyAvailable;

    private String stockStatus;
    private Date expireAt;
    private String remark;
    private Date updatedAt;
  }

  @Data
  public static class StockTransactionResponse {

    private Long id;
    private String transNo;
    private String transType;
    private Long itemId;
    private String batchNo;
    private String sn;
    private BigDecimal qty;
    private Long fromLocationId;
    private Long toLocationId;
    private Long refOrderId;
    private Long refOperationPlanId;
    private Long refReportId;
    private Date transTime;
    private String remark;
  }
}
