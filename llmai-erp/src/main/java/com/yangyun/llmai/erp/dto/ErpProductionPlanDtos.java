package com.yangyun.llmai.erp.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import lombok.Data;

/** ERP 生产计划的请求与响应对象。 */
public class ErpProductionPlanDtos {

  /** 单次下发的工序数上限，与 MES 工单工序上限保持一致。 */
  public static final int MAX_OPERATION_SIZE = 100;

  @Data
  public static class CreatePlanRequest {

    @NotNull(message = "产出物料不能为空")
    private Long itemId;

    @NotNull(message = "计划数量不能为空")
    @DecimalMin(value = "0.001", message = "计划数量必须大于 0")
    private BigDecimal planQty;

    private Date planStartDate;

    private Date planEndDate;

    @Min(value = 0, message = "优先级不能小于 0")
    private Integer priority;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class UpdatePlanRequest {

    @NotNull(message = "产出物料不能为空")
    private Long itemId;

    @NotNull(message = "计划数量不能为空")
    @DecimalMin(value = "0.001", message = "计划数量必须大于 0")
    private BigDecimal planQty;

    private Date planStartDate;

    private Date planEndDate;

    @Min(value = 0, message = "优先级不能小于 0")
    private Integer priority;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /**
   * 下发请求。
   *
   * <p>工序清单随下发请求传入：工序属于「怎么生产」，应来自工艺路线， 但工艺路线表尚未建设，一期由调用方随带工序。
   */
  @Data
  public static class DispatchRequest {

    /** 工单号，不填则由系统按计划单号生成。 */
    @Size(max = 64, message = "工单号长度不能超过 64")
    @Pattern(regexp = "^[A-Za-z0-9_-]+$", message = "工单号只能包含字母、数字、下划线与中划线")
    private String orderNo;

    @Size(max = 32, message = "物料版本长度不能超过 32")
    private String itemVersion;

    @Size(max = 32, message = "BOM版本长度不能超过 32")
    private String bomVersion;

    @Size(max = 32, message = "工艺版本长度不能超过 32")
    private String routingVersion;

    @NotEmpty(message = "工序清单不能为空")
    @Valid
    @Size(max = MAX_OPERATION_SIZE, message = "单张工单工序数不能超过 " + MAX_OPERATION_SIZE)
    private List<DispatchOperation> operations;
  }

  @Data
  public static class DispatchOperation {

    @NotNull(message = "工序序号不能为空")
    @Min(value = 1, message = "工序序号必须从 1 开始")
    private Integer opSeq;

    @NotNull(message = "工序名称不能为空")
    @Size(max = 200, message = "工序名称长度需在 1~200 之间")
    private String opName;

    private Long workCenterId;

    private Long workGroupId;

    @Pattern(regexp = "MANUAL|AUTO", message = "执行方式不合法，仅支持 MANUAL/AUTO")
    private String execMode;
  }

  @Data
  public static class PlanQuery {

    private String keyword;

    private String status;

    private Long itemId;

    private Integer pageNum = 1;

    private Integer pageSize = 20;
  }

  @Data
  public static class PlanResponse {

    private Long id;

    private String planNo;

    private Long itemId;

    private String itemCode;

    private String itemName;

    private BigDecimal planQty;

    private Date planStartDate;

    private Date planEndDate;

    private Integer priority;

    private String status;

    private Integer dispatched;

    private Long mesOrderId;

    private String remark;

    private Date createdAt;
  }
}
