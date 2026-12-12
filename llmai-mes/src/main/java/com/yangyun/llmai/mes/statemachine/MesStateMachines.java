package com.yangyun.llmai.mes.statemachine;

/**
 * MES 三大主状态机的集中定义。
 *
 * <p>迁移规则严格照《MES 系统模块与数据表设计说明》§6.1 的状态表与 §3.3 的执行流程， 集中放一处便于与文档逐条对照，业务代码只调 {@link
 * StateMachine#requireTransition}。
 *
 * <p><b>涉及人决策的迁移不在这里判断</b>：工单变更数量/工艺、特采让步接收、报废审批等走 BPMN， MES 只存 {@code processInstanceId} 与审批结论，见
 * §6.2。
 */
public final class MesStateMachines {

  /**
   * 工单状态机（§6.1）。
   *
   * <ul>
   *   <li>草稿 → 已下达、取消；
   *   <li>已下达 → 生产中、暂停、取消（变更数量或工艺时走审批）；
   *   <li>生产中 → 暂停、完工；
   *   <li>暂停 → 生产中、关闭（长停或改单走审批）；
   *   <li>完工 → 关闭；关闭与取消是终态。
   * </ul>
   */
  public static final StateMachine<ProductionOrderStatus> PRODUCTION_ORDER =
      StateMachine.<ProductionOrderStatus>builder(ProductionOrderStatus.class)
          .allow(
              ProductionOrderStatus.DRAFT,
              ProductionOrderStatus.RELEASED,
              ProductionOrderStatus.CANCELLED)
          .allow(
              ProductionOrderStatus.RELEASED,
              ProductionOrderStatus.IN_PROGRESS,
              ProductionOrderStatus.PAUSED,
              ProductionOrderStatus.CANCELLED)
          .allow(
              ProductionOrderStatus.IN_PROGRESS,
              ProductionOrderStatus.PAUSED,
              ProductionOrderStatus.COMPLETED)
          .allow(
              ProductionOrderStatus.PAUSED,
              ProductionOrderStatus.IN_PROGRESS,
              ProductionOrderStatus.CLOSED)
          .allow(ProductionOrderStatus.COMPLETED, ProductionOrderStatus.CLOSED)
          .terminal(ProductionOrderStatus.CLOSED, ProductionOrderStatus.CANCELLED)
          .build();

  /**
   * 工序计划状态机（§3.3 派工与报工流程）。
   *
   * <ul>
   *   <li>待派工 → 已派工；
   *   <li>已派工 → 生产中、暂停（改派工作中心仍算已派工）；
   *   <li>生产中 → 已完成、暂停；
   *   <li>暂停 → 生产中、已完成；已完成是终态。
   * </ul>
   */
  public static final StateMachine<OperationPlanStatus> OPERATION_PLAN =
      StateMachine.<OperationPlanStatus>builder(OperationPlanStatus.class)
          .allow(OperationPlanStatus.PENDING_DISPATCH, OperationPlanStatus.DISPATCHED)
          .allow(
              OperationPlanStatus.DISPATCHED,
              OperationPlanStatus.IN_PROGRESS,
              OperationPlanStatus.PAUSED)
          .allow(
              OperationPlanStatus.IN_PROGRESS,
              OperationPlanStatus.COMPLETED,
              OperationPlanStatus.PAUSED)
          .allow(
              OperationPlanStatus.PAUSED,
              OperationPlanStatus.IN_PROGRESS,
              OperationPlanStatus.COMPLETED)
          .terminal(OperationPlanStatus.COMPLETED)
          .build();

  /**
   * 流转卡状态机（§3.3 与 §4.3.3）。
   *
   * <ul>
   *   <li>待加工 → 在制（扫码进站）、冻结；
   *   <li>在制 → 待检（扫码出站且需质检）、冻结、报废；
   *   <li>待检 → 在制（继续下道工序，卡未走完全部工序）、报废；
   *   <li>冻结 → 在制（解冻后继续）、报废；报废是终态。
   * </ul>
   *
   * <p>「已完工」由业务判定（末道工序出站）而非状态机迁移触发，因此不在此登记出边， 由流转卡服务在末道工序出站时直接置为 COMPLETED。
   */
  public static final StateMachine<WorkCardStatus> WORK_CARD =
      StateMachine.<WorkCardStatus>builder(WorkCardStatus.class)
          .allow(WorkCardStatus.PENDING, WorkCardStatus.IN_PROGRESS, WorkCardStatus.FROZEN)
          .allow(
              WorkCardStatus.IN_PROGRESS,
              WorkCardStatus.PENDING_QC,
              WorkCardStatus.FROZEN,
              WorkCardStatus.SCRAPPED)
          .allow(WorkCardStatus.PENDING_QC, WorkCardStatus.IN_PROGRESS, WorkCardStatus.SCRAPPED)
          .allow(WorkCardStatus.FROZEN, WorkCardStatus.IN_PROGRESS, WorkCardStatus.SCRAPPED)
          .terminal(WorkCardStatus.SCRAPPED)
          .build();

  private MesStateMachines() {}
}
