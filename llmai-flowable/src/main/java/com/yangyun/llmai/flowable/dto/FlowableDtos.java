package com.yangyun.llmai.flowable.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Date;
import java.util.List;
import java.util.Map;
import lombok.Data;

/**
 * 工作流模块数据传输对象。
 *
 * <p>约定：流程定义标识统一使用 {@code processDefinitionKey:activityId} 形式定位节点。
 */
public class FlowableDtos {

  /** 任务操作（审批动作）合法值：approve/reject。 */
  private static final String ACTION_PATTERN = "approve|reject";

  /** 会签类型合法值：none 非会签 / parallel 并行会签 / sequential 串行会签。 */
  public static final String MULTI_INSTANCE_TYPE_PATTERN = "none|parallel|sequential";

  /** 会签类型：非会签。 */
  public static final String MI_TYPE_NONE = "none";

  /** 会签类型：串行会签。 */
  public static final String MI_TYPE_SEQUENTIAL = "sequential";

  /** 会签完成条件合法值：all 全部通过 / ratio 按比例。 */
  public static final String COMPLETION_PATTERN = "all|ratio";

  /** 会签完成条件：全部通过。 */
  public static final String COMPLETION_ALL = "all";

  /** 会签完成条件：按比例通过。 */
  public static final String COMPLETION_RATIO = "ratio";

  /** 流程变量名合法值：字母或下划线开头，后续字母数字下划线。 */
  public static final String VARIABLE_NAME_PATTERN = "^[A-Za-z_][A-Za-z0-9_]*$";

  /** 业务类型编码合法值：小写字母开头，后续小写字母数字下划线。 */
  public static final String BUSINESS_TYPE_PATTERN = "^[a-z][a-z0-9_]*$";

  // ============================================================
  //  部署与查询
  // ============================================================

  /** 部署请求（JSON 方式，来自流程编辑器）。 processKey/processName 可选，缺省时取 XML 内第一个流程定义。 */
  @Data
  public static class DeployRequest {
    @NotBlank(message = "BPMN XML 不能为空")
    @Size(max = 1_000_000, message = "BPMN XML 过长（上限 1MB）")
    private String xml;

    private String processKey;

    private String processName;
  }

  /**
   * 部署结果。
   *
   * <p>name 为部署名称（前端传入的 processName），与流程定义列表里的 name（BPMN 中 <process name>） 已在部署时保持一致。
   */
  @Data
  public static class DeployResponse {
    private String id;

    private String name;
  }

  /** 删除流程定义版本的结果。 */
  @Data
  public static class DeleteDefinitionResponse {
    private String definitionId;
    private String deploymentId;
    private String processKey;

    /** 是否已删除（成功恒 true，失败抛异常不返回）。 */
    private Boolean deleted;
  }

  /** 删除部署的结果。 */
  @Data
  public static class DeleteDeploymentResponse {
    private String deploymentId;
    private String name;

    /** 本次连带删除的流程定义版本数。 */
    private Integer deletedDefinitionCount;

    /** 是否已删除（成功恒 true，失败抛异常不返回）。 */
    private Boolean deleted;
  }

  /** 流程定义（列表项）。 */
  @Data
  public static class ProcessDefinitionResponse {
    private String id;
    private String key;
    private String name;
    private String version;
    private String deploymentId;
    private Date createTime;
  }

  /** 流程图（BPMN XML，前端 bpmn-js 渲染；当前节点用高亮 XML 的 highlight 字段不在此返回，实例模式由前端按 activeActivityIds 着色）。 */
  @Data
  public static class DiagramResponse {
    private String xml;

    /** 实例模式：当前活动节点 ID 列表（前端高亮用）。 */
    private java.util.List<String> activeActivityIds;
  }

  /** 流程实例状态。 */
  @Data
  public static class ProcessInstanceResponse {
    private String id;
    private String processDefinitionId;
    private String businessKey;
    private java.util.List<String> activityIds;

    /** 当前活动节点名称列表。 */
    private java.util.List<String> activityNames;

    private boolean finished;
  }

  /**
   * 任务列表项。 不能用 Flowable 的 Task 实体直接返回：其 candidates/identityLinks 等懒加载属性 在命令上下文外被 Jackson 序列化时会
   * NPE（CommandContext 已关闭）。
   */
  @Data
  public static class TaskResponse {
    private String id;
    private String name;
    private String description;
    private String assignee;
    private Date createTime;
    private String processInstanceId;
    private String processDefinitionId;
  }

