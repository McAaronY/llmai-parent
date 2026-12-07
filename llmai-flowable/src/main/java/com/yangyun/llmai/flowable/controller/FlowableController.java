package com.yangyun.llmai.flowable.controller;

import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.common.web.PageResult;
import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.service.AssigneeOptionProvider;
import com.yangyun.llmai.flowable.service.BpmnMultiInstanceInjector;
import com.yangyun.llmai.flowable.service.CcService;
import com.yangyun.llmai.flowable.service.FlowableService;
import com.yangyun.llmai.flowable.service.NodeAssigneeService;
import com.yangyun.llmai.flowable.service.NodeConfigService;
import com.yangyun.llmai.flowable.service.ProcessBindingService;
import com.yangyun.llmai.flowable.service.ProcessProgressService;
import com.yangyun.llmai.flowable.service.ProcessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.flowable.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 工作流接口（Flowable）。
 *
 * <p>响应统一三段式 {@code code/message/data}，HTTP 状态恒 200，业务错误由 {@code code} 表达。 开关 {@code
 * llmai.flowable.enabled}（默认 false）关闭时本 Controller 不注册。
 *
 * <h3>节点配置 / 事件 / 审批</h3>
 *
 * <ul>
 *   <li>节点配置以 {@code processDefinitionKey:activityId} 定位，存数据库，改配置无需重新部署；
 *   <li>节点开始/结果事件由引擎监听器落库，节点内容为事件时刻流程变量快照；
 *   <li>审批 approve/reject：reject 支持显式目标节点或节点配置 rejectTarget（引擎跳转）， 无目标时走 BPMN 条件分支 {@code
 *       ${approved == false}}。
 * </ul>
 */
@RestController
@RequestMapping("/api/flowable")
@ConditionalOnProperty(prefix = "llmai.flowable", name = "enabled", havingValue = "true")
@Tag(name = "工作流管理", description = "Flowable 流程部署、执行、节点配置、事件与审批")
public class FlowableController {

  @Autowired private FlowableService flowableService;

  @Autowired private ProcessService processService;

  @Autowired private NodeConfigService nodeConfigService;

  @Autowired private CcService ccService;

  @Autowired private BpmnMultiInstanceInjector multiInstanceInjector;

  @Autowired private ProcessBindingService processBindingService;

  @Autowired private ProcessProgressService processProgressService;

  @Autowired private NodeAssigneeService nodeAssigneeService;

  @Autowired(required = false)
  private AssigneeOptionProvider assigneeOptionProvider;

  /** 部署流程（JSON：xml + 可选 processKey/processName，来自流程编辑器）。 */
  @PostMapping("/deploy")
  @Operation(summary = "部署流程（BPMN XML）")
  public Result<FlowableDtos.DeployResponse> deploy(
      @Valid @RequestBody FlowableDtos.DeployRequest req) {
    return Resp.ok(processService.deploy(req));
  }

  /** 部署流程（multipart 文件，来自部署对话框的文件上传方式）。 */
  @PostMapping(value = "/deploy", consumes = "multipart/form-data")
  @Operation(summary = "部署流程（BPMN 文件）")
  public Result<FlowableDtos.DeployResponse> deployFile(
      @RequestParam("file") MultipartFile file,
      @RequestParam(value = "processKey", required = false) String processKey,
      @RequestParam(value = "processName", required = false) String processName) {
    return Resp.ok(processService.deploy(file, processKey, processName));
  }

  // ============================================================
  //  流程定义 / 流程图
  // ============================================================

  /** 流程定义列表（每个 key 取最新版本）。 */
  @GetMapping("/process-definitions")
  @Operation(summary = "流程定义列表")
  public Result<List<FlowableDtos.ProcessDefinitionResponse>> listProcessDefinitions() {
    return Resp.ok(processService.listProcessDefinitions());
  }

  /** 流程定义流程图（BPMN XML，前端 bpmn-js 渲染）。 */
  @GetMapping("/process-definitions/{definitionId}/diagram")
  @Operation(summary = "流程定义流程图")
  public Result<FlowableDtos.DiagramResponse> definitionDiagram(@PathVariable String definitionId) {
    return Resp.ok(processService.getDefinitionDiagram(definitionId));
  }

