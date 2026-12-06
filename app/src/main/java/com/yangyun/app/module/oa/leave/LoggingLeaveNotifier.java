package com.yangyun.app.module.oa.leave;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 请假通知的默认实现：仅记录日志。
 *
 * <p>平台尚未接入邮件/站内信等组件，先用日志保证「通知动作确实发生了」可被运维追溯。 接入真实渠道时新增实现类并标记 {@code @Primary}，或直接替换本类， 业务代码（{@code
 * LeaveProcessOrchestrator}）依赖的是 {@link LeaveNotifier} 接口，无需改动。
 */
@Slf4j
@Component
public class LoggingLeaveNotifier implements LeaveNotifier {

  @Override
  public void notifyApplicant(LeaveNotification request) {
    if (request == null) {
      return;
    }
    log.info(
        "[请假通知] 场景={} 接收人={} 请假单={} 标题={} 内容={}",
        request.getScene(),
        request.getReceiverId(),
        request.getLeaveRequestId(),
        request.getTitle(),
        request.getContent());
  }
}
