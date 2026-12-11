package com.yangyun.app.module.chat;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 异步长任务的状态快照（存 Redis，JSON 序列化）。
 *
 * <p>状态机：{@code PENDING}（已提交未开始）→ {@code RUNNING}（执行中） → {@code SUCCESS} / {@code FAILED} / {@code
 * CANCELLED}（三个终态）。
 *
 * <p>终态判定见 {@link #isFinal()}，前端据此停止轮询。
 *
 * @param taskId 任务 ID（UUID）
 * @param userId 提交者用户 ID，未登录为 null（此时任何人凭 taskId 都能查，故未登录不建议用异步接口）
 * @param username 提交者用户名（日志与排查用）
 * @param status 当前状态
 * @param progress 进度提示（人话，如「已调用 blogAgent」），前端可展示
 * @param result 成功时的完整回答（结构同同步接口的 data）
 * @param errorMessage 失败原因
 * @param createdAt 提交时间（epoch 毫秒；用 long 而不是 Instant，避免依赖 Jackson 的 JSR-310 模块配置）
 * @param finishedAt 结束时间（epoch 毫秒），未完成为 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatTask(
    String taskId,
    /**
     * 提交者 ID：只用于服务端归属校验，不回给前端。
     *
     * <p>{@code @JsonIgnore} 标在组件上对 record 序列化不生效（Jackson 走构造器参数路径， 不会读组件上的注解），所以下面用显式 accessor
     * 方法覆盖来排除。
     */
    Long userId,
    /** 提交者用户名：只用于日志排查，不回给前端 */
    String username,
    ChatTaskStatus status,
    String progress,
    Object result,
    String errorMessage,
    long createdAt,
    long finishedAt) {

  /**
   * 是否已到终态。
   *
   * <p>加 {@code @JsonIgnore} 的原因：Jackson 会把 {@code isXxx()} 当成名为 {@code xxx} 的属性， 于是序列化时多写一个 {@code
   * "final": true}，反序列化时又因为 record 没有这个字段而直接抛 UnrecognizedPropertyException ——
   * 任务状态会永远读不出来。派生方法必须显式排除。
   *
   * @return true 表示不会再变化，前端可以停止轮询
   */
  @JsonIgnore
  public boolean isFinal() {
    return status != null && status.isFinal();
  }

  /**
   * 归属信息不出服务端：显式覆盖 accessor 让 Jackson 忽略。
   *
   * <p>record 的组件注解在序列化侧不被采纳（Jackson 认的是 getter 方法上的注解）， 因此这里手写 getter 并标注
   * {@code @JsonIgnore}。字段本身仍保留， 服务端做归属校验时照常用 {@code task.userId()} 读 record 访问器。
   */
  @JsonIgnore
  public Long getUserId() {
    return userId;
  }

  /** 同 {@link #getUserId()}：用户名只用于日志排查 */
  @JsonIgnore
  public String getUsername() {
    return username;
  }

  /**
   * 新建一个待执行任务。
   *
   * @param taskId 任务 ID
   * @param userId 提交者 ID
   * @param username 提交者用户名
   * @return 状态为 PENDING 的任务
   */
  public static ChatTask pending(String taskId, Long userId, String username) {
    return new ChatTask(
        taskId,
        userId,
        username,
        ChatTaskStatus.PENDING,
        null,
        null,
        null,
        System.currentTimeMillis(),
        0L);
  }

  /**
   * 标记为执行中。
   *
   * @param progress 进度提示
   * @return 新快照
   */
  public ChatTask running(String progress) {
    return new ChatTask(
        taskId,
        userId,
        username,
        ChatTaskStatus.RUNNING,
        progress,
        result,
        errorMessage,
        createdAt,
        finishedAt);
  }

  /**
   * 标记为成功。
   *
   * @param result 完整回答
   * @return 新快照
   */
  public ChatTask success(Object result) {
    return new ChatTask(
        taskId,
        userId,
        username,
        ChatTaskStatus.SUCCESS,
        progress,
        result,
        null,
        createdAt,
        System.currentTimeMillis());
  }

  /**
   * 标记为失败。
   *
   * @param errorMessage 失败原因
   * @return 新快照
   */
  public ChatTask failed(String errorMessage) {
    return new ChatTask(
        taskId,
        userId,
        username,
        ChatTaskStatus.FAILED,
        progress,
        null,
        errorMessage,
        createdAt,
        System.currentTimeMillis());
  }

  /**
   * 标记为已取消。
   *
   * @return 新快照
   */
  public ChatTask cancelled() {
    return new ChatTask(
        taskId,
        userId,
        username,
        ChatTaskStatus.CANCELLED,
        progress,
        null,
        "任务已被取消",
        createdAt,
        System.currentTimeMillis());
  }
}