  /** 任务详情（含节点配置与流程变量）。 */
  @Data
  public static class TaskDetailResponse {
    private String id;
    private String name;
    private String description;
    private String assignee;
    private String processInstanceId;
    private String processDefinitionId;
    private String processDefinitionKey;
    private String taskDefinitionKey;
    private Date createTime;

    /** 节点配置（角色/用户/事件开关/退回目标）；未配置时 null。 */
    private NodeConfigResponse nodeConfig;

    /** 流程实例变量（节点内容）。 */
    private Map<String, Object> variables;
  }

  /** 启动流程请求：variables 为初始流程变量（节点内容的数据来源，可选）。 */
  @Data
  public static class StartProcessRequest {
    @NotBlank(message = "流程Key不能为空")
    private String processKey;

    /** 业务主键（可选，用于与业务单据关联）。 */
    private String businessKey;

    /** 初始流程变量（可选）。 */
    private Map<String, Object> variables;
  }

  // ============================================================
  //  节点配置
  // ============================================================

  /** 节点配置保存请求。 */
  @Data
  public static class NodeConfigRequest {
    /** 角色编码，逗号分隔（对应 RBAC 角色编码）。 */
    @Size(max = 500, message = "角色列表过长")
    private String roles;

    /** 用户标识，逗号分隔（与角色任一匹配即可处理）。 */
    @Size(max = 500, message = "用户列表过长")
    private String users;

    /** 审批人范围-部门 ID，逗号分隔（该部门内所有人可审）。 */
    @Size(max = 500, message = "审批人部门列表过长")
    private String candidateDepartments;

    /** 审批人范围-角色编码，逗号分隔（该角色所有人可审）。 */
    @Size(max = 500, message = "审批人角色列表过长")
    private String candidateRoles;

    /** 审批人范围-用户 ID，逗号分隔（仅指定用户可审）。 */
    @Size(max = 500, message = "审批人用户列表过长")
    private String candidateUsers;

    /** 会签人范围-部门 ID，逗号分隔。 */
    @Size(max = 500, message = "会签人部门列表过长")
    private String countersignDepartments;

    /** 会签人范围-角色编码，逗号分隔。 */
    @Size(max = 500, message = "会签人角色列表过长")
    private String countersignRoles;

    /** 会签人范围-用户 ID，逗号分隔。 */
    @Size(max = 500, message = "会签人用户列表过长")
    private String countersignUsers;

    /** 是否记录节点开始事件：1 是 0 否。 */
    @Min(value = 0, message = "eventStart 只能为 0 或 1")
    @Max(value = 1, message = "eventStart 只能为 0 或 1")
    private Integer eventStart;

    /** 是否记录节点结果事件：1 是 0 否。 */
    @Min(value = 0, message = "eventResult 只能为 0 或 1")
    @Max(value = 1, message = "eventResult 只能为 0 或 1")
    private Integer eventResult;

    /** 审批退回时跳转的目标节点 activityId（可选）。 */
    @Size(max = 255, message = "退回目标节点过长")
    private String rejectTarget;

    /** 会签类型：none 非会签 / parallel 并行会签 / sequential 串行会签。 */
    @Pattern(regexp = MULTI_INSTANCE_TYPE_PATTERN, message = "会签类型不合法，仅支持 none/parallel/sequential")
    private String multiInstanceType;

    /** 会签人用户 ID，逗号分隔；会签类型不为 none 时必填。 */
    @Size(max = 2000, message = "会签人列表过长")
    private String multiInstanceAssignees;

    /** 会签完成条件：all 全部通过 / ratio 按比例通过。 */
    @Pattern(regexp = COMPLETION_PATTERN, message = "会签完成条件不合法，仅支持 all/ratio")
    private String multiInstanceCompletion;

    /** 会签通过比例（%，1~100），仅 completion=ratio 必填。 */
    @Min(value = 1, message = "会签通过比例需在 1~100 之间")
    @Max(value = 100, message = "会签通过比例需在 1~100 之间")
    private Integer multiInstanceRatio;

