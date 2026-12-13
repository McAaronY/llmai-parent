package com.yangyun.llmai.erp.port;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * 生产工单下发的出站端口。
 *
 * <p>ERP 生产计划下发时需要在 MES 创建工单，但「工单怎么建、工序怎么挂、状态怎么流转」是 MES 的事。 用端口（接口）而不是直接调用 MES 的 Service，是为了：
 *
 * <ul>
 *   <li>ERP 不依赖 llmai-mes 模块，避免上游模块依赖下游造成耦合；
 *   <li>实现方可以替换——将来若工单中心独立，只换实现，ERP 代码不动。
 * </ul>
 *
 * <p>实现由 app 层提供（那里能同时看到两个模块）。
 */
public interface WorkOrderDispatchPort {

  /**
   * 下发一张生产工单。
   *
   * @param command 下发指令
   * @return 新建的 MES 工单ID
   * @throws com.yangyun.llmai.common.web.BusinessException 下发失败时抛出，ERP 侧据此回滚
   */
  Long dispatch(DispatchCommand command);

  /**
   * 下发指令。
   *
   * <p>{@code sourceType} 固定为 {@code MASTER_PLAN}、{@code sourceNo} 为计划单号， 由实现方写入 MES
   * 工单的来源字段，便于双向追溯。
   *
   * <p>工序清单由调用方传入：工序属于「怎么生产」，应来自工艺路线， 但工艺路线表尚未建设，一期由下发请求随带工序。
   */
  record DispatchCommand(
      String orderNo,
      Long itemId,
      BigDecimal planQty,
      String itemVersion,
      String bomVersion,
      String routingVersion,
      Date planStartTime,
      Date planEndTime,
      Integer priority,
      String remark,
      List<Operation> operations) {}

  /** 工单工序。 */
  record Operation(
      Integer opSeq, String opName, Long workCenterId, Long workGroupId, String execMode) {}
}
