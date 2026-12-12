package com.yangyun.llmai.mes.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import lombok.Data;

/**
 * 工序报工（mes_operation_report）的请求与响应对象。
 *
 * <p>人工与机器人共用一套报工入参，靠 {@code execSource} 区分，不另建机器人报工接口。
 */
public class OperationReportDtos {

  /** 执行来源合法值。 */
  private static final String EXEC_SOURCE_PATTERN = "MANUAL|ROBOT|PLC";

  /** 报工状态合法值。 */
  private static final String REPORT_STATUS_PATTERN = "CONFIRMED|REVERSED";

  @Data
  public static class CreateReportRequest {

    @NotNull(message = "工单不能为空")
    private Long orderId;

    @NotNull(message = "工序计划不能为空")
    private Long operationPlanId;

    /** 流转卡ID，扫码报工时必填，纯数量报工可空。 */
    private Long workCardId;

    /** 工位ID，可空表示取工序计划上派工的工作中心。 */
    private Long workCenterId;

    /** 操作工ID，自动执行可空。 */
    private Long operatorId;

    /** 机器人工作站ID，{@code execSource} 为 ROBOT/PLC 时必填。 */
    private Long robotStationId;

    @NotBlank(message = "执行来源不能为空")
    @Pattern(regexp = EXEC_SOURCE_PATTERN, message = "执行来源不合法，仅支持 MANUAL/ROBOT/PLC")
    private String execSource;

    @NotNull(message = "合格数量不能为空")
    @DecimalMin(value = "0", message = "合格数量不能为负数")
    private BigDecimal qtyOk;

    @DecimalMin(value = "0", message = "不良数量不能为负数")
    private BigDecimal qtyNg;

    @DecimalMin(value = "0", message = "报废数量不能为负数")
    private BigDecimal qtyScrap;

    @DecimalMin(value = "0", message = "返工数量不能为负数")
    private BigDecimal qtyRework;

    @DecimalMin(value = "0", message = "人工工时不能为负数")
    private BigDecimal laborMinutes;

    @DecimalMin(value = "0", message = "设备工时不能为负数")
    private BigDecimal machineMinutes;

    @NotNull(message = "加工开始时间不能为空")
    private Date startTime;

    private Date endTime;

    /** 机器人任务号，自动执行时用于幂等去重；唯一索引兜底。 */
    @Size(max = 64, message = "机器人任务号长度不能超过 64")
    private String robotTaskId;

    @Size(max = 32, message = "机器人程序版本长度不能超过 32")
    private String robotProgramVersion;

    /** 关键工艺参数快照，JSON 文本。 */
    @Size(max = 4000, message = "工艺参数快照长度不能超过 4000")
    private String paramSnapshot;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;

    /**
     * 不良明细，{@code qtyNg} 大于 0 时必填。
     *
     * <p>不良必须落到明细行，否则只能看到一个总数，无法回答「哪种缺陷、哪批料、怎么处置」。
     */
    @Valid
    @Size(max = 100, message = "单次报工的不良明细数不能超过 100")
    private List<NonconformRequest> nonconforms;

    /**
     * 倒冲扣料明细：报工时按 BOM 用量反冲原料库存。
     *
     * <p>为空表示本次报工不扣料（走领料单预扣的场景）。
     */
    @Valid
    @Size(max = 100, message = "单次报工的倒冲明细数不能超过 100")
    private List<BackflushRequest> backflushes;
  }

  /** 不良明细。 */
  @Data
  public static class NonconformRequest {

    @NotBlank(message = "不良代码不能为空")
    @Size(max = 32, message = "不良代码长度不能超过 32")
    private String defectCode;

    @Size(max = 500, message = "不良描述长度不能超过 500")
    private String defectDesc;

    @NotNull(message = "不良数量不能为空")
    @DecimalMin(value = "0.001", message = "不良数量必须大于 0")
    private BigDecimal qty;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 倒冲扣料明细。 */
  @Data
  public static class BackflushRequest {

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @NotNull(message = "扣料库位不能为空")
    private Long locationId;

    @NotNull(message = "倒冲数量不能为空")
    @DecimalMin(value = "0.001", message = "倒冲数量必须大于 0")
    private BigDecimal qty;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 冲销请求。 */
  @Data
  public static class ReverseRequest {

    @NotBlank(message = "冲销原因不能为空")
    @Size(max = 500, message = "冲销原因长度需在 1~500 之间")
    private String reason;
  }

  @Data
  public static class ReportResponse {

    private Long id;
    private String reportNo;
    private Long orderId;
    private Long operationPlanId;
    private Long workCardId;
    private Long workCenterId;
    private Long operatorId;
    private Long robotStationId;
    private String execSource;
    private BigDecimal qtyOk;
    private BigDecimal qtyNg;
    private BigDecimal qtyScrap;
    private BigDecimal qtyRework;
    private BigDecimal laborMinutes;
    private BigDecimal machineMinutes;
    private Date startTime;
    private Date endTime;
    private String robotTaskId;
    private String robotProgramVersion;
    private String paramSnapshot;
    private String status;
    private String remark;
    private Date createdAt;
  }
}
