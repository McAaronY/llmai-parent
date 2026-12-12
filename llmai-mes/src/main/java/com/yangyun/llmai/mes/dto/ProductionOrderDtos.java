package com.yangyun.llmai.mes.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import lombok.Data;

/** 生产工单（mes_production_order）与工序计划（mes_operation_plan）的请求与响应对象。 */
public class ProductionOrderDtos {

  /** 来源类型合法值。 */
  private static final String SOURCE_TYPE_PATTERN = "SALES_ORDER|MASTER_PLAN|MANUAL";

  /** 执行方式合法值。 */
  private static final String EXEC_MODE_PATTERN = "MANUAL|AUTO";

  /** 工单号字符集。 */
  private static final String NO_PATTERN = "^[A-Za-z0-9_-]+$";

  /** 单张工单最多挂多少道工序：工序过多说明工艺拆解有问题，且批量插入会是长事务。 */
  public static final int MAX_OPERATION_SIZE = 100;

  @Data
  public static class CreateOrderRequest {

    @NotBlank(message = "工单号不能为空")
    @Size(max = 64, message = "工单号长度需在 1~64 之间")
    @Pattern(regexp = NO_PATTERN, message = "工单号只能包含字母、数字、下划线与中划线")
    private String orderNo;

    @NotBlank(message = "来源类型不能为空")
    @Pattern(regexp = SOURCE_TYPE_PATTERN, message = "来源类型不合法，仅支持 SALES_ORDER/MASTER_PLAN/MANUAL")
    private String sourceType;

    @Size(max = 64, message = "来源单号长度不能超过 64")
    private String sourceNo;

    @NotNull(message = "产出物料不能为空")
    private Long itemId;

    @NotNull(message = "计划数量不能为空")
    @DecimalMin(value = "0.001", message = "计划数量必须大于 0")
    private BigDecimal planQty;

    @Size(max = 32, message = "物料版本长度不能超过 32")
    private String itemVersion;

    @Size(max = 32, message = "BOM版本长度不能超过 32")
    private String bomVersion;

    @Size(max = 32, message = "工艺版本长度不能超过 32")
    private String routingVersion;

    @Size(max = 32, message = "机器人程序版本长度不能超过 32")
    private String robotProgramVersion;

    private Date planStartTime;

    private Date planEndTime;

    @Min(value = 0, message = "优先级不能小于 0")
    private Integer priority;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;

    /**
     * 工序清单，创建时一次性提交。
     *
     * <p>工序是派工与报工的挂载点，若允许工单先建后补工序，会出现「已下达但无工序」的空单， 因此要求同请求内提交，且按 {@code opSeq} 连续。
     */
    @NotEmpty(message = "工序清单不能为空")
    @Valid
    @Size(max = MAX_OPERATION_SIZE, message = "单张工单工序数不能超过 100")
    private List<OperationRequest> operations;
  }

  @Data
  public static class OperationRequest {

    @NotNull(message = "工序序号不能为空")
    @Min(value = 1, message = "工序序号必须从 1 开始")
    private Integer opSeq;

    @NotBlank(message = "工序名称不能为空")
    @Size(max = 200, message = "工序名称长度需在 1~200 之间")
    private String opName;

    private Long routingOperationId;

    private Long workCenterId;

    private Long workGroupId;

    @Pattern(regexp = EXEC_MODE_PATTERN, message = "执行方式不合法，仅支持 MANUAL/AUTO")
    private String execMode;

    @DecimalMin(value = "0", message = "工序计划数量不能为负数")
    private BigDecimal planQty;

    private Date planStartTime;

    private Date planEndTime;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class UpdateOrderRequest {

    @NotBlank(message = "来源类型不能为空")
    @Pattern(regexp = SOURCE_TYPE_PATTERN, message = "来源类型不合法，仅支持 SALES_ORDER/MASTER_PLAN/MANUAL")
    private String sourceType;

    @Size(max = 64, message = "来源单号长度不能超过 64")
    private String sourceNo;

    @DecimalMin(value = "0.001", message = "计划数量必须大于 0")
    private BigDecimal planQty;

    /**
     * 物料版本。
     *
     * <p>必须允许在草稿态补填：下达会校验物料/BOM/工艺三个版本快照齐全， 若更新请求不含这两个字段，创建时漏填的工单将永远无法补齐、卡在 DRAFT 无法下达。
     */
    @Size(max = 32, message = "物料版本长度不能超过 32")
    private String itemVersion;

    /** BOM 版本，同样需要在草稿态可补填（原因见 {@link #itemVersion}）。 */
    @Size(max = 32, message = "BOM版本长度不能超过 32")
    private String bomVersion;

    @Size(max = 32, message = "工艺版本长度不能超过 32")
    private String routingVersion;

    @Size(max = 32, message = "机器人程序版本长度不能超过 32")
    private String robotProgramVersion;

    private Date planStartTime;

    private Date planEndTime;

    @Min(value = 0, message = "优先级不能小于 0")
    private Integer priority;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 工单详情响应，含工序清单。 */
  @Data
  public static class OrderResponse {

    private Long id;
    private String orderNo;
    private String sourceType;
    private String sourceNo;
    private Long itemId;
    private BigDecimal planQty;
    private String itemVersion;
    private String bomVersion;
    private String routingVersion;
    private String robotProgramVersion;
    private Date planStartTime;
    private Date planEndTime;
    private Date actualStartTime;
    private Date actualEndTime;
    private Integer priority;
    private String status;
    private String processInstanceId;
    private String remark;
    private Date createdAt;
    private Date updatedAt;

    /** 工序清单，按 opSeq 升序。 */
    private List<OperationResponse> operations;
  }

  /** 工单列表响应，不含工序清单以减少数据量。 */
  @Data
  public static class OrderListItemResponse {

    private Long id;
    private String orderNo;
    private String sourceType;
    private String sourceNo;
    private Long itemId;
    private BigDecimal planQty;
    private Date planStartTime;
    private Date planEndTime;
    private Integer priority;
    private String status;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
  }

  @Data
  public static class OperationResponse {

    private Long id;
    private Long orderId;
    private Integer opSeq;
    private String opName;
    private Long routingOperationId;
    private Long workCenterId;
    private Long workGroupId;
    private String execMode;
    private BigDecimal planQty;
    private Date planStartTime;
    private Date planEndTime;
    private BigDecimal qtyOk;
    private BigDecimal qtyNg;
    private BigDecimal qtyRework;
    private String status;
    private String remark;
  }

  /** 派工请求：把工序指派给工作中心与班组。 */
  @Data
  public static class DispatchRequest {

    @NotNull(message = "工作中心不能为空")
    private Long workCenterId;

    @Min(value = 1, message = "班组ID必须为正整数")
    private Long workGroupId;

    @Pattern(regexp = EXEC_MODE_PATTERN, message = "执行方式不合法，仅支持 MANUAL/AUTO")
    private String execMode;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 状态流转请求：下达、暂停、恢复、完工、关闭、取消共用。 */
  @Data
  public static class TransitionRequest {

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;

    /** 机器人程序版本，AUTO 工序报工追溯用，可空。 */
    @Size(max = 32, message = "机器人程序版本长度不能超过 32")
    private String robotProgramVersion;

    /** BPMN 流程实例ID，涉及审批的迁移必填，可空表示无需审批。 */
    @Size(max = 64, message = "流程实例ID长度不能超过 64")
    private String processInstanceId;

    /** 乐观并发校验用版本号，可空表示不校验。 */
    @Min(value = 0, message = "版本号不能为负数")
    private Integer versionNo;
  }
}
