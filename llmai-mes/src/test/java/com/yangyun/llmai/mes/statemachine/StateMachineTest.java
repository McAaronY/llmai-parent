package com.yangyun.llmai.mes.statemachine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yangyun.llmai.common.web.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 状态机与三大主状态机的迁移规则测试。
 *
 * <p>用例分两层：
 *
 * <ul>
 *   <li>{@code StateMachine} 自身行为：合法/非法迁移、终态拦截、错误消息可读性、可用目标查询；
 *   <li>{@link MesStateMachines} 三条业务状态机：逐条对照设计文档 §6.1 的状态表， 确保文档改了这里会失败。
 * </ul>
 */
@DisplayName("MES 状态机测试")
class StateMachineTest {

  /** 测试用简单状态枚举：新建 → 运行 → 结束，另有取消分支。 */
  enum DemoStatus {
    NEW,
    RUNNING,
    DONE,
    CANCELLED
  }

  private static StateMachine<DemoStatus> demoMachine() {
    return StateMachine.<DemoStatus>builder(DemoStatus.class)
        .allow(DemoStatus.NEW, DemoStatus.RUNNING, DemoStatus.CANCELLED)
        .allow(DemoStatus.RUNNING, DemoStatus.DONE)
        .terminal(DemoStatus.DONE, DemoStatus.CANCELLED)
        .build();
  }

  @Nested
  @DisplayName("StateMachine 通用行为")
  class GenericBehaviour {

    @Test
    @DisplayName("合法迁移返回目标状态")
    void shouldReturnTargetOnLegalTransition() {
      StateMachine<DemoStatus> machine = demoMachine();
      assertEquals(
          DemoStatus.RUNNING, machine.requireTransition(DemoStatus.NEW, DemoStatus.RUNNING));
      assertEquals(DemoStatus.DONE, machine.requireTransition(DemoStatus.RUNNING, DemoStatus.DONE));
    }

    @Test
    @DisplayName("非法迁移抛 400 并提示允许的目标")
    void shouldRejectIllegalTransition() {
      StateMachine<DemoStatus> machine = demoMachine();
      BusinessException ex =
          assertThrows(
              BusinessException.class,
              () -> machine.requireTransition(DemoStatus.NEW, DemoStatus.DONE));
      assertEquals(400, ex.getCode());
      assertTrue(ex.getMessage().contains("RUNNING"), "错误消息应提示允许的目标状态");
    }

    @Test
    @DisplayName("终态不可再迁移")
    void shouldRejectTransitionFromFinalState() {
      StateMachine<DemoStatus> machine = demoMachine();
      BusinessException ex =
          assertThrows(
              BusinessException.class,
              () -> machine.requireTransition(DemoStatus.DONE, DemoStatus.RUNNING));
      assertEquals(400, ex.getCode());
      assertTrue(ex.getMessage().contains("终态"), "错误消息应说明当前是终态");
    }

    @Test
    @DisplayName("当前状态为空视为数据异常")
    void shouldRejectNullFromState() {
      StateMachine<DemoStatus> machine = demoMachine();
      BusinessException ex =
          assertThrows(
              BusinessException.class, () -> machine.requireTransition(null, DemoStatus.RUNNING));
      assertTrue(ex.getMessage().contains("当前状态为空"));
    }

    @Test
    @DisplayName("目标状态为空抛 400")
    void shouldRejectNullToState() {
      StateMachine<DemoStatus> machine = demoMachine();
      assertThrows(BusinessException.class, () -> machine.requireTransition(DemoStatus.NEW, null));
    }

    @Test
    @DisplayName("登记迁移边时目标为空立即失败")
    void shouldFailFastWhenAllowHasNoTarget() {
      StateMachine.Builder<DemoStatus> builder = StateMachine.builder(DemoStatus.class);
      assertThrows(IllegalArgumentException.class, () -> builder.allow(DemoStatus.NEW));
    }

