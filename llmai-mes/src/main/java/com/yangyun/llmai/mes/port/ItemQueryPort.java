package com.yangyun.llmai.mes.port;

/**
 * 物料查询出站端口：MES 校验物料存在性与取追溯类型，数据源头在 ERP。
 *
 * <p>MES 不依赖 ERP 模块，由 app 层提供实现（{@code ErpItemQueryAdapter}）。 将来换独立物料中心只换实现。
 */
public interface ItemQueryPort {

  /**
   * 校验物料存在且生效，不存在或停用则抛异常。
   *
   * @param itemId 物料 ID
   * @throws com.yangyun.llmai.common.web.BusinessException 物料不存在或已停用
   */
  void requireActiveItem(Long itemId);

  /**
   * 取物料追溯类型（BATCH/SN/NONE）。
   *
   * @param itemId 物料 ID
   * @return 追溯类型
   * @throws com.yangyun.llmai.common.web.BusinessException 物料不存在
   */
  String getTraceType(Long itemId);
}
