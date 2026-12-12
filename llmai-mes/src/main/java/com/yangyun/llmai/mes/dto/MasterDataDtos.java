package com.yangyun.llmai.mes.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Date;
import lombok.Data;

/** 线边库位（mes_location）与工作中心（mes_work_center）的请求与响应对象。 */
public class MasterDataDtos {

  /** 库位类型合法值。 */
  private static final String LOCATION_TYPE_PATTERN = "LINE_SIDE|WAREHOUSE|QC_HOLD";

  /** 工作中心类型合法值。 */
  private static final String CENTER_TYPE_PATTERN = "WORKSTATION|LINE|ROBOT_STATION";

  /** 状态合法值。 */
  private static final String STATUS_PATTERN = "active|disabled";

  /** 编码类字段字符集。 */
  private static final String CODE_PATTERN = "^[A-Za-z0-9_-]+$";

  @Data
  public static class CreateLocationRequest {

    @NotBlank(message = "库位编码不能为空")
    @Size(max = 64, message = "库位编码长度需在 1~64 之间")
    @Pattern(regexp = CODE_PATTERN, message = "库位编码只能包含字母、数字、下划线与中划线")
    private String locationCode;

    @NotBlank(message = "库位名称不能为空")
    @Size(max = 200, message = "库位名称长度需在 1~200 之间")
    private String locationName;

    /** 线边库位必须绑定工作中心，否则「工位旁边有什么」无从谈起。 */
    private Long workCenterId;

    @NotBlank(message = "库位类型不能为空")
    @Pattern(regexp = LOCATION_TYPE_PATTERN, message = "库位类型不合法，仅支持 LINE_SIDE/WAREHOUSE/QC_HOLD")
    private String locationType;

    @DecimalMin(value = "0", message = "最大容量不能为负数")
    private BigDecimal maxCapacity;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class UpdateLocationRequest {

    @Size(max = 200, message = "库位名称长度需在 1~200 之间")
    private String locationName;

    private Long workCenterId;

    @Pattern(regexp = LOCATION_TYPE_PATTERN, message = "库位类型不合法，仅支持 LINE_SIDE/WAREHOUSE/QC_HOLD")
    private String locationType;

    @DecimalMin(value = "0", message = "最大容量不能为负数")
    private BigDecimal maxCapacity;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 active/disabled")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class LocationResponse {

    private Long id;
    private String locationCode;
    private String locationName;
    private Long workCenterId;
    private String locationType;
    private BigDecimal maxCapacity;
    private String status;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
  }

  @Data
  public static class CreateWorkCenterRequest {

    private Long workshopId;

    @NotBlank(message = "工作中心编码不能为空")
    @Size(max = 64, message = "工作中心编码长度需在 1~64 之间")
    @Pattern(regexp = CODE_PATTERN, message = "工作中心编码只能包含字母、数字、下划线与中划线")
    private String centerCode;

    @NotBlank(message = "工作中心名称不能为空")
    @Size(max = 200, message = "工作中心名称长度需在 1~200 之间")
    private String centerName;

    @NotBlank(message = "工作中心类型不能为空")
    @Pattern(regexp = CENTER_TYPE_PATTERN, message = "工作中心类型不合法，仅支持 WORKSTATION/LINE/ROBOT_STATION")
    private String centerType;

    @DecimalMin(value = "0", message = "每小时产能不能为负数")
    private BigDecimal capacityPerHour;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class UpdateWorkCenterRequest {

    private Long workshopId;

    @Size(max = 200, message = "工作中心名称长度需在 1~200 之间")
    private String centerName;

    @Pattern(regexp = CENTER_TYPE_PATTERN, message = "工作中心类型不合法，仅支持 WORKSTATION/LINE/ROBOT_STATION")
    private String centerType;

    @DecimalMin(value = "0", message = "每小时产能不能为负数")
    private BigDecimal capacityPerHour;

    @Pattern(regexp = STATUS_PATTERN, message = "状态不合法，仅支持 active/disabled")
    private String status;

    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
  }

  @Data
  public static class WorkCenterResponse {

    private Long id;
    private Long workshopId;
    private String centerCode;
    private String centerName;
    private String centerType;
    private BigDecimal capacityPerHour;
    private String status;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
  }
}
