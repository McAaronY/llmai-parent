package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;

/** 不良记录状态（mes_nonconform.status）。 */
public enum NonconformStatus {

  /** 待处理：已登记，未提交处置。 */
  OPEN("待处理"),

  /** 处置中：已提交处置方案，待审批结论。 */
  DISPOSING("处置中"),

  /** 已关闭：处置结论已落定，终态。 */
  CLOSED("已关闭");

  private final String label;

  NonconformStatus(String label) {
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
  public static NonconformStatus of(String code) {
    if (code == null || code.isBlank()) {
      throw BusinessException.badRequest("不良状态不能为空");
    }
    for (NonconformStatus s : values()) {
      if (s.name().equalsIgnoreCase(code.trim())) {
        return s;
      }
    }
    throw BusinessException.badRequest("非法的 不良状态：" + code);
  }
}