    /** 会签人循环变量名（BPMN 多实例 elementVariable），默认 assignee。 */
    @Pattern(regexp = VARIABLE_NAME_PATTERN, message = "会签变量名只能由字母、数字、下划线组成，且不以数字开头")
    private String multiInstanceVariable;

    /** 办理人取自哪个流程变量；任务创建时无办理人则取其值作为 assignee。 */
    @Pattern(regexp = VARIABLE_NAME_PATTERN, message = "办理人变量名只能由字母、数字、下划线组成，且不以数字开头")
    @Size(max = 64, message = "办理人变量名过长")
    private String assigneeVariable;

    /** 审批结果变量名，为空默认 approved。 */
    @Pattern(regexp = VARIABLE_NAME_PATTERN, message = "结果变量名只能由字母、数字、下划线组成，且不以数字开头")
    @Size(max = 64, message = "结果变量名过长")
    private String resultVariable;

    /** 审批人变量名，为空默认 approvedBy。 */
    @Pattern(regexp = VARIABLE_NAME_PATTERN, message = "审批人变量名只能由字母、数字、下划线组成，且不以数字开头")
    @Size(max = 64, message = "审批人变量名过长")
    private String approverVariable;
  }

  /** 节点配置。 */
  @Data
  public static class NodeConfigResponse {
    private Long id;
    private String processDefinitionKey;
    private String activityId;
    private String activityName;
    private String roles;
    private String users;
    private Integer eventStart;
    private Integer eventResult;
    private String rejectTarget;
    private String multiInstanceType;
    private String multiInstanceAssignees;
    private String multiInstanceCompletion;
    private Integer multiInstanceRatio;
    private String multiInstanceVariable;
    private String assigneeVariable;
    private String resultVariable;
    private String approverVariable;
    private String candidateDepartments;
    private String candidateRoles;
    private String candidateUsers;
    private String countersignDepartments;
    private String countersignRoles;
    private String countersignUsers;
    private Date updatedAt;
  }

  // ============================================================
  //  办理人范围
  // ============================================================

  /** 候选人（审批人或会签人），来源标记表示命中哪一档范围。 */
  @Data
  public static class CandidateUser {
    private Long userId;
    private String userName;

    /** 命中来源：ROLE 角色 / DEPARTMENT 部门 / USER 直接指定。 */
    private String source;

    /** 命中来源的具体标识（角色编码 / 部门ID / 用户ID）。 */
    private String sourceKey;
  }

  /** 节点办理人范围解析结果。 */
  @Data
  public static class NodeAssigneeResponse {
    private String processDefinitionKey;
    private String activityId;

    /** 审批人候选池（任意一人可办）。为空表示未配置审批人范围。 */
    private List<CandidateUser> candidates;

    /** 会签人候选池（全部或按比例都要办）。 */
    private List<CandidateUser> countersigners;

    /** 会签完成条件：all / ratio。 */
    private String multiInstanceCompletion;

    /** 会签通过比例（%，仅 ratio 有值）。 */
    private Integer multiInstanceRatio;

    /** 是否因未配置任何人而回退到管理员兜底。 */
    private boolean fallback;
  }

  /** 办理人选项（供前端下拉使用：部门 + 角色 + 用户三合一下拉）。 */
  @Data
  public static class AssigneeOptionsResponse {
    private List<OptionItem> departments;
    private List<OptionItem> roles;
    private List<OptionItem> users;
  }

  /** 下拉选项项。 */
  @Data
  public static class OptionItem {
    private String value;
    private String label;
  }

  // ============================================================
  //  节点事件
  // ============================================================

  /** 节点事件记录。 */
  @Data
  public static class NodeEventResponse {
    private Long id;
    private String processInstanceId;
    private String processDefinitionKey;
    private String activityId;
    private String activityName;
    private String eventType;

    /** 节点内容（事件时刻流程变量 JSON 快照）。 */
    private String nodeContext;

    private Date occurredAt;
  }

  // ============================================================
  //  审批
  // ============================================================

  /** 审批操作请求。 */
  @Data
  public static class ApprovalRequest {
    /** 审批动作：approve 通过 / reject 退回。 */
    @NotBlank(message = "审批动作不能为空")
    @jakarta.validation.constraints.Pattern(
        regexp = ACTION_PATTERN,
        message = "审批动作不合法，仅支持 approve/reject")
    private String action;

