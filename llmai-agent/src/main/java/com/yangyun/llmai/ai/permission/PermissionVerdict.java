package com.yangyun.llmai.ai.permission;

/**
 * 权限决策结论（带理由）。
 *
 * <p>相比 {@link PermissionDecision} 枚举多带一个 {@code reason}：拒绝时要把「为什么被拒、模型该怎么纠正」
 * 交回大模型，否则模型只会看到一句通用拒绝文案，无法自我纠正（例如实体校验要求它先去查证工具查真实标识）。
 *
 * @param decision 权限决策
 * @param reason 拒绝/待确认时给模型看的说明，允许为空
 */
public record PermissionVerdict(PermissionDecision decision, String reason) {

  /** 用不带理由的决策构造（理由为空）。 */
  public static PermissionVerdict of(PermissionDecision decision) {
    return new PermissionVerdict(decision, null);
  }

  /** 用带理由的决策构造。 */
  public static PermissionVerdict of(PermissionDecision decision, String reason) {
    return new PermissionVerdict(decision, reason);
  }
}