  /** 删除单个流程定义版本（存在在跑实例时拒绝）。 */
  @DeleteMapping("/process-definitions/{definitionId}")
  @Operation(summary = "删除流程定义版本")
  public Result<FlowableDtos.DeleteDefinitionResponse> deleteDefinition(
      @PathVariable String definitionId) {
    return Resp.ok(processService.deleteProcessDefinition(definitionId));
  }

  /** 删除整个部署（含该部署下所有流程定义版本）。 */
  @DeleteMapping("/deployments/{deploymentId}")
  @Operation(summary = "删除部署")
  public Result<FlowableDtos.DeleteDeploymentResponse> deleteDeployment(
      @PathVariable String deploymentId) {
    return Resp.ok(processService.deleteDeployment(deploymentId));
  }

  /** 流程实例流程图（BPMN XML + 当前活动节点高亮）。 */
  @GetMapping("/process-instances/{instanceId}/diagram")
  @Operation(summary = "流程实例流程图")
  public Result<FlowableDtos.DiagramResponse> instanceDiagram(@PathVariable String instanceId) {
    return Resp.ok(processService.getInstanceDiagram(instanceId));
  }

  // ============================================================
  //  流程实例
  // ============================================================

  /** 启动流程实例（可带初始变量与业务主键）。 */
  @PostMapping("/start")
  @Operation(summary = "启动流程实例")
  public Result<FlowableDtos.ProcessInstanceResponse> startProcess(
      @Valid @RequestBody FlowableDtos.StartProcessRequest req) {
    return Resp.ok(processService.startProcess(req));
  }

  /** 启动流程实例（兼容旧接口，无变量）。 */
  @PostMapping("/start/{processKey}")
  @Operation(summary = "启动流程实例（按 key）")
  public Result<ProcessInstance> startProcessByKey(@PathVariable String processKey) {
    return Resp.ok(flowableService.startProcess(processKey));
  }

  /** 流程实例分页列表（含已结束实例，供「流程实例」页展示）。 */
  @GetMapping("/process-instances")
  @Operation(summary = "流程实例列表（含已结束）")
  public Result<FlowableDtos.ProcessInstanceListResponse> listProcessInstances(
      @RequestParam(value = "processDefinitionKey", required = false) String processDefinitionKey,
      @RequestParam(value = "businessKey", required = false) String businessKey,
      @RequestParam(value = "page", defaultValue = "1") int page,
      @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
    return Resp.ok(
        processService.listProcessInstances(processDefinitionKey, businessKey, page, pageSize));
  }

  /** 流程实例状态。 */
  @GetMapping("/process-instances/{instanceId}")
  @Operation(summary = "流程实例状态")
  public Result<FlowableDtos.ProcessInstanceResponse> getInstance(@PathVariable String instanceId) {
    return Resp.ok(processService.getInstance(instanceId));
  }

  /** 终止流程实例（发起人或管理员）。 */
  @PostMapping("/process-instances/{instanceId}/terminate")
  @Operation(summary = "终止流程实例")
  public Result<FlowableDtos.TerminateResponse> terminate(
      @PathVariable String instanceId, @Valid @RequestBody FlowableDtos.TerminateRequest req) {
    return Resp.ok(processService.terminate(instanceId, req));
  }

  /** 节点自由跳转（发起人或管理员）。 */
  @PostMapping("/process-instances/{instanceId}/move")
  @Operation(summary = "流程节点跳转")
  public Result<FlowableDtos.MoveResponse> move(
      @PathVariable String instanceId, @Valid @RequestBody FlowableDtos.MoveRequest req) {
    return Resp.ok(processService.move(instanceId, req));
  }

  /**
   * 触发接收任务（receiveTask，发起人或管理员）。
   *
   * <p>receiveTask 是 BPMN 的等待型节点，流程进入后原地暂停，靠本接口推进。
   */
  @PostMapping("/process-instances/{instanceId}/receive")
  @Operation(summary = "触发接收任务（receiveTask）")
  public Result<FlowableDtos.ReceiveTriggerResponse> receive(
      @PathVariable String instanceId,
      @RequestBody(required = false) FlowableDtos.ReceiveTriggerRequest req) {
    return Resp.ok(processService.triggerReceiveTask(instanceId, req));
  }

