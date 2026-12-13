package com.yangyun.app.config.erp;

import com.yangyun.llmai.erp.port.StockInboundPort;
import com.yangyun.llmai.mes.dto.StockDtos;
import com.yangyun.llmai.mes.service.MesStockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 库存入库端口的 MES 实现。
 *
 * <p>放在 app 层的原因：ERP 模块不依赖 llmai-mes（避免上游依赖下游）， MES 也不依赖 llmai-erp。只有 app 层能同时看到两者， 由它做适配把 ERP
 * 的入库指令翻译成 MES 的入库请求。
 *
 * <p>这样 ERP 侧代码里没有出现任何 MES 类型，将来库存若交给独立 WMS， 只需新增另一个实现，ERP 不动。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MesStockInboundAdapter implements StockInboundPort {

  private final MesStockService stockService;

  @Override
  public void inbound(InboundCommand command) {
    StockDtos.InboundRequest request = new StockDtos.InboundRequest();
    request.setItemId(command.itemId());
    request.setBatchNo(command.batchNo());
    request.setLocationId(command.locationId());
    request.setQty(command.qty());
    request.setStockStatus(command.stockStatus());
    request.setExpireAt(command.expireAt());
    request.setRemark(command.remark());

    Long stockId = stockService.inbound(request);
    log.debug(
        "[ERP→MES] 采购入库已写入库存 stockId={} 物料={} 数量={} 库位={}",
        stockId,
        command.itemId(),
        command.qty(),
        command.locationId());
  }
}