    /** 审批意见（可选）。 */
    @Size(max = 2000, message = "审批意见过长")
    private String comment;

    /** 退回时跳转的目标节点 activityId（可选，缺省用节点配置的 rejectTarget）。 */
    @Size(max = 255, message = "退回目标节点过长")
    private String targetActivityId;

    /** 审批时追加/覆盖的流程变量（可选，会合并进流程实例变量）。 */
    private Map<String, Object> variables;
  }

  /** 审批结果。 */
  @Data
  public static class ApprovalResponse {
    private String taskId;
    private String action;
    private String comment;

    /** 流程是否已走到终点。 */
    private boolean processFinished;

    /** 审批后当前活动节点 ID 列表。 */
    private java.util.List<String> activeActivityIds;
  }

  /**
   * 通用键值响应（data = {"id": ...}，与 common.web.IdResponse 对齐的 flowable 内部等价物；直接复用 IdResponse
   * 即可，此占位保留扩展）。
   */
  @Data
  public static class IdValueResponse {
    private String id;
  }

  // ============================================================
  //  流程终止 / 节点跳转
  // ============================================================

  /** 终止流程请求。 */
  @Data
  public static class TerminateRequest {
    /** 终止原因（可选，写入引擎删除原因与审计日志）。 */
    @Size(max = 500, message = "终止原因过长（上限 500 字）")
    private String reason;
  }

  /** 终止流程结果。 */
  @Data
  public static class TerminateResponse {
    private String processInstanceId;
    private String reason;

    /** 终止后流程是否已结束（恒 true，失败会抛异常不返回）。 */
    private boolean finished;
  }

  /** 节点跳转请求（自由跳转，与审批驳回解耦）。 */
  @Data
  public static class MoveRequest {
    /** 源节点 activityId（可选，缺省取当前活动节点；多节点时必须指定）。 */
    @Size(max = 255, message = "源节点ID过长")
    private String sourceActivityId;

    /** 目标节点 activityId（必填）。 */
    @NotBlank(message = "目标节点不能为空")
    @Size(max = 255, message = "目标节点ID过长")
    private String targetActivityId;

    /** 跳转说明/原因（可选，记入引擎评论）。 */
    @Size(max = 2000, message = "跳转说明过长")
    private String comment;

    /** 跳转后写入的流程变量（可选）。 */
    private Map<String, Object> variables;
  }

  /** 节点跳转结果。 */
  @Data
  public static class MoveResponse {
    private String processInstanceId;
    private String sourceActivityId;
    private String targetActivityId;

    /** 跳转后流程是否已结束。 */
    private boolean processFinished;

    /** 跳转后当前活动节点 ID 列表。 */
    private List<String> activeActivityIds;
  }

  // ============================================================
  //  特设子流程（adHocSubProcess）
  // ============================================================

  /** 特设子流程可执行活动（内部节点）。 */
  @Data
  public static class AdhocActivityResponse {
    /** activityId，执行活动时传回。 */
    private String activityId;

    /** 节点名称。 */
    private String activityName;

    /** BPMN 元素类型（userTask / serviceTask 等）。 */
    private String activityType;
  }

  /** 特设子流程可执行活动列表。 */
  @Data
  public static class AdhocActivitiesResponse {
    /** 所属特设子流程的执行实例 ID（即 processInstanceId）。 */
    private String processInstanceId;

    /** 特设子流程节点 ID。 */
    private String adhocActivityId;

    /** 当前可执行的活动。 */
    private List<AdhocActivityResponse> activities;
  }

  /** 在特设子流程中执行指定活动。 */
  @Data
  public static class AdhocExecuteRequest {
    /** 要执行的内部活动 ID。 */
    @NotBlank(message = "活动 ID 不能为空")
    @Size(max = 255, message = "活动 ID 过长")
    private String activityId;
  }

  /** 特设子流程操作结果。 */
  @Data
  public static class AdhocOperationResponse {
    private String processInstanceId;
    private String adhocActivityId;

    /** 本次执行的活动 ID。 */
    private String activityId;

    /** 操作后流程是否已结束。 */
    private boolean processFinished;

    /** 操作后当前活动节点 ID 列表。 */
    private List<String> activeActivityIds;
  }

  // ============================================================
  //  接收任务（receiveTask）触发
  // ============================================================

