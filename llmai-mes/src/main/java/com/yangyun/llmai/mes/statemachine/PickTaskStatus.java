package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;

/** 领料任务状态（mes_pick_task.status）。 */
public enum PickTaskStatus {

  /** 待领料：已建任务，未领或未领齐。 */
  PENDING("待领料"),

  /** 部分领料：已领一部分，仍有缺口。 */
  PARTIAL("部分领料"),

  /** 已完成：需求量全部领齐。 */
  COMPLETED("已完成"),

  /** 已取消：终态。 */
  CANCELLED("已取消");

  private final String label;

  PickTaskStatus(String label) {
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
  public static PickTaskStatus of(String code) {
    if (code == null || code.isBlank()) {
      throw BusinessException.badRequest("领料任务状态不能为空");
    }
    for (PickTaskStatus s : values()) {
      if (s.name().equalsIgnoreCase(code.trim())) {
        return s;
      }
    }
    throw BusinessException.badRequest("非法的领料任务状态：" + code);
  }
}
