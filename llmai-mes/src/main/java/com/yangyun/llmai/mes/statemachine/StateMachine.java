package com.yangyun.llmai.mes.statemachine;

import com.yangyun.llmai.common.web.BusinessException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 状态机：定义状态集合与合法迁移，迁移不合法直接抛业务异常。
 *
 * <p>依据《MES 系统模块与数据表设计说明》设计原则 2「状态机」：工单、工序、流转卡、检验任务、不合格单都有明确状态集合与合法迁移，每次迁移落日志，而不是随手改 {@code status}
 * 字段。
 *
 * <h3>用法</h3>
 *
 * <pre>
 * private static final StateMachine&lt;OrderStatus&gt; ORDER_MACHINE =
 *     StateMachine.&lt;OrderStatus&gt;builder(OrderStatus.class)
 *         .allow(DRAFT, RELEASED, CANCELLED)
 *         .allow(RELEASED, IN_PROGRESS, PAUSED, CANCELLED)
 *         .terminal(COMPLETED, CLOSED, CANCELLED)
 *         .build();
 * </pre>
 *
 * <p>校验失败抛出的是 400，消息里带上「允许的目标状态」，前端可直接展示，不必回头翻文档。
 *
 * @param <S> 状态枚举类型
 */
public final class StateMachine<S extends Enum<S>> {

  /** 状态 → 允许迁移到的状态集合；未登记的源状态视为无出边。 */
  private final Map<S, Set<S>> transitions;

  /** 终态集合：进入后不可再迁移。 */
  private final Set<S> finalStates;

  private StateMachine(Map<S, Set<S>> transitions, Set<S> finalStates) {
    this.transitions = transitions;
    this.finalStates = finalStates;
  }

  /**
   * 创建构建器。
   *
   * @param enumType 状态枚举类型，用于建 EnumMap/EnumSet
   * @param <S> 状态枚举类型
   * @return 构建器
   */
  public static <S extends Enum<S>> Builder<S> builder(Class<S> enumType) {
    return new Builder<>(enumType);
  }

  /**
   * 校验迁移合法性并返回目标状态。
   *
   * @param from 当前状态，为空视为数据异常
   * @param to 目标状态
   * @return 目标状态原值
   * @throws BusinessException 当前状态为空、处于终态、或迁移不在白名单内
   */
  public S requireTransition(S from, S to) {
    if (from == null) {
      throw BusinessException.badRequest("当前状态为空，无法执行状态迁移");
    }
    if (to == null) {
      throw BusinessException.badRequest("目标状态为空");
    }
    if (finalStates.contains(from)) {
      throw BusinessException.badRequest("当前状态 %s 已是终态，不可再迁移".formatted(from.name()));
    }
    if (!canTransition(from, to)) {
      throw BusinessException.badRequest(
          "不允许从 %s 迁移到 %s，当前允许的目标：%s".formatted(from.name(), to.name(), describeAllowed(from)));
    }
    return to;
  }

  /**
   * 判断迁移是否合法，供查询类接口预演，不抛异常。
   *
   * @param from 当前状态
   * @param to 目标状态
   * @return 合法返回 true
   */
  public boolean canTransition(S from, S to) {
    if (from == null || to == null || finalStates.contains(from)) {
      return false;
    }
    return transitions.getOrDefault(from, Set.of()).contains(to);
  }

  /**
   * 当前状态允许迁移到的目标集合，供前端渲染可用按钮。
   *
   * @param from 当前状态
   * @return 目标集合，终态返回空集
   */
  public Set<S> allowedTargets(S from) {
    if (from == null || finalStates.contains(from)) {
      return Set.of();
    }
    return transitions.getOrDefault(from, Set.of());
  }

  /** 把允许的目标状态拼成可读文案。 */
  private String describeAllowed(S from) {
    Set<S> allowed = allowedTargets(from);
    if (allowed.isEmpty()) {
      return "无";
    }
    return allowed.stream().map(Enum::name).sorted().collect(Collectors.joining("、"));
  }

  /**
   * 状态机构建器。
   *
   * @param <S> 状态枚举类型
   */
  public static final class Builder<S extends Enum<S>> {

    private final Class<S> enumType;

    /** 迁移表用 {@link EnumMap} 而非 {@code HashMap}：键是枚举，查表走数组下标， 且能避免枚举实例参与 hash。 */
    private final Map<S, Set<S>> transitions;

    private final Set<S> finalStates;

    private Builder(Class<S> enumType) {
      this.enumType = enumType;
      this.transitions = new EnumMap<>(enumType);
      this.finalStates = EnumSet.noneOf(enumType);
    }

    /**
     * 登记迁移边：{@code from} 可以迁往 {@code targets} 中的任一状态。
     *
     * @param from 源状态
     * @param targets 目标状态，至少一个
     * @return 构建器自身
     * @throws IllegalArgumentException 目标为空
     */
    public Builder<S> allow(S from, S... targets) {
      if (targets == null || targets.length == 0) {
        throw new IllegalArgumentException("迁移目标不能为空：" + from.name());
      }
      transitions
          .computeIfAbsent(from, k -> EnumSet.noneOf(enumType))
          .addAll(Arrays.asList(targets));
      return this;
    }

    /**
     * 声明终态：进入后不可再迁往任何状态，即使别处登记了出边也不生效。
     *
     * @param states 终态，至少一个
     * @return 构建器自身
     */
    public Builder<S> terminal(S... states) {
      if (states == null || states.length == 0) {
        throw new IllegalArgumentException("终态不能为空");
      }
      finalStates.addAll(Arrays.asList(states));
      return this;
    }

    /**
     * 产出状态机。
     *
     * @return 状态机实例
     */
    public StateMachine<S> build() {
      return new StateMachine<>(transitions, finalStates);
    }
  }
}