  /**
   * 接收任务触发请求。
   *
   * <p>BPMN 的 receiveTask 是“等待型”节点：流程进入后停在原地，必须由外部显式触发才能继续。 平台用本接口完成该触发（对应引擎
   * runtimeService.trigger）。
   */
  @Data
  public static class ReceiveTriggerRequest {
    /** 触发时写入的流程变量（可选）。 */
    private Map<String, Object> variables;

    /** 触发说明（可选，仅用于审计日志）。 */
    @Size(max = 500, message = "触发说明过长（上限 500 字）")
    private String comment;
  }

  /** 接收任务触发结果。 */
  @Data
  public static class ReceiveTriggerResponse {
    private String processInstanceId;

    /** 被触发的节点 activityId 列表（同一实例可能存在多个并行 receiveTask，一次全部触发）。 */
    private List<String> triggeredActivityIds;

    /** 触发后流程是否已结束。 */
    private boolean processFinished;

    /** 触发后当前活动节点 ID 列表。 */
    private List<String> activeActivityIds;
  }

  // ============================================================
  //  知会 / 抄送
  // ============================================================

  /** 发起抄送请求。 不传 taskId 时按“流程级抄送”处理；传 taskId 时按任务抄送并校验当前用户有该任务处理权。 */
  @Data
  public static class CcRequest {
    /** 抄送接收人用户 ID（至少一个，上限 50）。 */
    @NotEmpty(message = "抄送接收人不能为空")
    @Size(max = 50, message = "单次抄送接收人不得超过 50 个")
    private List<@NotBlank(message = "抄送接收人不能为空字符串") @Size(max = 64, message = "接收人ID过长") String>
        receiverIds;

    /** 触发抄送的任务 ID（可选）。 */
    @Size(max = 64, message = "任务ID过长")
    private String taskId;

    /** 抄送内容/留言（可选）。 */
    @Size(max = 2000, message = "抄送内容过长")
    private String content;
  }

  /** 抄送记录。 */
  @Data
  public static class CcRecordResponse {
    private Long id;
    private String processInstanceId;
    private String processDefinitionKey;
    private String taskId;
    private String activityId;
    private String senderId;
    private String receiverId;
    private String content;

    /** 阅读状态：1 已读 0 未读。 */
    private Integer readStatus;

    private Date readAt;
    private Date createdAt;
  }

  /** 抄送结果。 */
  @Data
  public static class CcCreateResponse {
    private String processInstanceId;

    /** 实际新建的抄送记录列表（给本人抄送或记录已存在时跳过，故可能少于请求的接收人数）。 */
    private List<CcRecordResponse> created;

    /** 因记录已存在而跳过的接收人数（幂等重复抄送时提示用）。 */
    private Integer skipped;
  }

  /** 抄送列表查询条件（“我的抄送”默认只查当前用户）。 */
  @Data
  public static class CcQuery {
    /** 未读筛选：1 只看未读 0 只看已读，不传则全部。 */
    @Min(value = 0, message = "readStatus 只能为 0 或 1")
    @Max(value = 1, message = "readStatus 只能为 0 或 1")
    private Integer readStatus;

    /** 页码，从 1 开始。 */
    @Min(value = 1, message = "页码不得小于 1")
    private Integer page = 1;

    /** 每页条数（上限 100）。 */
    @Min(value = 1, message = "每页条数不得小于 1")
    @Max(value = 100, message = "每页条数不得超过 100")
    private Integer pageSize = 20;
  }

  // ============================================================
  //  协助 / 转办
  // ============================================================

  /** 添加协办人请求。协办人获得任务办理权，不改变原办理人。 */
  @Data
  public static class AssistRequest {
    /** 协办人用户 ID（至少一个，上限 20）。 */
    @NotEmpty(message = "协办人不能为空")
    @Size(max = 20, message = "单次添加协办人不得超过 20 个")
    private List<@NotBlank(message = "协办人不能为空字符串") @Size(max = 64, message = "协办人ID过长") String>
        userIds;
  }

  /** 协办人列表。 */
  @Data
  public static class AssistResponse {
    private String taskId;

    /** 当前任务全部协办人用户 ID（含历史添加的）。 */
    private List<String> assistUserIds;
  }

