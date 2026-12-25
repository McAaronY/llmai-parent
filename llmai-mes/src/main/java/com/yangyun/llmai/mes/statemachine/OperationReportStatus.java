package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;

/** 报工记录状态（mes_operation_report.status）。 */
public enum OperationReportStatus {

  /** 已确认：报工已生效，库存已倒冲、工序已回写。 */
  CONFIRMED("已确认"),

  /** 已冲销：报工被撤销，库存已加回、工序累计已减回。 */
  REVERSED("已冲销");

  private final String label;

  OperationReportStatus(String label) {
    this.label = label;
  }

  /** 中文显示名。 */
  public String getLabel() {
    return label;
  }

  /**
   * 按名称解析状态，非法值抛 400。
   *
   * @param code 状态码，大小写不敏感
   * @return 状态枚举
   */
  public static OperationReportStatus of(String code) {
    if (code == null || code.isBlank()) {
      throw BusinessException.badRequest("报工状态不能为空");
    }
    for (OperationReportStatus s : values()) {
      if (s.name().equalsIgnoreCase(code.trim())) {
        return s;
      }
    }
    throw BusinessException.badRequest("非法的报工状态：" + code);
  }
}
