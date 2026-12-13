package com.yangyun.app.config.erp;

import com.yangyun.llmai.erp.port.WorkOrderDispatchPort;
import com.yangyun.llmai.mes.dto.ProductionOrderDtos;
import com.yangyun.llmai.mes.service.MesProductionOrderService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 工单下发端口的 MES 实现。
 *
 * <p>放在 app 层的原因：ERP 模块不依赖 llmai-mes（避免上游依赖下游）， MES 也不依赖 llmai-erp。只有 app 层能同时看到两者， 由它做适配把 ERP
 * 的下发指令翻译成 MES 的工单创建请求。
 *
 * <p>来源类型固定写 MASTER_PLAN、来源单号写计划单号对应的工单号， 便于从 MES 工单反向追溯到 ERP 计划。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MesWorkOrderDispatchAdapter implements WorkOrderDispatchPort {

  /** MES 工单来源类型：主计划（生产计划下发）。 */
  private static final String SOURCE_TYPE_MASTER_PLAN = "MASTER_PLAN";

  private final MesProductionOrderService orderService;

  @Override
  public Long dispatch(DispatchCommand command) {
    ProductionOrderDtos.CreateOrderRequest request = new ProductionOrderDtos.CreateOrderRequest();
    request.setOrderNo(command.orderNo());
    request.setSourceType(SOURCE_TYPE_MASTER_PLAN);
    request.setSourceNo(command.orderNo());
    request.setItemId(command.itemId());
    request.setPlanQty(command.planQty());
    request.setItemVersion(command.itemVersion());
    request.setBomVersion(command.bomVersion());
    request.setRoutingVersion(command.routingVersion());
    request.setPlanStartTime(command.planStartTime());
    request.setPlanEndTime(command.planEndTime());
    request.setPriority(command.priority());
    request.setRemark(command.remark());

    List<ProductionOrderDtos.OperationRequest> operations =
        command.operations().stream()
            .map(
                op -> {
                  ProductionOrderDtos.OperationRequest or =
                      new ProductionOrderDtos.OperationRequest();
                  or.setOpSeq(op.opSeq());
                  or.setOpName(op.opName());
                  or.setWorkCenterId(op.workCenterId());
                  or.setWorkGroupId(op.workGroupId());
                  or.setExecMode(op.execMode());
                  return or;
                })
            .toList();
    request.setOperations(operations);

    Long orderId = orderService.create(request);
    log.debug(
        "[ERP→MES] 生产计划下发已创建工单 orderId={} 工单号={} 物料={} 数量={}",
        orderId,
        command.orderNo(),
        command.itemId(),
        command.planQty());
    return orderId;
  }
}