    @Test
    @DisplayName("声明终态为空立即失败")
    void shouldFailFastWhenTerminalHasNoState() {
      StateMachine.Builder<DemoStatus> builder = StateMachine.builder(DemoStatus.class);
      assertThrows(IllegalArgumentException.class, () -> builder.terminal());
    }

    @Test
    @DisplayName("canTransition 不抛异常，终态与空值返回 false")
    void canTransitionShouldNotThrow() {
      StateMachine<DemoStatus> machine = demoMachine();
      assertTrue(machine.canTransition(DemoStatus.NEW, DemoStatus.RUNNING));
      assertFalse(machine.canTransition(DemoStatus.DONE, DemoStatus.RUNNING));
      assertFalse(machine.canTransition(null, DemoStatus.RUNNING));
      assertFalse(machine.canTransition(DemoStatus.NEW, null));
    }

    @Test
    @DisplayName("allowedTargets 返回可迁移目标，终态返回空集")
    void allowedTargetsShouldReflectTransitions() {
      StateMachine<DemoStatus> machine = demoMachine();
      assertEquals(2, machine.allowedTargets(DemoStatus.NEW).size());
      assertTrue(machine.allowedTargets(DemoStatus.DONE).isEmpty());
      assertTrue(machine.allowedTargets(null).isEmpty());
    }
  }

  @Nested
  @DisplayName("工单状态机（文档 §6.1）")
  class ProductionOrderMachine {

    private final StateMachine<ProductionOrderStatus> machine = MesStateMachines.PRODUCTION_ORDER;

    @Test
    @DisplayName("文档状态表逐条通过：草稿→已下达→生产中→完工→关闭")
    void shouldFollowDocumentHappyPath() {
      machine.requireTransition(ProductionOrderStatus.DRAFT, ProductionOrderStatus.RELEASED);
      machine.requireTransition(ProductionOrderStatus.RELEASED, ProductionOrderStatus.IN_PROGRESS);
      machine.requireTransition(ProductionOrderStatus.IN_PROGRESS, ProductionOrderStatus.COMPLETED);
      machine.requireTransition(ProductionOrderStatus.COMPLETED, ProductionOrderStatus.CLOSED);
    }

    @Test
    @DisplayName("暂停与恢复：生产中↔暂停，暂停可关闭")
    void shouldSupportPauseAndResume() {
      machine.requireTransition(ProductionOrderStatus.IN_PROGRESS, ProductionOrderStatus.PAUSED);
      machine.requireTransition(ProductionOrderStatus.PAUSED, ProductionOrderStatus.IN_PROGRESS);
      machine.requireTransition(ProductionOrderStatus.PAUSED, ProductionOrderStatus.CLOSED);
    }

    @Test
    @DisplayName("已下达可取消，生产中不可直接取消")
    void onlyReleasedMayBeCancelled() {
      machine.requireTransition(ProductionOrderStatus.DRAFT, ProductionOrderStatus.CANCELLED);
      machine.requireTransition(ProductionOrderStatus.RELEASED, ProductionOrderStatus.CANCELLED);
      assertFalse(
          machine.canTransition(
              ProductionOrderStatus.IN_PROGRESS, ProductionOrderStatus.CANCELLED));
    }

    @Test
    @DisplayName("关闭与取消是终态")
    void closedAndCancelledAreFinal() {
      assertFalse(
          machine.canTransition(ProductionOrderStatus.CLOSED, ProductionOrderStatus.IN_PROGRESS));
      assertFalse(
          machine.canTransition(ProductionOrderStatus.CANCELLED, ProductionOrderStatus.RELEASED));
    }

    @Test
    @DisplayName("草稿不能跳过已下达直接生产")
    void draftCannotJumpToInProgress() {
      assertFalse(
          machine.canTransition(ProductionOrderStatus.DRAFT, ProductionOrderStatus.IN_PROGRESS));
    }

