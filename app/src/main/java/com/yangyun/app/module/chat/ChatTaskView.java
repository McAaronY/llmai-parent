package com.yangyun.app.module.chat;

/**
 * 异步任务对外的视图对象。
 *
 * <p>为什么不直接把 {@link ChatTask} 返回给前端：ChatTask 里带着 userId / username （服务端归属校验与日志排查用），而项目的
 * ObjectMapper 在 record 上不吃 {@code @JsonIgnore} （实测组件注解与类级 {@code @JsonIgnoreProperties}
 * 都不生效，Spring MVC 用的序列化器 与手写 Bean 的配置不完全一致）。与其继续和序列化配置纠缠，不如显式定义一个「只含该露字段」的视图，
 * 这样字段清单一目了然，也不会因为序列化器行为变化而意外泄露。
 *
 * @param taskId 任务 ID
 * @param status 当前状态
 * @param progress 进度提示（人话）
 * @param result 成功时的完整回答（已经过 {@link AnswerSlimmer} 瘦身，不含提示词）
 * @param errorMessage 失败原因
 * @param createdAt 提交时间（epoch 毫秒）
 * @param finishedAt 结束时间（epoch 毫秒），未完成为 0
 */
public record ChatTaskView(
    String taskId,
    ChatTaskStatus status,
    String progress,
    Object result,
    String errorMessage,
    long createdAt,
    long finishedAt) {

  /**
   * 由内部任务对象转视图。
   *
   * @param task 内部任务；为 null 时返回 null
   * @return 视图对象
   */
  public static ChatTaskView from(ChatTask task) {
    if (task == null) {
      return null;
    }
    return new ChatTaskView(
        task.taskId(),
        task.status(),
        task.progress(),
        task.result(),
        task.errorMessage(),
        task.createdAt(),
        task.finishedAt());
  }
}
