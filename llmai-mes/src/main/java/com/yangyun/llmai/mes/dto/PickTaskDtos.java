package com.yangyun.llmai.mes.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import lombok.Data;

/** 领料任务（mes_pick_task）与齐套校验的请求与响应对象。 */
public class PickTaskDtos {

  @Data
  public static class CreatePickTaskRequest {

    @NotNull(message = "工单不能为空")
    private Long orderId;

    /** 所属工序计划ID，为空表示整单领料。 */
    private Long operationPlanId;

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @NotNull(message = "需求数量不能为空")
    @DecimalMin(value = "0.001", message = "需求数量必须大于 0")
    private BigDecimal requiredQty;

    @NotNull(message = "目标库位不能为空")
    private Long locationId;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /** 批量创建领料任务：按 BOM 用量一次建齐一张工单的全部物料。 */
  @Data
  public static class BatchCreateRequest {

    @NotEmpty(message = "领料明细不能为空")
    @Valid
    @Size(max = 500, message = "单次领料明细数不能超过 500")
    private List<CreatePickTaskRequest> items;
  }

  /** 实际领料请求。 */
  @Data
  public static class PickRequest {

    @NotNull(message = "实际领料数量不能为空")
    @DecimalMin(value = "0.001", message = "实际领料数量必须大于 0")
    private BigDecimal pickedQty;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class PickTaskResponse {

    private Long id;
    private Long orderId;
    private Long operationPlanId;
    private Long itemId;
    private BigDecimal requiredQty;
    private BigDecimal pickedQty;
    private Long locationId;
    private String status;
    private Date checkedAt;
    private String remark;
  }

  /**
   * 批量创建领料任务的响应。
   *
   * @param ids 新建领料任务ID列表，顺序与入参一致
   */
  public record BatchCreateResponse(List<Long> ids) {}

  /** 齐套校验结果。 */
  @Data
  public static class KittingCheckResponse {

    private Long orderId;

    /** 齐套是否通过，false 表示仍有缺料。 */
    private boolean passed;

    /** 缺料的领料任务数。 */
    private int shortageCount;

    /** 缺料明细，齐套通过时为空列表。 */
    private List<ShortageItem> shortages;

    /** 校验时间。 */
    private Date checkedAt;
  }

  /** 单条缺料明细。 */
  @Data
  public static class ShortageItem {

    private Long pickTaskId;
    private Long itemId;
    private BigDecimal requiredQty;
    private BigDecimal pickedQty;

    /** 缺口数量 = 需求量 - 已领量。 */
    private BigDecimal gapQty;
  }
}