    @Test
    @DisplayName("状态码解析：大小写不敏感，非法值抛 400")
    void shouldParseStatusCodeInsensitively() {
      assertEquals(ProductionOrderStatus.RELEASED, ProductionOrderStatus.of("released"));
      assertEquals(ProductionOrderStatus.RELEASED, ProductionOrderStatus.of("RELEASED"));
      assertEquals(ProductionOrderStatus.RELEASED, ProductionOrderStatus.of(" released "));
      assertThrows(BusinessException.class, () -> ProductionOrderStatus.of("not_a_status"));
      assertThrows(BusinessException.class, () -> ProductionOrderStatus.of(" "));
    }
  }

  @Nested
  @DisplayName("工序计划状态机")
  class OperationPlanMachine {

    private final StateMachine<OperationPlanStatus> machine = MesStateMachines.OPERATION_PLAN;

    @Test
    @DisplayName("待派工→已派工→生产中→已完成")
    void shouldFollowHappyPath() {
      machine.requireTransition(
          OperationPlanStatus.PENDING_DISPATCH, OperationPlanStatus.DISPATCHED);
      machine.requireTransition(OperationPlanStatus.DISPATCHED, OperationPlanStatus.IN_PROGRESS);
      machine.requireTransition(OperationPlanStatus.IN_PROGRESS, OperationPlanStatus.COMPLETED);
    }

    @Test
    @DisplayName("待派工不能直接生产中，必须先派工")
    void pendingMustBeDispatchedFirst() {
      assertFalse(
          machine.canTransition(
              OperationPlanStatus.PENDING_DISPATCH, OperationPlanStatus.IN_PROGRESS));
    }

    @Test
    @DisplayName("已完成是终态")
    void completedIsFinal() {
      assertFalse(
          machine.canTransition(OperationPlanStatus.COMPLETED, OperationPlanStatus.IN_PROGRESS));
    }

    @Test
    @DisplayName("状态码解析非法值抛 400")
    void shouldRejectUnknownStatusCode() {
      assertEquals(OperationPlanStatus.DISPATCHED, OperationPlanStatus.of("dispatched"));
      assertThrows(BusinessException.class, () -> OperationPlanStatus.of("xxx"));
    }
  }

  @Nested
  @DisplayName("流转卡状态机")
  class WorkCardMachine {

    private final StateMachine<WorkCardStatus> machine = MesStateMachines.WORK_CARD;

    @Test
    @DisplayName("扫码进站：待加工→在制")
    void scanInMovesToInProgress() {
      machine.requireTransition(WorkCardStatus.PENDING, WorkCardStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("出站待检：在制→待检→在制（继续下道工序）")
    void scanOutThenContinue() {
      machine.requireTransition(WorkCardStatus.IN_PROGRESS, WorkCardStatus.PENDING_QC);
      machine.requireTransition(WorkCardStatus.PENDING_QC, WorkCardStatus.IN_PROGRESS);
    }

    @Test
    @DisplayName("冻结后可解冻继续，也可报废")
    void frozenMayResumeOrScrap() {
      machine.requireTransition(WorkCardStatus.IN_PROGRESS, WorkCardStatus.FROZEN);
      machine.requireTransition(WorkCardStatus.FROZEN, WorkCardStatus.IN_PROGRESS);
      machine.requireTransition(WorkCardStatus.FROZEN, WorkCardStatus.SCRAPPED);
    }

    @Test
    @DisplayName("报废是终态")
    void scrappedIsFinal() {
      assertFalse(machine.canTransition(WorkCardStatus.SCRAPPED, WorkCardStatus.IN_PROGRESS));
    }

    @Test
    @DisplayName("待加工不能直接待检，必须先开工")
    void pendingCannotGoToPendingQc() {
      assertFalse(machine.canTransition(WorkCardStatus.PENDING, WorkCardStatus.PENDING_QC));
    }

    @Test
    @DisplayName("状态码解析非法值抛 400")
    void shouldRejectUnknownStatusCode() {
      assertEquals(WorkCardStatus.PENDING_QC, WorkCardStatus.of("pending_qc"));
      assertThrows(BusinessException.class, () -> WorkCardStatus.of("???"));
    }
  }
}
