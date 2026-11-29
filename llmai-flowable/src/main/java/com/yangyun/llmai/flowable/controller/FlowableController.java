package com.yangyun.llmai.flowable.controller;

import com.yangyun.llmai.common.web.Resp;
import com.yangyun.llmai.common.web.Result;
import com.yangyun.llmai.flowable.dto.FlowableDtos;
import com.yangyun.llmai.flowable.service.FlowableService;
import com.yangyun.llmai.flowable.service.NodeConfigService;
import com.yangyun.llmai.flowable.service.ProcessService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.flowable.engine.repository.Deployment;
import org.flowable.engine.runtime.ProcessInstance;
import org.flowable.task.api.Task;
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

  // ============================================================
  //  部署
  // ============================================================

  /** 部署示例流程（硬编码简单 BPMN，含审批 userTask，便于体验审批）。 */
  @PostMapping("/deploy-demo")
  @Operation(summary = "部署示例流程")
  public Result<Deployment> deployDemoProcess() {
    String bpmn =
        """
                <?xml version="1.0" encoding="UTF-8"?>
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                             xmlns:flowable="http://flowable.org/bpmn"
                             targetNamespace="examples">
                    <process id="demoProcess" name="Demo Process">
                        <startEvent id="start"/>
                        <sequenceFlow id="flow1" sourceRef="start" targetRef="approval"/>
                        <userTask id="approval" name="审批" candidateGroups="admin"/>
                        <sequenceFlow id="flow2" sourceRef="approval" targetRef="end"/>
                        <endEvent id="end"/>
                    </process>
                </definitions>
                """;
    Deployment deployment = flowableService.deployProcess("demoProcess", bpmn);
    return Resp.ok(deployment);
  }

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

  /** 流程实例状态。 */
  @GetMapping("/process-instances/{instanceId}")
  @Operation(summary = "流程实例状态")
  public Result<FlowableDtos.ProcessInstanceResponse> getInstance(@PathVariable String instanceId) {
    return Resp.ok(processService.getInstance(instanceId));
  }

  // ============================================================
  //  任务
  // ============================================================

  /** 任务列表（assignee 可选）。 */
  @GetMapping("/tasks")
  @Operation(summary = "任务列表")
  public Result<List<Task>> getTasks(
      @RequestParam(value = "assignee", required = false) String assignee) {
    return Resp.ok(processService.listTasks(assignee));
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

  // ============================================================
  //  节点配置
  // ============================================================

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
