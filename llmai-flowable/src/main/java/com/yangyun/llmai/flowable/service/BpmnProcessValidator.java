package com.yangyun.llmai.flowable.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.flowable.bpmn.model.BpmnModel;
import org.flowable.bpmn.model.EndEvent;
import org.flowable.bpmn.model.ExclusiveGateway;
import org.flowable.bpmn.model.FlowNode;
import org.flowable.bpmn.model.ParallelGateway;
import org.flowable.bpmn.model.Process;
import org.flowable.bpmn.model.SequenceFlow;
import org.flowable.bpmn.model.TerminateEventDefinition;
import org.flowable.validation.ProcessValidator;
import org.flowable.validation.ProcessValidatorFactory;
import org.flowable.validation.ValidationError;
import org.springframework.stereotype.Component;

/**
 * 部署前的 BPMN 校验：在 Flowable 结构校验基础上补充会导致运行时卡死的语义校验。
 *
 * <p>结构校验（{@link ProcessValidator}）能发现缺少开始节点、序列流悬空引用等问题；但发现不了
 * "排他网关多个出口指向同一个并行汇聚点"这类语义问题——该结构会让并行汇聚永远等不齐 token， 流程静默卡死且无任务可办，必须在部署时拦截。
 */
@Component
public class BpmnProcessValidator {

  private final ProcessValidator structureValidator =
      new ProcessValidatorFactory().createDefaultProcessValidator();

  /** 校验 BPMN XML，返回人类可读的错误描述列表；空列表表示通过。 */
  public List<String> validate(String xml) {
    BpmnModel model = BpmnModelReader.parse(xml);
    if (model == null || model.getProcesses().isEmpty()) {
      return List.of("BPMN XML 中未找到流程定义");
    }
    List<String> errors = new ArrayList<>();
    for (ValidationError error : structureValidator.validate(model)) {
      if (!error.isWarning()) {
        errors.add(error.getDefaultDescription());
      }
    }
    for (Process process : model.getProcesses()) {
      errors.addAll(validateParallelJoin(process));
      errors.addAll(validateParallelBranchEnding(process));
    }
    return errors;
  }

  /** 校验并行汇聚：若某并行汇聚点的多个入线来自"有 ≥2 个出口指向该汇聚点"的排他网关， 则这些 token 无法在汇聚点正确合并，流程会卡死。 */
  private List<String> validateParallelJoin(Process process) {
    List<String> errors = new ArrayList<>();
    Map<String, FlowNode> nodes =
        process.getFlowElements().stream()
            .filter(FlowNode.class::isInstance)
            .map(FlowNode.class::cast)
            .collect(Collectors.toMap(FlowNode::getId, Function.identity(), (a, b) -> a));
    Map<String, List<SequenceFlow>> outgoingBySource =
        process.getFlowElements().stream()
            .filter(SequenceFlow.class::isInstance)
            .map(SequenceFlow.class::cast)
            .collect(Collectors.groupingBy(SequenceFlow::getSourceRef));
    for (FlowNode node : nodes.values()) {
      if (!(node instanceof ParallelGateway) || node.getIncomingFlows().size() < 2) {
        continue;
      }
      Set<String> reportedSources = new HashSet<>();
      for (SequenceFlow incoming : node.getIncomingFlows()) {
        FlowNode source = nodes.get(incoming.getSourceRef());
        if (!(source instanceof ExclusiveGateway) || !reportedSources.add(source.getId())) {
          continue;
        }
        long toSameJoin =
            outgoingBySource.getOrDefault(source.getId(), List.of()).stream()
                .filter(flow -> node.getId().equals(flow.getTargetRef()))
                .count();
        if (toSameJoin > 1) {
          errors.add(
              String.format(
                  "并行汇聚节点「%s」存在非法结构：排他网关「%s」有 %d 条出口指向该汇聚点，"
                      + "会导致并行分支无法汇聚、流程卡死；请让每条分支经不同路径汇聚，"
                      + "或改用终止结束事件取消其他分支。",
                  node.getName() == null ? node.getId() : node.getName(),
                  source.getName() == null ? source.getId() : source.getName(),
                  toSameJoin));
        }
      }
    }
    return errors;
  }

  /**
   * 校验并行汇聚的分支提前结束：若某并行分支存在一条通向「普通结束事件」(非终止结束事件)的路径， 且该路径不经过汇聚点，则该分支 token 会提前消失、汇聚点永远等不齐 → 流程卡死。
   *
   * <p>终止结束事件(terminateEventDefinition)会终止整个实例，是正确用法，不拦截。
   */
  private List<String> validateParallelBranchEnding(Process process) {
    List<String> errors = new ArrayList<>();
    Map<String, FlowNode> nodes =
        process.getFlowElements().stream()
            .filter(FlowNode.class::isInstance)
            .map(FlowNode.class::cast)
            .collect(Collectors.toMap(FlowNode::getId, Function.identity(), (a, b) -> a));
    Map<String, List<SequenceFlow>> outgoingBySource =
        process.getFlowElements().stream()
            .filter(SequenceFlow.class::isInstance)
            .map(SequenceFlow.class::cast)
            .collect(Collectors.groupingBy(SequenceFlow::getSourceRef));
    for (FlowNode node : nodes.values()) {
      // 只检查「分叉网关」：单入多出；汇聚网关（多入）不检查，避免把汇聚后的正常结束误报
      if (!(node instanceof ParallelGateway)
          || node.getIncomingFlows().size() > 1
          || node.getOutgoingFlows().size() < 2) {
        continue;
      }
      // 该并行网关的分叉出口即各分支起点
      for (SequenceFlow branch : node.getOutgoingFlows()) {
        Set<String> earlyEnds =
            findReachablePlainEnds(branch.getTargetRef(), node, nodes, outgoingBySource);
        if (!earlyEnds.isEmpty()) {
          errors.add(
              String.format(
                  "并行分支「%s」存在提前结束路径，会流向普通结束节点 %s，导致并行汇聚点无法凑齐 token、流程卡死；"
                      + "请让所有分支都到达汇聚点，或改用终止结束事件(terminateEventDefinition)结束整个流程。",
                  branch.getName() == null ? branch.getTargetRef() : branch.getName(), earlyEnds));
        }
      }
    }
    return errors;
  }

  /** 从起点沿序列流搜索，返回在到达指定汇聚网关之前可到达的普通结束事件 ID 集合。 */
  private Set<String> findReachablePlainEnds(
      String startId,
      FlowNode join,
      Map<String, FlowNode> nodes,
      Map<String, List<SequenceFlow>> outgoingBySource) {
    Set<String> result = new HashSet<>();
    Set<String> visited = new HashSet<>();
    Deque<String> queue = new ArrayDeque<>();
    queue.add(startId);
    while (!queue.isEmpty() && result.isEmpty()) {
      String currentId = queue.poll();
      if (currentId == null || !visited.add(currentId)) continue;
      FlowNode current = nodes.get(currentId);
      if (current == null) continue;
      // 遇到并行汇聚点（多入并行网关）视为正常路径，停止搜索
      if (current instanceof ParallelGateway && current.getIncomingFlows().size() > 1) continue;
      if (current instanceof EndEvent) {
        boolean terminated =
            ((EndEvent) current)
                .getEventDefinitions().stream()
                    .anyMatch(TerminateEventDefinition.class::isInstance);
        if (!terminated) result.add(currentId);
        continue;
      }
      for (SequenceFlow flow : outgoingBySource.getOrDefault(currentId, List.of())) {
        queue.add(flow.getTargetRef());
      }
    }
    return result;
  }
}
