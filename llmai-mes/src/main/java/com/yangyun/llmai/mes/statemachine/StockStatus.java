package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;

/** 线边库存状态（mes_stock.stock_status）。 */
public enum StockStatus {

  /** 正常：可领可用。 */
  NORMAL("正常"),

  /** 待质检：入库后未放行，不可领。 */
  PENDING_QC("待质检"),

  /** 冻结：质量异常临时挂起，不可领。 */
  FROZEN("冻结"),

  /** 已报废：终态。 */
  SCRAPPED("已报废");

  private final String label;

  StockStatus(String label) {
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
  public static StockStatus of(String code) {
    if (code == null || code.isBlank()) {
      throw BusinessException.badRequest("库存状态不能为空");
    }
    for (StockStatus s : values()) {
      if (s.name().equalsIgnoreCase(code.trim())) {
        return s;
      }
    }
    throw BusinessException.badRequest("非法的库存状态：" + code);
  }
}
