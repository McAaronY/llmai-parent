package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;

/**
 * MES 主数据启用状态（mes_work_center、mes_location、mes_dict 等表的 status 列）。
 *
 * <p>取值与数据库注释一致：小写 {@code active}/{@code disabled}。集中定义，避免各 Service 各自 维护字符串常量导致漂移。
 */
public enum MesEnableStatus {

  /** 启用：可正常使用。 */
  ACTIVE("active", "启用"),

  /** 停用：不可使用，但历史数据仍可解释。 */
  DISABLED("disabled", "停用");

  private final String code;
  private final String label;

  MesEnableStatus(String code, String label) {
    this.code = code;
    this.label = label;
  }

  /** 数据库存储值。 */
  public String getCode() {
    return code;
  }

  /** 中文显示名。 */
  public String getLabel() {
    return label;
  }

  /**
   * 按存储值解析状态，非法值抛 400。
   *
   * @param code 存储值，大小写不敏感
   * @return 状态枚举
   */
  public static MesEnableStatus of(String code) {
    if (code == null || code.isBlank()) {
      throw BusinessException.badRequest("状态不能为空");
    }
    for (MesEnableStatus s : values()) {
      if (s.code.equalsIgnoreCase(code.trim())) {
        return s;
      }
    }
    throw BusinessException.badRequest("非法的启用状态：" + code);
  }
}
