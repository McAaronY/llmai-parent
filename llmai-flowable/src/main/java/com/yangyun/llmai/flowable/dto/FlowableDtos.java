package com.yangyun.llmai.flowable.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Date;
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

  /** 部署结果。 */
  @Data
  public static class DeployResponse {
    private String id;

    private String name;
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
    private Date updatedAt;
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
}
