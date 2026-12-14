package com.yangyun.llmai.erp.port;

/**
 * 物料同步出站端口：ERP 物料变更时通知下游系统（MES）同步缓存。
 *
 * <p>ERP 不依赖 MES 模块，由 app 层提供实现（{@code MesItemSyncAdapter}）。 将来换 WMS 或独立物料中心只换实现。
 */
public interface ItemSyncPort {

  /**
   * 同步物料到下游系统（upsert 语义：存在则更新，不存在则创建）。
   *
   * @param itemCode 物料编码（唯一键）
   * @param itemName 物料名称
   * @param itemType 物料类型（RAW/SEMI/FINISHED 等）
   * @param spec 规格
   * @param unit 单位
   * @param traceType 追溯类型
   * @param shelfLifeDays 保质期天数（可为 null，下游用默认值）
   * @param defaultVersion 默认版本
   * @param standardCost 标准成本（可为 null）
   * @param status 状态（ACTIVE/INACTIVE/OBSOLETE）
   * @param remark 备注
   */
  void syncItem(
      String itemCode,
      String itemName,
      String itemType,
      String spec,
      String unit,
      String traceType,
      Integer shelfLifeDays,
      String defaultVersion,
      java.math.BigDecimal standardCost,
      String status,
      String remark);
}
