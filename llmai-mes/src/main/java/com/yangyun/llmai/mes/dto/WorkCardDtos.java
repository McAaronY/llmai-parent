package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import lombok.Data;

/** 流转卡（mes_work_card）的请求与响应对象。 */
public class WorkCardDtos {

  /** 追溯对象类型合法值。 */
  private static final String TRACE_TARGET_PATTERN = "BATCH|SN";

  @Data
  public static class CreateCardRequest {

    @Size(max = 64, message = "流转卡号长度不能超过 64")
    private String cardNo;

    @NotNull(message = "工单不能为空")
    private Long orderId;

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @NotNull(message = "卡内数量不能为空")
    @DecimalMin(value = "0.001", message = "卡内数量必须大于 0")
    private BigDecimal qty;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 批量制卡：一个批次拆成多张卡。 */
  @Data
  public static class BatchCreateRequest {

    @NotNull(message = "工单不能为空")
    private Long orderId;

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @NotNull(message = "总数量不能为空")
    @DecimalMin(value = "0.001", message = "总数量必须大于 0")
    private BigDecimal totalQty;

    /** 拆卡张数，至少 1 张。 */
    @NotNull(message = "拆卡张数不能为空")
    @DecimalMin(value = "1", message = "拆卡张数至少为 1")
    private Integer splitCount;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 扫码进出站请求。 */
  @Data
  public static class ScanRequest {

    @NotBlank(message = "流转卡号不能为空")
    @Size(max = 64, message = "流转卡号长度不能超过 64")
    private String cardNo;

    @NotNull(message = "工作中心不能为空")
    private Long workCenterId;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 冻结或解冻请求。 */
  @Data
  public static class FreezeRequest {

    @NotBlank(message = "冻结原因不能为空")
    @Size(max = 500, message = "冻结原因长度需在 1~500 之间")
    private String reason;
  }

  /** 报废请求。 */
  @Data
  public static class ScrapRequest {

    @NotBlank(message = "报废原因不能为空")
    @Size(max = 500, message = "报废原因长度需在 1~500 之间")
    private String reason;
  }

  @Data
  public static class WorkCardResponse {

    private Long id;
    private String cardNo;
    private Long orderId;
    private Long itemId;
    private BigDecimal qty;
    private String batchNo;
    private String sn;
    private Integer currentOpSeq;
    private Long workCenterId;
    private String status;
    private java.util.Date lastScanAt;
    private String remark;
    private java.util.Date createdAt;
    private java.util.Date updatedAt;
  }

  /** 追溯链路节点：一次「投入 → 产出」关系。 */
  @Data
  public static class TraceNodeResponse {

    /** 方向：FORWARD 正向（这批料变成了什么）、BACKWARD 反向（这批料的来源）。 */
    private String direction;

    private String srcType;
    private String srcId;
    private String dstType;
    private String dstId;
    private Long orderId;
    private Long operationPlanId;
    private Long workCardId;
    private String execSource;
    private Long robotStationId;
    private String robotProgramVersion;
    private BigDecimal qty;
    private java.util.Date occurredAt;
  }

  /** 按卡号或批次查追溯时的入参占位类型，便于接口文档描述。 */
  @Data
  public static class TraceQueryRequest {

    @NotBlank(message = "追溯对象类型不能为空")
    @Pattern(regexp = TRACE_TARGET_PATTERN, message = "追溯对象类型不合法，仅支持 BATCH/SN")
    private String traceType;

    @NotBlank(message = "追溯对象值不能为空")
    @Size(max = 64, message = "追溯对象值长度不能超过 64")
    private String traceValue;

    @NotNull(message = "追溯方向不能为空")
    @Pattern(regexp = "FORWARD|BACKWARD", message = "追溯方向不合法，仅支持 FORWARD/BACKWARD")
    private String direction;

    /** 最大回溯层数，防止环状数据导致无限展开。 */
    @DecimalMin(value = "1", message = "回溯层数至少为 1")
    private Integer maxDepth;
  }

  /** 追溯结果：根对象 + 链路节点。 */
  @Data
  public static class TraceResultResponse {

    private String traceType;
    private String traceValue;
    private String direction;

    /** 链路节点，按发生时间排序。 */
    private List<TraceNodeResponse> nodes;

    /** 是否因达到层数上限而截断。 */
    private boolean truncated;
  }
}
