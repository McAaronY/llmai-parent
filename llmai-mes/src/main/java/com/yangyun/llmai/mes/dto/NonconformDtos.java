package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/** 不良明细（mes_nonconform）的请求与响应对象。 */
public class NonconformDtos {

  /** 处置方式合法值，审批完成后回写。 */
  private static final String DISPOSITION_PATTERN = "REWORK|CONCESSION|SCRAP|RETURN";

  @Data
  public static class CreateNonconformRequest {

    @NotNull(message = "报工记录不能为空")
    private Long reportId;

    @NotNull(message = "工单不能为空")
    private Long orderId;

    private Long workCardId;

    @NotNull(message = "物料不能为空")
    private Long itemId;

    @Size(max = 64, message = "批次号长度不能超过 64")
    private String batchNo;

    @Size(max = 64, message = "序列号长度不能超过 64")
    private String sn;

    @NotBlank(message = "不良代码不能为空")
    @Size(max = 32, message = "不良代码长度不能超过 32")
    private String defectCode;

    @Size(max = 500, message = "不良描述长度不能超过 500")
    private String defectDesc;

    @NotNull(message = "不良数量不能为空")
    @DecimalMin(value = "0.001", message = "不良数量必须大于 0")
    private BigDecimal qty;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  /**
   * 处置请求。
   *
   * <p>处置结论涉及人决策，文档 §3.5 要求走 BPMN 审批，因此 {@code processInstanceId} 必填—— 没有流程实例就落处置结论，等于绕过审批。
   */
  @Data
  public static class DispositionRequest {

    @NotBlank(message = "处置方式不能为空")
    @Pattern(regexp = DISPOSITION_PATTERN, message = "处置方式不合法，仅支持 REWORK/CONCESSION/SCRAP/RETURN")
    private String disposition;

    @NotBlank(message = "BPMN 流程实例ID不能为空，处置结论必须走审批")
    @Size(max = 64, message = "流程实例ID长度不能超过 64")
    private String processInstanceId;

    @Size(max = 500, message = "处置说明长度不能超过 500")
    private String remark;
  }

  @Data
  public static class NonconformResponse {

    private Long id;
    private Long reportId;
    private Long orderId;
    private Long workCardId;
    private Long itemId;
    private String batchNo;
    private String sn;
    private String defectCode;
    private String defectDesc;
    private BigDecimal qty;
    private String disposition;
    private String processInstanceId;
    private String status;
    private String remark;
    private Date createdAt;
  }
}
