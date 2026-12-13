package com.yangyun.llmai.erp.port;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 库存入库的出站端口。
 *
 * <p>ERP 需要把采购入库结果写入仓库台账，但「台账长什么样、怎么记流水」是 MES 的事。 用端口（接口）而不是直接调用 MES 的 Service，是为了：
 *
 * <ul>
 *   <li>ERP 不依赖 llmai-mes 模块，避免上游模块依赖下游造成耦合；
 *   <li>实现方可以替换——将来若库存交给独立 WMS，只换实现，ERP 代码不动。
 * </ul>
 *
 * <p>实现由 app 层提供（那里能同时看到两个模块）。
 */
public interface StockInboundPort {

  /**
   * 写入一笔库存入库。
   *
   * @param command 入库指令
   * @throws com.yangyun.llmai.common.web.BusinessException 入库失败时抛出，ERP 侧据此回滚
   */
  void inbound(InboundCommand command);

  /** 入库指令。 */
  record InboundCommand(
      Long itemId,
      String batchNo,
      Long locationId,
      BigDecimal qty,
      String stockStatus,
      Date expireAt,
      String remark) {}
}
