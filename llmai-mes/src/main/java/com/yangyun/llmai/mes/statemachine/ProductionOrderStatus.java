package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;

/**
 * 生产工单状态，依据《MES 系统模块与数据表设计说明》§6.1 状态表。
 *
 * <p>状态只能单向推进或按规则回退，所有迁移写审计日志；涉及人决策的迁移在 BPMN 中走审批， MES 只存 {@code processInstanceId} 与结论。
 */
public enum ProductionOrderStatus {

  /** 草稿：新建工单。可去已下达、取消。 */
  DRAFT("草稿"),

  /** 已下达：齐套校验通过并锁版本快照。可去生产中、暂停、取消。 */
  RELEASED("已下达"),

  /** 生产中：首道工序首次报工。可去暂停、完工。 */
  IN_PROGRESS("生产中"),

  /** 暂停：缺料、设备故障、质量异常。可去生产中、关闭。 */
  PAUSED("暂停"),

  /** 完工：末道工序报工且 FQC 合格。可去关闭。 */
  COMPLETED("完工"),

  /** 关闭：工单结算、余料退库完成，终态。 */
  CLOSED("关闭"),

  /** 取消：终态。 */
  CANCELLED("取消");

  private final String label;

  ProductionOrderStatus(String label) {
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
  public static ProductionOrderStatus of(String code) {
    if (code == null || code.isBlank()) {
      throw BusinessException.badRequest("工单状态不能为空");
    }
    for (ProductionOrderStatus s : values()) {
      if (s.name().equalsIgnoreCase(code.trim())) {
        return s;
      }
    }
    throw BusinessException.badRequest("非法的工单状态：" + code);
  }
}