  /** 查询特设子流程的可执行活动（发起人或管理员）。 */
  @GetMapping("/process-instances/{instanceId}/adhoc/activities")
  @Operation(summary = "特设子流程可执行活动")
  public Result<FlowableDtos.AdhocActivitiesResponse> adhocActivities(
      @PathVariable String instanceId) {
    return Resp.ok(processService.listAdhocActivities(instanceId));
  }

  /** 在特设子流程中执行指定活动（发起人或管理员）。 */
  @PostMapping("/process-instances/{instanceId}/adhoc/execute")
  @Operation(summary = "执行特设子流程内活动")
  public Result<FlowableDtos.AdhocOperationResponse> adhocExecute(
      @PathVariable String instanceId, @Valid @RequestBody FlowableDtos.AdhocExecuteRequest req) {
    return Resp.ok(processService.executeAdhocActivity(instanceId, req));
  }

  /** 完成特设子流程（发起人或管理员）。 */
  @PostMapping("/process-instances/{instanceId}/adhoc/complete")
  @Operation(summary = "完成特设子流程")
  public Result<FlowableDtos.AdhocOperationResponse> adhocComplete(
      @PathVariable String instanceId) {
    return Resp.ok(processService.completeAdhocSubProcess(instanceId));
  }

  // ============================================================
  //  知会 / 抄送
  // ============================================================

  /** 发起抄送（不传 taskId 为流程级抄送；传 taskId 为任务级抄送）。 */
  @PostMapping("/process-instances/{instanceId}/cc")
  @Operation(summary = "发起知会/抄送")
  public Result<FlowableDtos.CcCreateResponse> createCc(
      @PathVariable String instanceId, @Valid @RequestBody FlowableDtos.CcRequest req) {
    return Resp.ok(ccService.create(instanceId, req));
  }

  /** 某流程实例的全部抄送记录。 */
  @GetMapping("/process-instances/{instanceId}/cc-records")
  @Operation(summary = "流程实例抄送记录")
  public Result<List<FlowableDtos.CcRecordResponse>> listCcByInstance(
      @PathVariable String instanceId) {
    return Resp.ok(ccService.listByInstance(instanceId));
  }

  /** 我的抄送列表（分页，可按已读状态过滤）。 */
  @GetMapping("/cc-records")
  @Operation(summary = "我的抄送列表")
  public Result<PageResult<FlowableDtos.CcRecordResponse>> pageMyCc(
      @Valid FlowableDtos.CcQuery query) {
    return Resp.ok(ccService.pageMine(query));
  }

  /** 标记抄送已读（仅接收人本人）。 */
  @PostMapping("/cc-records/{id}/read")
  @Operation(summary = "标记抄送已读")
  public Result<FlowableDtos.CcRecordResponse> markCcRead(@PathVariable Long id) {
    return Resp.ok(ccService.markRead(id));
  }

  // ============================================================
  //  任务
  // ============================================================

  /**
   * 任务列表（多条件过滤，支持办理人、候选用户、候选组、流程实例、流程定义）。
   *
   * <p>多个条件同时传入时按 AND 过滤。
   */
  @GetMapping("/tasks")
  @Operation(summary = "任务列表（多条件过滤）")
  public Result<List<FlowableDtos.TaskResponse>> getTasks(
      @RequestParam(value = "assignee", required = false) String assignee,
      @RequestParam(value = "candidateUser", required = false) String candidateUser,
      @RequestParam(value = "candidateGroup", required = false) String candidateGroup,
      @RequestParam(value = "processInstanceId", required = false) String processInstanceId,
      @RequestParam(value = "processDefinitionKey", required = false) String processDefinitionKey) {
    return Resp.ok(
        processService.listTasks(
            assignee, candidateUser, candidateGroup, processInstanceId, processDefinitionKey));
  }

  /** 任务详情（含节点配置与流程变量）。 */
  @GetMapping("/tasks/{taskId}")
  @Operation(summary = "任务详情")
  public Result<FlowableDtos.TaskDetailResponse> taskDetail(@PathVariable String taskId) {
    return Resp.ok(processService.getTaskDetail(taskId));
  }

