package com.yangyun.app.module.chat;

/**
 * 异步长任务的状态枚举。
 *
 * <p>与前端 {@code agent-async-types.ts} 的 ChatTaskStatus 一一对应，改名要同步改前端。
 */
public enum ChatTaskStatus {

  /** 已提交，还没开始跑（在队列里排队） */
  PENDING,

  /** 正在执行 */
  RUNNING,

  /** 执行成功，result 里有完整回答 */
  SUCCESS,

  /** 执行失败，errorMessage 里有原因 */
  FAILED,

  /** 用户主动取消 */
  CANCELLED;

  /**
   * 是否终态。
   *
   * @return true 表示状态不会再变化
   */
  public boolean isFinal() {
    return this == SUCCESS || this == FAILED || this == CANCELLED;
  }
}
