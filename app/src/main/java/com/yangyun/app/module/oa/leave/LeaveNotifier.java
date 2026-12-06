package com.yangyun.app.module.oa.leave;

/**
 * 请假流程通知扩展点。
 *
 * <p>请假流程中存在需要主动告知申请人的场景（例如：申请人没有配置审批人，申请被自动取消）。 平台当前尚未接入邮件、站内信等消息组件，因此这里只定义接口，由 {@link
 * LoggingLeaveNotifier} 提供仅落日志的默认实现；后续接入邮件或消息组件时，新增一个实现类并标注 {@code @Primary} 或移除旧实现即可，业务代码无需改动。
 *
 * <p>约定：实现方**不得抛异常**打断主流程。通知失败不能影响请假单与流程实例的状态流转， 这一点由调用方 {@code LeaveProcessOrchestrator} 用
 * try/catch 兜底保证。
 */
public interface LeaveNotifier {

  /**
   * 通知申请人。
   *
   * @param request 通知内容
   */
  void notifyApplicant(LeaveNotification request);
}