  /** 兼容旧接口：完成任务（不带审批语义）。 */
  @PostMapping("/complete/{taskId}")
  @Operation(summary = "完成任务")
  public Result<Void> completeTask(@PathVariable String taskId) {
    processService.completeTask(taskId);
    return Resp.okMsg("任务已完成");
  }

  /** 审批：approve 通过 / reject 退回。 */
  @PostMapping("/tasks/{taskId}/approval")
  @Operation(summary = "审批（通过/退回）")
  public Result<FlowableDtos.ApprovalResponse> approve(
      @PathVariable String taskId, @Valid @RequestBody FlowableDtos.ApprovalRequest req) {
    return Resp.ok(processService.approve(taskId, req));
  }

  /** 添加协办人（协办人获得办理权，原办理人保留）。 */
  @PostMapping("/tasks/{taskId}/assist")
  @Operation(summary = "添加协办人")
  public Result<FlowableDtos.AssistResponse> addAssist(
      @PathVariable String taskId, @Valid @RequestBody FlowableDtos.AssistRequest req) {
    return Resp.ok(processService.addAssistUsers(taskId, req));
  }

  /** 任务转办（原办理人失去办理权）。 */
  @PostMapping("/tasks/{taskId}/transfer")
  @Operation(summary = "任务转办")
  public Result<FlowableDtos.TransferResponse> transfer(
      @PathVariable String taskId, @Valid @RequestBody FlowableDtos.TransferRequest req) {
    return Resp.ok(processService.transfer(taskId, req));
  }

  // ============================================================
  //  节点配置
  // ============================================================

  /** 办理人选项：部门 + 角色 + 用户三合一下拉数据，供流程设计器多选办理人。 */
  @GetMapping("/assignee-options")
  @Operation(summary = "办理人选项（部门/角色/用户）")
  public Result<FlowableDtos.AssigneeOptionsResponse> assigneeOptions() {
    if (assigneeOptionProvider == null) {
      FlowableDtos.AssigneeOptionsResponse empty = new FlowableDtos.AssigneeOptionsResponse();
      empty.setDepartments(List.of());
      empty.setRoles(List.of());
      empty.setUsers(List.of());
      return Resp.ok(empty);
    }
    return Resp.ok(assigneeOptionProvider.options());
  }

  /** 解析节点办理人范围：把部门/角色展开成具体人员，任意一人可办。 */
  @GetMapping("/node-configs/{nodeKey:.+}/assignees")
  @Operation(summary = "解析节点办理人范围")
  public Result<FlowableDtos.NodeAssigneeResponse> nodeAssignees(@PathVariable String nodeKey) {
    String[] parts = splitNodeKey(nodeKey);
    return Resp.ok(nodeAssigneeService.resolveAssignees(parts[0], parts[1]));
  }

  /** 保存节点配置（角色/用户/事件开关/退回目标）。 */
  @PostMapping("/node-configs/{nodeKey:.+}")
  @Operation(summary = "保存节点配置")
  public Result<FlowableDtos.NodeConfigResponse> saveNodeConfig(
      @PathVariable String nodeKey, @Valid @RequestBody FlowableDtos.NodeConfigRequest req) {
    String[] parts = splitNodeKey(nodeKey);
    return Resp.ok(nodeConfigService.saveConfig(parts[0], parts[1], req));
  }

  /** 查询节点配置。 */
  @GetMapping("/node-configs/{nodeKey:.+}")
  @Operation(summary = "查询节点配置")
  public Result<FlowableDtos.NodeConfigResponse> getNodeConfig(@PathVariable String nodeKey) {
    String[] parts = splitNodeKey(nodeKey);
    return Resp.ok(nodeConfigService.getConfig(parts[0], parts[1]));
  }

  /** 删除节点配置。 */
  @DeleteMapping("/node-configs/{nodeKey:.+}")
  @Operation(summary = "删除节点配置")
  public Result<Void> deleteNodeConfig(@PathVariable String nodeKey) {
    String[] parts = splitNodeKey(nodeKey);
    nodeConfigService.deleteConfig(parts[0], parts[1]);
    return Resp.okMsg("ok");
  }