  /** 转办请求。原办理人转给新办理人，原办理人失去办理权。 */
  @Data
  public static class TransferRequest {
    /** 新办理人用户 ID。 */
    @NotBlank(message = "转办目标人不能为空")
    @Size(max = 64, message = "转办目标人ID过长")
    private String targetUserId;
  }

  /** 转办结果。 */
  @Data
  public static class TransferResponse {
    private String taskId;
    private String fromUserId;
    private String toUserId;
  }

  // ============================================================
  //  审批通过（驳回已在 ApprovalRequest）
  // ============================================================

  // ============================================================
  //  流程进度（整合查询）
  // ============================================================

  /** 流程进度：一次返回当前节点、当前待办、完整轨迹。 */
  @Data
  public static class ProcessProgressResponse {
    private String processInstanceId;
    private String processDefinitionKey;
    private String businessKey;

    /** 流程是否已结束。 */
    private boolean finished;

    /** 是否因终止/删除而结束。 */
    private boolean cancelled;

    private Date startTime;
    private Date endTime;

    /** 当前停留的节点（已结束的实例为空列表）。 */
    private List<ProgressNode> currentNodes;

    /** 当前待办任务（已结束的实例为空列表）。 */
    private List<ProgressTask> currentTasks;

    /** 完整节点轨迹，按开始时间升序。 */
    private List<ProgressTraceItem> trace;
  }

  /** 进度节点。 */
  @Data
  public static class ProgressNode {
    private String activityId;
    private String activityName;
    private String activityType;
  }

  /** 当前待办任务。 */
  @Data
  public static class ProgressTask {
    private String taskId;
    private String name;
    private String assignee;

    /** 办理人姓名；解析器未注册或无该用户时为 null。 */
    private String assigneeName;

    private Date createTime;
  }

  /** 轨迹项。 */
  @Data
  public static class ProgressTraceItem {
    private String activityId;
    private String activityName;
    private String activityType;
    private String assignee;
    private String assigneeName;

    /** 状态：completed 已完成 / active 进行中 / cancelled 已取消。 */
    private String state;

    private Date startTime;
    private Date endTime;
    private Long durationInMillis;

    /** 该节点上的审批意见（多条时以换行拼接）；无则 null。 */
    private String comment;
  }

  // ============================================================
  //  流程业务绑定（流程级配置）
  // ============================================================

  /** 保存流程业务绑定请求。 */
  @Data
  public static class ProcessBindingRequest {
    /** 业务类型编码，需与业务处理器注册键一致，如 oa_leave。 */
    @NotBlank(message = "业务类型不能为空")
    @Pattern(regexp = BUSINESS_TYPE_PATTERN, message = "业务类型只能由小写字母、数字、下划线组成")
    @Size(max = 64, message = "业务类型过长")
    private String businessType;

    /** 业务单据 ID 所在的流程变量名；为空则用流程实例 businessKey。 */
    @Pattern(regexp = VARIABLE_NAME_PATTERN, message = "单据ID变量名只能由字母、数字、下划线组成，且不以数字开头")
    @Size(max = 64, message = "单据ID变量名过长")
    private String businessIdVariable;

    /** 状态：1 启用 0 停用；不传默认 1。 */
    private Integer status;

    @Size(max = 500, message = "备注过长")
    private String remark;
  }

  /** 保存流程业务绑定请求（含流程 key 与绑定内容）。 */
  @Data
  public static class SaveProcessBindingRequest {
    /** 流程定义 key。 */
    @NotBlank(message = "流程定义Key不能为空")
    @Size(max = 255, message = "流程定义Key过长")
    private String processDefinitionKey;

    /** 绑定内容。 */
    @jakarta.validation.Valid
    @jakarta.validation.constraints.NotNull(message = "绑定内容不能为空")
    private ProcessBindingRequest request;
  }

  /** 流程业务绑定。 */
  @Data
  public static class ProcessBindingResponse {
    private Long id;
    private String processDefinitionKey;
    private String businessType;
    private String businessIdVariable;
    private Integer status;
    private String remark;
    private Date createdAt;
    private Date updatedAt;
  }

  /** 审批历史流（审批意见 + 抄送）时间线。 */
  @Data
  public static class TimelineItem {
    /** 类型：approval 审批意见 / cc 抄送 / event 节点事件。 */
    private String type;

    private String taskId;
    private String activityId;
    private String userId;
    private String content;
    private Date occurredAt;
  }
}
