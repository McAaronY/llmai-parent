package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;

/** 流转卡状态，依据设计文档 mes_work_card.status 定义。 */
public enum WorkCardStatus {

  /** 待加工：已制卡未进站。 */
  PENDING("待加工"),

  /** 在制：已进站开工。 */
  IN_PROGRESS("在制"),

  /** 待检：完工等待质检放行。 */
  PENDING_QC("待检"),

  /** 已完工：质检合格且走完全部工序。 */
  COMPLETED("已完工"),

  /** 报废：终态。 */
  SCRAPPED("报废"),

  /** 冻结：质量或设备异常临时挂起，不可流转。 */
  FROZEN("冻结");

  private final String label;

  WorkCardStatus(String label) {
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
  public static WorkCardStatus of(String code) {
    if (code == null || code.isBlank()) {
      throw BusinessException.badRequest("流转卡状态不能为空");
    }
    for (WorkCardStatus s : values()) {
      if (s.name().equalsIgnoreCase(code.trim())) {
        return s;
      }
    }
    throw BusinessException.badRequest("非法的流转卡状态：" + code);
  }
}