  /** 某流程定义下全部节点配置。 */
  @GetMapping("/node-configs")
  @Operation(summary = "流程节点配置列表")
  public Result<List<FlowableDtos.NodeConfigResponse>> listNodeConfigs(
      @RequestParam String processDefinitionKey) {
    return Resp.ok(nodeConfigService.listConfigs(processDefinitionKey));
  }

  // ============================================================
  //  节点事件
  // ============================================================

  /** 流程实例的节点事件列表（含节点内容快照）。 */
  @GetMapping("/process-instances/{instanceId}/node-events")
  @Operation(summary = "流程实例节点事件")
  public Result<List<FlowableDtos.NodeEventResponse>> listNodeEvents(
      @PathVariable String instanceId) {
    return Resp.ok(processService.listNodeEvents(instanceId));
  }

  /** 单条节点事件。 */
  @GetMapping("/node-events/{id}")
  @Operation(summary = "节点事件详情")
  public Result<FlowableDtos.NodeEventResponse> getNodeEvent(@PathVariable Long id) {
    return Resp.ok(processService.getNodeEvent(id));
  }

  /** 流程进度（整合：当前节点 + 当前待办 + 完整轨迹）。运行中与已结束的实例都支持。 */
  @GetMapping("/process-instances/{instanceId}/progress")
  @Operation(summary = "流程进度（整合查询）")
  public Result<FlowableDtos.ProcessProgressResponse> progress(@PathVariable String instanceId) {
    return Resp.ok(processProgressService.progress(instanceId));
  }

  // ============================================================
  //  流程业务绑定（流程级配置）
  // ============================================================

  /** 保存流程业务绑定（同一流程 key 只允许一条）。 */
  @PostMapping("/process-bindings")
  @Operation(summary = "保存流程业务绑定")
  public Result<FlowableDtos.ProcessBindingResponse> saveProcessBinding(
      @Valid @RequestBody FlowableDtos.SaveProcessBindingRequest req) {
    return Resp.ok(processBindingService.save(req.getProcessDefinitionKey(), req.getRequest()));
  }

  /** 某流程的业务绑定；未绑定返回 data=null。 */
  @GetMapping("/process-bindings/{processDefinitionKey}")
  @Operation(summary = "查询流程业务绑定")
  public Result<FlowableDtos.ProcessBindingResponse> getProcessBinding(
      @PathVariable String processDefinitionKey) {
    return Resp.ok(processBindingService.get(processDefinitionKey));
  }

  /** 全部流程业务绑定。 */
  @GetMapping("/process-bindings")
  @Operation(summary = "流程业务绑定列表")
  public Result<List<FlowableDtos.ProcessBindingResponse>> listProcessBindings() {
    return Resp.ok(processBindingService.list());
  }

  /** 删除流程业务绑定。 */
  @DeleteMapping("/process-bindings/{processDefinitionKey}")
  @Operation(summary = "删除流程业务绑定")
  public Result<Void> deleteProcessBinding(@PathVariable String processDefinitionKey) {
    if (!processBindingService.delete(processDefinitionKey)) {
      throw new BusinessException(404, "流程绑定不存在: " + processDefinitionKey);
    }
    return Resp.okMsg("ok");
  }

  /** 启用 / 停用流程业务绑定。 */
  @PutMapping("/process-bindings/{processDefinitionKey}/status")
  @Operation(summary = "更新流程业务绑定状态")
  public Result<FlowableDtos.ProcessBindingResponse> updateProcessBindingStatus(
      @PathVariable String processDefinitionKey, @RequestParam int status) {
    return Resp.ok(processBindingService.updateStatus(processDefinitionKey, status));
  }

  // ============================================================
  //  内部
  // ============================================================

  /** 解析 nodeKey = processDefinitionKey:activityId。 */
  private String[] splitNodeKey(String nodeKey) {
    int idx = nodeKey.lastIndexOf(':');
    if (idx <= 0 || idx == nodeKey.length() - 1) {
      return new String[] {nodeKey, ""};
    }
    return new String[] {nodeKey.substring(0, idx), nodeKey.substring(idx + 1)};
  }
}
