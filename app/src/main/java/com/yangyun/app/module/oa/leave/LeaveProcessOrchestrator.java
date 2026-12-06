package com.yangyun.app.module.oa.leave;

import com.yangyun.llmai.common.db.entity.oa.LeaveRequestEntity;
import com.yangyun.llmai.common.db.mapper.oa.LeaveRequestMapper;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.entity.FlowableProcessBindingEntity;
import com.yangyun.llmai.flowable.service.ProcessBindingService;
import com.yangyun.llmai.flowable.service.ProcessService;
import com.yangyun.llmai.oa.dto.LeaveRequestDtos;
import com.yangyun.llmai.rbac.service.DepartmentService;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 请假流程编排（app 层）。
 *
 * <p>为什么在 app 层：{@code llmai-oa} 只负责请假单 CRUD，{@code llmai-flowable} 只负责流程引擎能力， 二者互不依赖，跨模块的编排逻辑统一放在
 * app 层。
 *
 * <p>本类不内置 BPMN 定义，复用外部已部署的 {@code leaveRequest} 流程；因此**不按固定节点 ID 找任务**，
 * 而是按「该实例当前未分配办理人的用户任务」定位待审批节点，兼容任意流程结构。
 *
 * <p>审批人来源（A1）：申请人所在部门（部门按层级取最浅且配置了负责人的那个）的负责人 {@code
 * departments.leader_id}。没取到审批人时按约定**取消本次申请**并通知申请人，不启动流程。
 *
 * <p>驳回（B3-ii）：调用流程引擎的驳回动作，由 BPMN 网关按 {@code ${approved == false}} 分支流转； 业务表状态由 {@link
 * LeaveProcessResultHandler} 在流程结束时统一回写，本类不重复写。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LeaveProcessOrchestrator {

  /** 请假流程定义 key（外部已部署，平台不内置 BPMN）。 */
  public static final String PROCESS_KEY = "leaveRequest";

  /**
   * 发起时写入的审批人变量名。
   *
   * <p>与 flowable_node_configs.assignee_variable 对应：节点配置声明「去哪个变量取办理人」，
   * 这里负责把算好的部门负责人写进同名变量。二者必须一致，故集中在此常量。
   */
  private static final String VAR_APPROVER = "approverId";

  private static final String STATUS_PENDING = "pending";
  private static final String STATUS_CANCELLED = "cancelled";
  private static final String ACTION_APPROVE = "approve";
  private static final String ACTION_REJECT = "reject";

  private final LeaveRequestMapper leaveRequestMapper;
  private final DepartmentService departmentService;
  private final ProcessService processService;
  private final LeaveNotifier leaveNotifier;
  private final ProcessBindingService bindingService;

  /**
   * 为请假单发起审批流程。
   *
   * <p>审批人写入流程变量 {@value #VAR_APPROVER}，由 flowable 模块的 {@code ProcessEventListener} 在任务创建时按节点配置的
   * assignee_variable 指派——启动时流程还停在申请节点，此时并无审批任务可指派。
   *
   * @param leaveRequestId 请假单 ID
   * @param applicantId 申请人用户 ID（用于校验归属与查部门负责人）
   * @return 发起结果（无审批人时 processInstanceId 为 null、status=cancelled）
   */
  @Transactional
  public LeaveRequestDtos.StartProcessResponse startProcess(Long leaveRequestId, Long applicantId) {
    LeaveRequestEntity entity = requireLeaveRequest(leaveRequestId);
    if (applicantId == null || !applicantId.equals(entity.getApplicantId())) {
      throw BusinessException.badRequest("只能由申请人本人发起审批");
    }
    if (!STATUS_PENDING.equals(entity.getStatus())) {
      throw BusinessException.badRequest("只有待审批的请假申请才能发起流程，当前状态：" + entity.getStatus());
    }
    String existing = entity.getProcessInstanceId();
    if (existing != null && !existing.isBlank()) {
      throw BusinessException.badRequest("该请假申请已发起过流程，实例：" + existing);
    }

    Long approverId = departmentService.findLeaderOfUser(applicantId);
    if (approverId == null) {
      // 约定：没有审批人时直接取消申请并通知申请人，不启动流程
      String reason = cancelWithoutApprover(entity);
      return startResponse(entity, null, reason);
    }

    FlowableDtos.StartProcessRequest req = new FlowableDtos.StartProcessRequest();
    req.setProcessKey(PROCESS_KEY);
    req.setBusinessKey(String.valueOf(leaveRequestId));
    req.setVariables(startVariables(leaveRequestId, applicantId, approverId));
    FlowableDtos.ProcessInstanceResponse instance = processService.startProcess(req);

    entity.setProcessInstanceId(instance.getId());
    entity.setUpdatedAt(new Date());
    leaveRequestMapper.updateById(entity);

    log.info(
        "[请假流程] 已发起: leaveRequestId={} instanceId={} approverId={}",
        leaveRequestId,
        instance.getId(),
        approverId);
    return startResponse(entity, instance.getId(), "流程已发起，审批人：" + approverId);
  }

  /**
   * 发起流程时写入的变量。
   *
   * <p>审批人变量用于动态指派；单据ID变量名由流程绑定配置的 {@code business_id_variable} 决定， 流程结束回写时按同名变量取单据——配置为空表示用
   * businessKey，无需额外变量。
   */
  private Map<String, Object> startVariables(
      Long leaveRequestId, Long applicantId, Long approverId) {
    Map<String, Object> variables = new HashMap<>();
    variables.put("applicantId", applicantId);
    variables.put(VAR_APPROVER, approverId);
    FlowableProcessBindingEntity binding = bindingService.findEnabled(PROCESS_KEY);
    String businessIdVariable = binding == null ? null : binding.getBusinessIdVariable();
    if (businessIdVariable != null && !businessIdVariable.isBlank()) {
      variables.put(businessIdVariable.trim(), leaveRequestId);
    }
    return variables;
  }

  /**
   * 审批请假流程（通过 / 驳回）。
   *
   * <p>业务表状态由流程结束监听器回写，这里只驱动流程。
   *
   * @param leaveRequestId 请假单 ID
   * @param action approve / reject
   * @param comment 审批意见
   * @param operatorId 操作人用户 ID
   */
  @Transactional
  public FlowableDtos.ApprovalResponse approve(
      Long leaveRequestId, String action, String comment, Long operatorId) {
    LeaveRequestEntity entity = requireLeaveRequest(leaveRequestId);
    String instanceId = entity.getProcessInstanceId();
    if (instanceId == null || instanceId.isBlank()) {
      throw BusinessException.badRequest("该请假申请尚未发起流程，无法审批");
    }
    String taskId = currentTaskId(instanceId);
    if (taskId == null) {
      throw BusinessException.badRequest("该请假申请当前没有待处理任务，可能已结束或已审批");
    }
    FlowableDtos.ApprovalRequest req = new FlowableDtos.ApprovalRequest();
    req.setAction(action);
    if (comment != null && !comment.isBlank()) {
      // 审批意见由 ProcessService 写入引擎评论表（ACT_HI_COMMENT），不需要额外流程变量
      req.setComment(comment.trim());
    }
    FlowableDtos.ApprovalResponse response = processService.approve(taskId, req);
    log.info(
        "[请假流程] 审批完成: leaveRequestId={} instanceId={} action={} operator={}",
        leaveRequestId,
        instanceId,
        action,
        operatorId);
    return response;
  }

  /**
   * 查询请假单的流程进度。
   *
   * @param leaveRequestId 请假单 ID
   * @return 流程状态；未发起流程时 processFinished=true 且 processInstanceId 为 null
   */
  public LeaveRequestDtos.ProcessStatusResponse processStatus(Long leaveRequestId) {
    LeaveRequestEntity entity = requireLeaveRequest(leaveRequestId);
    LeaveRequestDtos.ProcessStatusResponse resp = new LeaveRequestDtos.ProcessStatusResponse();
    resp.setLeaveRequestId(entity.getId());
    resp.setStatus(entity.getStatus());
    String instanceId = entity.getProcessInstanceId();
    if (instanceId == null || instanceId.isBlank()) {
      resp.setProcessFinished(true);
      resp.setActiveActivityIds(List.of());
      resp.setActiveActivityNames(List.of());
      return resp;
    }
    FlowableDtos.ProcessInstanceResponse instance = processService.getInstance(instanceId);
    resp.setProcessInstanceId(instanceId);
    resp.setProcessFinished(instance.isFinished());
    resp.setActiveActivityIds(
        instance.getActivityIds() == null ? List.of() : instance.getActivityIds());
    resp.setActiveActivityNames(
        instance.getActivityNames() == null ? List.of() : instance.getActivityNames());
    return resp;
  }

  /** 组装发起流程结果。 */
  private LeaveRequestDtos.StartProcessResponse startResponse(
      LeaveRequestEntity entity, String instanceId, String message) {
    LeaveRequestDtos.StartProcessResponse resp = new LeaveRequestDtos.StartProcessResponse();
    resp.setLeaveRequestId(entity.getId());
    resp.setProcessInstanceId(instanceId);
    resp.setStatus(entity.getStatus());
    resp.setMessage(message);
    return resp;
  }

  /**
   * 无审批人：取消本次申请并通知申请人。
   *
   * <p>不启动流程，直接落库为 cancelled 并写原因，前端在详情页可见。
   */
  private String cancelWithoutApprover(LeaveRequestEntity entity) {
    String reason = "未找到您的部门负责人（未分配部门或部门未设置负责人），本次请假申请已自动取消，请联系管理员配置后再提交";
    entity.setStatus(STATUS_CANCELLED);
    entity.setApprovalComment(reason);
    entity.setUpdatedAt(new Date());
    leaveRequestMapper.updateById(entity);
    log.info("[请假流程] 无审批人，申请已自动取消: leaveRequestId={}", entity.getId());
    safeNotify(
        LeaveNotification.builder()
            .receiverId(entity.getApplicantId())
            .leaveRequestId(entity.getId())
            .scene(LeaveNotification.Scene.NO_APPROVER_CANCELLED)
            .title("请假申请已自动取消")
            .content(reason)
            .build());
    return reason;
  }

  /** 实例当前的待处理任务 ID；没有则返回 null。 */
  private String currentTaskId(String instanceId) {
    List<FlowableDtos.TaskResponse> tasks =
        processService.listTasks(null, null, null, instanceId, null);
    return tasks.isEmpty() ? null : tasks.get(0).getId();
  }

  /** 通知失败不能影响主流程。 */
  private void safeNotify(LeaveNotification notification) {
    try {
      leaveNotifier.notifyApplicant(notification);
    } catch (Exception e) {
      log.error("[请假流程] 通知申请人失败: leaveRequestId={}", notification.getLeaveRequestId(), e);
    }
  }

  private LeaveRequestEntity requireLeaveRequest(Long id) {
    LeaveRequestEntity entity = leaveRequestMapper.selectById(id);
    if (entity == null) {
      throw BusinessException.notFound("请假申请不存在: " + id);
    }
    return entity;
  }
}
