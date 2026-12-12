package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;

/** 工单工序计划状态，依据设计文档 mes_operation_plan.status 定义。 */
public enum OperationPlanStatus {

  /** 待派工。 */
  PENDING_DISPATCH("待派工"),

  /** 已派工：已指派工作中心与班组。 */
  DISPATCHED("已派工"),

  /** 生产中：首次报工后进入。 */
  IN_PROGRESS("生产中"),

  /** 已完成：报工数量达标。 */
  COMPLETED("已完成"),

  /** 暂停：缺料或设备异常。 */
  PAUSED("暂停");

  private final String label;

  OperationPlanStatus(String label) {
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
  public static OperationPlanStatus of(String code) {
    if (code == null || code.isBlank()) {
      throw BusinessException.badRequest("工序状态不能为空");
    }
    for (OperationPlanStatus s : values()) {
      if (s.name().equalsIgnoreCase(code.trim())) {
        return s;
      }
    }
    throw BusinessException.badRequest("非法的工序状态：" + code);
  }
}
