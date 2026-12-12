package com.yangyun.llmai.common.db.entity.mes;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 带状态列的 MES 业务实体基类。
 *
 * <p>把 {@code status} 从 {@link MesBaseEntity} 单独拎出来的原因：并非所有表都有名为 {@code status} 的列。
 *
 * <ul>
 *   <li>{@code mes_stock} 的库存状态列名是 {@code stock_status}，由子类自己声明为 {@code stockStatus}；
 *   <li>{@code mes_stock_transaction} 完全没有状态列，出入库方向靠 {@code qty} 正负与 {@code transType} 表达。
 * </ul>
 *
 * <p>这两张表改继承本类，避免父类字段映射到不存在的列。其余有状态列的表继承本类。
 *
 * <h3>状态取值不在此约束</h3>
 *
 * <p>各表状态枚举互不相同（工单 7 态、工序计划 5 态、流转卡 6 态），塞进基类只会造成「基类定义一套、子类各自另一套」的假统一。 取值校验放在各自的 Service 状态机里（如工单的
 * {@code ProductionOrderStateMachine}）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public abstract class MesStatefulEntity extends MesBaseEntity {

  /** 状态机当前值，取值范围由各业务表的枚举决定。 */
  private String status;
}
